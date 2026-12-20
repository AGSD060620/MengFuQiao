package com.ricardo.mengfuqiao

import android.os.Build
import android.os.Bundle
import android.view.MotionEvent
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.WindowCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ricardo.mengfuqiao.core.crypto.CryptoJson
import com.ricardo.mengfuqiao.core.security.BiometricAuthHelper
import com.ricardo.mengfuqiao.core.security.SecureClipboardManager
import androidx.lifecycle.lifecycleScope
import com.ricardo.mengfuqiao.ui.LaClaveRootScreen
import com.ricardo.mengfuqiao.ui.state.DeviceAuthPrep
import com.ricardo.mengfuqiao.ui.state.CryptoDialogMode
import com.ricardo.mengfuqiao.ui.state.LaClaveUiState
import com.ricardo.mengfuqiao.ui.state.LaClaveViewModel
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement

/**
 * 纯原生 Compose 入口 Activity（继承 FragmentActivity 以支持 BiometricPrompt）
 */
class MainActivity : FragmentActivity() {

    private val viewModel: LaClaveViewModel by viewModels()

    private val createBackupLauncher =
        registerForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
            val payload = viewModel.consumePendingExportPayload()
            if (uri == null || payload == null) {
                viewModel.finishExportResult(success = false)
                return@registerForActivityResult
            }
            try {
                contentResolver.openOutputStream(uri)?.bufferedWriter(Charsets.UTF_8)?.use {
                    it.write(payload)
                } ?: error("无法打开输出流")
                viewModel.finishExportResult(success = true)
            } catch (e: Exception) {
                viewModel.finishExportResult(success = false, errorMsg = "导出失败: ${e.message ?: "存储异常"}")
            }
        }

    private val openBackupLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri == null) return@registerForActivityResult
            takePersistableReadPermission(uri)
            try {
                val raw = contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use {
                    it.readText()
                } ?: ""
                // 阶段8：先预检（格式/版本/KDF/校验和/条目数预览），不通过直接拒绝
                val displayName = runCatching {
                    contentResolver.query(
                        uri,
                        arrayOf(android.provider.OpenableColumns.DISPLAY_NAME),
                        null, null, null
                    )?.use { cursor ->
                        if (cursor.moveToFirst()) cursor.getString(0) else null
                    }
                }.getOrNull() ?: ""
                viewModel.openImportPrecheck(raw, displayName)
            } catch (e: Exception) {
                viewModel.showAlert("读取文件失败: ${e.message ?: "未知错误"}", isBottom = true)
            }
        }


    private val openStratumLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri == null) return@registerForActivityResult
            takePersistableReadPermission(uri)
            try {
                val bytes = contentResolver.openInputStream(uri)?.use {
                    it.readBytes()
                } ?: ByteArray(0)
                val displayName = runCatching {
                    contentResolver.query(
                        uri,
                        arrayOf(android.provider.OpenableColumns.DISPLAY_NAME),
                        null, null, null
                    )?.use { cursor ->
                        if (cursor.moveToFirst()) cursor.getString(0) else null
                    }
                }.getOrNull() ?: ""
                viewModel.openStratumImport(bytes, displayName)
            } catch (e: Exception) {
                viewModel.showAlert("读取文件失败: ${e.message ?: "未知错误"}", isBottom = true)
            }
        }

    /**
     * v2.1.4：对选中的导入文件申请持久化读取权限（OpenDocument 授予），
     * 切后台/进程回收后仍可重读同一文件；载荷本身另有私有目录密文暂存兜底。
     */
    private fun takePersistableReadPermission(uri: android.net.Uri) {
        runCatching {
            contentResolver.takePersistableUriPermission(
                uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        }
    }

    private val activityLifecycleObserver = object : DefaultLifecycleObserver {
        override fun onStart(owner: LifecycleOwner) = viewModel.onAppForeground()
        override fun onStop(owner: LifecycleOwner) = viewModel.autoLock.onAppBackground()
    }

    // 防重复触发：自动弹窗与手动点击/续弹 effect 并发时只走一路
    private var deviceAuthInFlight = false

    /**
     * 设备认证入口：已绑定走 v2 CryptoObject（指纹或锁屏密码）；存量走旧路径
     * 后过渡；新用户首次创建；旧 key_wrap 过渡先 UI 认证再 v2 包裹。
     */
    private fun requestDeviceUnlock() {
        if (deviceAuthInFlight) return
        deviceAuthInFlight = true
        lifecycleScope.launch {
            handleDeviceAuthPrep(viewModel.prepareDeviceUnlock())
        }
    }

    /** 旧路径拿到 DEK 后 ViewModel 已备好过渡包裹 Cipher，续弹验证 */
    private fun resumePendingDeviceAuth() {
        if (deviceAuthInFlight) return
        val prep = viewModel.resumePendingDeviceAuth()
        if (prep is DeviceAuthPrep.Handled) return
        deviceAuthInFlight = true
        handleDeviceAuthPrep(prep)
    }

    /** 设置中重新绑定指纹和锁屏密码（仅绑定不健康时） */
    private fun requestRebindDeviceAuth() {
        if (deviceAuthInFlight) return
        deviceAuthInFlight = true
        lifecycleScope.launch {
            handleDeviceAuthPrep(viewModel.prepareRebindDeviceAuth())
        }
    }

    /** 导出前指纹/锁屏重新验证：CryptoObject 解封校验，不改变解锁会话 */
    private fun requestDeviceReauth() {
        if (deviceAuthInFlight) return
        deviceAuthInFlight = true
        lifecycleScope.launch {
            handleDeviceAuthPrep(viewModel.prepareDeviceReauth())
        }
    }

    private fun handleDeviceAuthPrep(prep: DeviceAuthPrep) {
        when (prep) {
            is DeviceAuthPrep.CryptoReady -> BiometricAuthHelper.authenticateWithCrypto(
                activity = this,
                cipher = prep.cipher,
                title = prep.title,
                subtitle = prep.subtitle,
                allowDeviceCredential = prep.allowDeviceCredential,
                negativeButtonText = prep.negativeButtonText,
                onSuccess = { cipher ->
                    deviceAuthInFlight = false
                    viewModel.completeDeviceAuth(cipher)
                },
                onError = { code, _ ->
                    deviceAuthInFlight = false
                    viewModel.onDeviceAuthError(code)
                }
            )
            DeviceAuthPrep.LegacyGate -> BiometricAuthHelper.authenticateLegacyGate(
                activity = this,
                onSuccess = {
                    deviceAuthInFlight = false
                    viewModel.onLegacyGateAuthenticated()
                },
                onUnavailable = {
                    deviceAuthInFlight = false
                    viewModel.onLegacyGateUnavailable()
                },
                onError = {
                    deviceAuthInFlight = false
                    viewModel.onLegacyGateError()
                }
            )
            DeviceAuthPrep.Handled -> deviceAuthInFlight = false
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val splashScreen = installSplashScreen()
        splashScreen.setKeepOnScreenCondition {
            !viewModel.uiState.value.isMigrationReady &&
                !viewModel.uiState.value.migrationPromptPending
        }
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        viewModel.onRequestAppExit = { finishAndRemoveTask() }
        // 仅绑定 MainActivity 自身生命周期，避免其他窗口触发前台误锁
        lifecycle.addObserver(activityLifecycleObserver)

        val appVersion = runCatching {
            packageManager.getPackageInfo(packageName, 0).versionName ?: "2.0.0"
        }.getOrDefault("2.0.0")

        setContent {
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()

            LaunchedEffect(
                uiState.isAuthPassed,
                uiState.visiblePasswordIds,
                uiState.isEditorOpen,
                uiState.settings.allowScreenshot,
                uiState.settings.themeMode
            ) {
                applyScreenshotAndSystemBarPolicy(uiState)
            }

            LaClaveRootScreen(
                state = uiState,
                viewModel = viewModel,
                appVersion = appVersion,
                onRequestBiometric = { requestDeviceUnlock() },
                onResumePendingDeviceAuth = { resumePendingDeviceAuth() },
                onRequestRebindDeviceAuth = { requestRebindDeviceAuth() },
                onRequestDeviceReauth = { requestDeviceReauth() },
                onRequestCreateExportFile = { suggestedName ->
                    viewModel.autoLock.isSystemIntentActive = true
                    createBackupLauncher.launch(suggestedName)
                },
                onRequestOpenImportFile = {
                    viewModel.autoLock.isSystemIntentActive = true
                    openBackupLauncher.launch(arrayOf("*/*"))
                },
                onRequestOpenStratumFile = {
                    viewModel.autoLock.isSystemIntentActive = true
                    openStratumLauncher.launch(arrayOf("*/*"))
                },
                onExitApp = { finishAndRemoveTask() }
            )
        }
    }

    override fun onResume() {
        super.onResume()
        SecureClipboardManager.checkAndClearExpiredClipboard(this)
    }

    override fun onStop() {
        applyScreenshotAndSystemBarPolicy(viewModel.uiState.value)
        super.onStop()
    }

    override fun dispatchTouchEvent(ev: MotionEvent?): Boolean {
        viewModel.onUserActivity()
        return super.dispatchTouchEvent(ev)
    }

    private fun applyScreenshotAndSystemBarPolicy(state: LaClaveUiState) {
        // 锁定态无条件屏蔽截屏与最近任务缩略图；明文密码展开或打开包含明文的编辑器时遵守截屏开关
        val shouldBlockScreenshot = !state.isAuthPassed ||
            (!state.settings.allowScreenshot && (state.visiblePasswordIds.isNotEmpty() || state.isEditorOpen))
        if (shouldBlockScreenshot) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            setRecentsScreenshotEnabled(!shouldBlockScreenshot)
        }
        val systemNight = (resources.configuration.uiMode and
            android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        val effectiveDark = when (state.settings.themeMode) {
            "dark" -> true
            "light" -> false
            else -> systemNight
        }
        val lightIcons = !state.isAuthPassed || effectiveDark
        val insetsController = WindowCompat.getInsetsController(window, window.decorView)
        insetsController.isAppearanceLightStatusBars = !lightIcons
        insetsController.isAppearanceLightNavigationBars = !lightIcons
    }

    override fun onDestroy() {
        lifecycle.removeObserver(activityLifecycleObserver)
        viewModel.onRequestAppExit = null
        super.onDestroy()
    }
}
