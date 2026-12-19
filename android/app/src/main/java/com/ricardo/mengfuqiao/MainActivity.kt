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
import com.ricardo.mengfuqiao.ui.state.BiometricEnablePrep
import com.ricardo.mengfuqiao.ui.state.BiometricReauthPrep
import com.ricardo.mengfuqiao.ui.state.BiometricUnlockPrep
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

    private val activityLifecycleObserver = object : DefaultLifecycleObserver {
        override fun onStart(owner: LifecycleOwner) = viewModel.onAppForeground()
        override fun onStop(owner: LifecycleOwner) = viewModel.autoLock.onAppBackground()
    }

    /**
     * 指纹入口（阶段3）：已启用走 CryptoObject 解封；主密码未设置走一次性
     * bootstrap 认证；未启用/不可用/密钥失效由 ViewModel 回退主密码入口。
     */
    private fun requestBiometricUnlock() {
        lifecycleScope.launch {
            when (val prep = viewModel.prepareBiometricUnlock()) {
                is BiometricUnlockPrep.CryptoReady -> BiometricAuthHelper.authenticateWithCrypto(
                    activity = this@MainActivity,
                    cipher = prep.cipher,
                    title = "指纹解锁",
                    subtitle = "验证指纹以解锁梦浮桥",
                    negativeButtonText = "使用主密码",
                    onSuccess = { cipher -> viewModel.completeBiometricUnlock(cipher) },
                    onError = { code, _ -> viewModel.onBiometricUnlockError(code) }
                )
                BiometricUnlockPrep.Bootstrap -> BiometricAuthHelper.authenticate(
                    activity = this@MainActivity,
                    onSuccess = viewModel::onBootstrapAuthenticated,
                    onUnavailable = {
                        viewModel.showAlert(
                            "未检测到指纹或锁屏密码，请先在系统设置中设置锁屏密码",
                            isBottom = true
                        )
                    }
                )
                BiometricUnlockPrep.HandledFallback -> Unit
            }
        }
    }

    /** 启用指纹绑定：CryptoObject 授权后包裹 DEK 存 vault_meta */
    private fun requestEnableBiometric() {
        lifecycleScope.launch {
            when (val prep = viewModel.prepareBiometricEnable()) {
                is BiometricEnablePrep.CryptoReady -> BiometricAuthHelper.authenticateWithCrypto(
                    activity = this@MainActivity,
                    cipher = prep.cipher,
                    title = "启用指纹解锁",
                    subtitle = "验证指纹以绑定此设备",
                    negativeButtonText = "取消",
                    onSuccess = { cipher -> viewModel.completeBiometricEnable(cipher) },
                    onError = { code, _ -> viewModel.onBiometricEnableError(code) }
                )
                BiometricEnablePrep.Handled -> Unit
            }
        }
    }

    /** 阶段8 导出前指纹重新验证：CryptoObject 解封校验，不改变解锁会话 */
    private fun requestBiometricReauth() {
        lifecycleScope.launch {
            when (val prep = viewModel.prepareBiometricReauth()) {
                is BiometricReauthPrep.CryptoReady ->
                    BiometricAuthHelper.authenticateWithCrypto(
                        activity = this@MainActivity,
                        cipher = prep.cipher,
                        title = "导出前重新验证",
                        subtitle = "验证指纹以导出加密备份",
                        negativeButtonText = "使用主密码",
                        onSuccess = { cipher ->
                            viewModel.completeBiometricReauth(cipher)
                        },
                        onError = { code, _ ->
                            viewModel.onBiometricReauthError(code)
                        }
                    )
                BiometricReauthPrep.Handled -> Unit
            }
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
        // 仅绑定 MainActivity 自身生命周期，避免 Autofill 透明认证窗触发前台误锁
        lifecycle.addObserver(activityLifecycleObserver)

        val appVersion = runCatching {
            packageManager.getPackageInfo(packageName, 0).versionName ?: "1.2.5"
        }.getOrDefault("1.2.5")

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
                onRequestBiometric = { requestBiometricUnlock() },
                onRequestEnableBiometric = { requestEnableBiometric() },
                onRequestBiometricReauth = { requestBiometricReauth() },
                onRequestCreateExportFile = { suggestedName ->
                    viewModel.autoLock.isSystemIntentActive = true
                    createBackupLauncher.launch(suggestedName)
                },
                onRequestOpenImportFile = {
                    viewModel.autoLock.isSystemIntentActive = true
                    openBackupLauncher.launch(arrayOf("*/*"))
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
        val lightIcons = !state.isAuthPassed || state.settings.themeMode == "dark"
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
