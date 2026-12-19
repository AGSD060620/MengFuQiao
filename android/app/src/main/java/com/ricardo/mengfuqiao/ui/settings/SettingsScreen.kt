package com.ricardo.mengfuqiao.ui.settings

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.autofill.AutofillManager
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.rounded.AssignmentReturned
import androidx.compose.material.icons.rounded.ChatBubble
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Password
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.Web
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.ricardo.mengfuqiao.core.autofill.AssociationRecord
import com.ricardo.mengfuqiao.core.security.AutoLockCoordinator
import com.ricardo.mengfuqiao.core.security.BiometricAuthHelper
import com.ricardo.mengfuqiao.core.security.SecurityAudit
import com.ricardo.mengfuqiao.core.security.SecurityAuditContext
import com.ricardo.mengfuqiao.core.security.SecurityEventRecord
import com.ricardo.mengfuqiao.core.crypto.PassNoteDto
import com.ricardo.mengfuqiao.data.prefs.AppSettings
import com.ricardo.mengfuqiao.ui.components.LaClaveSegmentedControl
import com.ricardo.mengfuqiao.ui.components.LaClaveSwitch
import com.ricardo.mengfuqiao.ui.components.jellyClickable
import com.ricardo.mengfuqiao.ui.theme.ExemptLargeOnlyFontScale
import com.ricardo.mengfuqiao.ui.theme.LaClaveBoldWeight
import com.ricardo.mengfuqiao.ui.theme.LocalLaClaveDimens
import com.ricardo.mengfuqiao.ui.theme.PacificoFontFamily
import com.ricardo.mengfuqiao.ui.theme.adaptAccentColor

@Composable
fun SettingsScreen(
    settings: AppSettings,
    onUpdateSettings: ((AppSettings) -> AppSettings) -> Unit,
    onOpenExport: () -> Unit,
    onOpenImport: () -> Unit,
    onOpenSmartConvert: () -> Unit,
    onOpenAbout: () -> Unit,
    onOpenAutofillGuide: () -> Unit = {},
    masterPasswordSet: Boolean = false,
    biometricEnabled: Boolean = false,
    onToggleBiometric: (Boolean) -> Unit = {},
    onOpenChangeMasterPassword: () -> Unit = {},
    onBeforeExternalJump: () -> Unit,
    onShowAlert: (String, Boolean) -> Unit,
    // 阶段7 应用关联管理
    loginNotes: List<PassNoteDto> = emptyList(),
    associations: List<AssociationRecord> = emptyList(),
    onAddAssociation: (Long, String, Int?) -> Unit = { _, _, _ -> },
    onUpdateAssociation: (Long, Long, String, Int?) -> Unit = { _, _, _, _ -> },
    onRemoveAssociation: (Long) -> Unit = {},
    onClearAutoLearnedAssociations: () -> Unit = {},
    // 阶段9 安全中心
    allNotes: List<PassNoteDto> = emptyList(),
    securityEvents: List<SecurityEventRecord> = emptyList(),
    vaultCreatedAt: Long = 0L,
    onOpenSecurityEntry: (Long) -> Unit = {},
    onSecurityCenterOpened: (String) -> Unit = {}
) {
    var showAssociationManager by remember { mutableStateOf(false) }
    var showSecurityCenter by remember { mutableStateOf(false) }
    val isDark = settings.themeMode == "dark"
    val dimens = LocalLaClaveDimens.current
    val context = LocalContext.current
    val mutedColor = if (isDark) MaterialTheme.colorScheme.onSurfaceVariant else Color(0xFF8E8E93)
    val fontSizeIconTint = adaptAccentColor(Color(0xFFFF3B30), isDark)
    val autofillServiceTint = adaptAccentColor(Color(0xFF007AFF), isDark)

    // 阶段9 安全中心真实检测（解锁态内存；自动填充状态实时查询系统）
    val securityContext = LocalContext.current
    var autofillEnabledForAudit by remember {
        mutableStateOf<Boolean?>(
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                runCatching {
                    securityContext.getSystemService(AutofillManager::class.java)
                        ?.hasEnabledAutofillServices() == true
                }.getOrNull()
            } else {
                null
            }
        )
    }
    val auditLifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(auditLifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME &&
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
            ) {
                autofillEnabledForAudit = runCatching {
                    securityContext.getSystemService(AutofillManager::class.java)
                        ?.hasEnabledAutofillServices() == true
                }.getOrNull()
            }
        }
        auditLifecycleOwner.lifecycle.addObserver(observer)
        onDispose { auditLifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val securityReport = remember(
        allNotes, settings, masterPasswordSet, biometricEnabled,
        associations, autofillEnabledForAudit
    ) {
        SecurityAudit.audit(
            allNotes,
            SecurityAuditContext(
                masterPasswordSet = masterPasswordSet,
                masterStrengthName = settings.masterStrengthName,
                masterPasswordUpdatedAt = settings.masterPasswordUpdatedAt,
                biometricEnabled = biometricEnabled,
                biometricAvailable = runCatching {
                    BiometricAuthHelper.canAuthenticateStrong(securityContext)
                }.getOrDefault(false),
                autoLockSeconds = settings.autoLockSeconds,
                backgroundLockSeconds =
                    (AutoLockCoordinator.BACKGROUND_LOCK_TIMEOUT_MS / 1000).toInt(),
                allowScreenshot = settings.allowScreenshot,
                allowPasswordCopy = settings.allowPasswordCopy,
                clipboardClearSeconds = settings.clipboardClearSeconds,
                lastBackupAt = settings.lastBackupAt,
                autofillEnabled = autofillEnabledForAudit,
                associationCount = associations.size
            )
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(start = 25.dp, end = 25.dp, top = 15.dp)
    ) {
        ExemptLargeOnlyFontScale {
            val exemptDimens = LocalLaClaveDimens.current
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(bottom = 20.dp)
            ) {
                Text(
                    text = "梦浮桥",
                    fontFamily = PacificoFontFamily,
                    fontSize = exemptDimens.text3xl,
                    fontWeight = FontWeight.Normal,
                    color = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.padding(end = 10.dp)
                )
                Text(
                    text = "密码本设置",
                    fontSize = exemptDimens.text3xl,
                    fontWeight = LaClaveBoldWeight,
                    color = MaterialTheme.colorScheme.onBackground
                )
            }
        }

        SettingsGroup(title = "安全中心", isDark = isDark) {
            SettingActionRow(
                Icons.Rounded.Shield,
                when {
                    securityReport.score >= 90 -> Color(0xFF34C759)
                    securityReport.score >= 60 -> Color(0xFFFF9500)
                    else -> Color(0xFFFF3B30)
                },
                "安全中心 · ${securityReport.score} 分（${securityReport.gradeLabel}）",
                if (securityReport.issues.isEmpty()) {
                    "弱/重复/旧密码与备份、指纹、锁定等真实检测"
                } else {
                    "${securityReport.issues.size} 项待处理 · " +
                        "弱 ${securityReport.weakCount} · " +
                        "重复 ${securityReport.reusedEntryCount} · " +
                        "旧 ${securityReport.oldCount}"
                },
                isDark
            ) { showSecurityCenter = true }
        }

        Spacer(Modifier.height(20.dp))

        SettingsGroup(title = "外观偏好", isDark = isDark) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 18.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Rounded.TextFields,
                        contentDescription = null,
                        tint = fontSizeIconTint,
                        modifier = Modifier.size(dimens.iconBase)
                    )
                    Spacer(Modifier.width(15.dp))
                    Text("字号调整", fontSize = dimens.textBase, fontWeight = LaClaveBoldWeight)
                }
                ExemptLargeOnlyFontScale {
                    val exemptDimens = LocalLaClaveDimens.current
                    val keys = listOf("small", "standard", "large")
                    LaClaveSegmentedControl(
                        options = listOf("缩小", "标准", "放大"),
                        selectedIndex = keys.indexOf(settings.fontSizeMode).let { if (it >= 0) it else 1 },
                        activeTextColor = fontSizeIconTint,
                        isDark = isDark,
                        onSelect = { idx -> onUpdateSettings { it.copy(fontSizeMode = keys[idx]) } },
                        modifier = Modifier.width(175.dp),
                        height = 33.dp,
                        cornerRadius = 10.dp,
                        innerPadding = 3.dp,
                        fontSize = exemptDimens.textSm
                    )
                }
            }
            SettingsDivider(isDark)
            SettingSwitchRow(
                icon = if (isDark) Icons.Rounded.DarkMode else Icons.Rounded.LightMode,
                iconTint = Color(0xFFFFCC00),
                title = "深色模式",
                checked = isDark,
                isDark = isDark,
                verticalPadding = 18.dp,
                onCheckedChange = { checked ->
                    onUpdateSettings { it.copy(themeMode = if (checked) "dark" else "light") }
                }
            )
        }

        Spacer(Modifier.height(20.dp))

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val lifecycleOwner = LocalLifecycleOwner.current
            val autofillManager = remember(context) { context.getSystemService(AutofillManager::class.java) }
            var isAutofillServiceEnabled by remember {
                mutableStateOf(runCatching { autofillManager?.hasEnabledAutofillServices() == true }.getOrDefault(false))
            }
            var pendingDisableVerification by remember { mutableStateOf(false) }
            DisposableEffect(lifecycleOwner, autofillManager) {
                val observer = LifecycleEventObserver { _, event ->
                    if (event == Lifecycle.Event.ON_RESUME) {
                        val actual = runCatching {
                            autofillManager?.hasEnabledAutofillServices() == true
                        }.getOrDefault(false)
                        isAutofillServiceEnabled = actual
                        if (pendingDisableVerification) {
                            pendingDisableVerification = false
                            if (actual) {
                                onShowAlert("未成功关闭自动填充，请重试", false)
                            }
                        }
                    }
                }
                lifecycleOwner.lifecycle.addObserver(observer)
                onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
            }

            val supportsInline = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
            val serviceRequiredHint = { onShowAlert("请先启用系统自动填充服务", false) }

            SettingsGroup(
                title = "自动填充",
                isDark = isDark,
                headerTrailing = {
                    Icon(
                        imageVector = Icons.Outlined.Info,
                        contentDescription = "自动填充功能介绍",
                        tint = mutedColor,
                        modifier = Modifier
                            .size(18.dp)
                            .jellyClickable(onClick = onOpenAutofillGuide)
                    )
                }
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 15.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f).padding(end = 12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Password,
                            contentDescription = null,
                            tint = autofillServiceTint,
                            modifier = Modifier.size(dimens.iconBase)
                        )
                        Spacer(Modifier.width(15.dp))
                        Column {
                            Text("系统自动填充服务", fontSize = dimens.textBase, fontWeight = LaClaveBoldWeight)
                            AnimatedContent(
                                targetState = isAutofillServiceEnabled,
                                transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(150)) },
                                label = "autofill_service_subtitle"
                            ) { enabled ->
                                Text(
                                    text = if (enabled) {
                                        "浏览器使用可能需要单独设置"
                                    } else {
                                        "在应用与浏览器中填充账号信息"
                                    },
                                    fontSize = dimens.textXs,
                                    color = mutedColor
                                )
                            }
                        }
                    }

                    LaClaveSwitch(
                        checked = isAutofillServiceEnabled,
                        activeColor = autofillServiceTint,
                        isDark = isDark,
                        onCheckedChange = { wantEnable ->
                            if (wantEnable) {
                                pendingDisableVerification = false
                                onBeforeExternalJump()
                                try {
                                    val intent = Intent(Settings.ACTION_REQUEST_SET_AUTOFILL_SERVICE)
                                        .setData(Uri.parse("package:${context.packageName}"))
                                    context.startActivity(intent)
                                } catch (_: ActivityNotFoundException) {
                                    onShowAlert("请前往系统设置手动开启自动填充服务", false)
                                }
                            } else {
                                // 优先尝试 API 26+ 原生自降权关闭，若被 OEM 系统拦截再回退跳转设置页核验
                                runCatching { autofillManager?.disableAutofillServices() }
                                val stillEnabled = runCatching {
                                    autofillManager?.hasEnabledAutofillServices() == true
                                }.getOrDefault(true)
                                if (!stillEnabled) {
                                    pendingDisableVerification = false
                                    isAutofillServiceEnabled = false
                                } else {
                                    pendingDisableVerification = true
                                    onBeforeExternalJump()
                                    try {
                                        val intent = Intent(Settings.ACTION_REQUEST_SET_AUTOFILL_SERVICE)
                                            .setData(Uri.parse("package:${context.packageName}"))
                                        context.startActivity(intent)
                                    } catch (_: ActivityNotFoundException) {
                                        pendingDisableVerification = false
                                        onShowAlert("未成功关闭自动填充，请重试", false)
                                    }
                                }
                            }
                        }
                    )
                }
                SettingsDivider(isDark)
                val inlineEnabled = isAutofillServiceEnabled && supportsInline && settings.autofillInlineEnabled
                SettingSwitchRow(
                    icon = if (inlineEnabled) Icons.Rounded.Keyboard else Icons.Rounded.ChatBubble,
                    iconTint = Color(0xFF5856D6),
                    iconScaleY = if (inlineEnabled) 1f else -1f,
                    title = "键盘栏显示填充",
                    subtitle = "关闭则在输入框下方弹出",
                    checked = if (supportsInline) settings.autofillInlineEnabled else false,
                    isDark = isDark,
                    enabled = isAutofillServiceEnabled && supportsInline,
                    onDisabledClick = {
                        if (!supportsInline) {
                            onShowAlert("当前系统版本过旧，无法启用", false)
                        } else {
                            serviceRequiredHint()
                        }
                    },
                    onCheckedChange = { v -> onUpdateSettings { it.copy(autofillInlineEnabled = v) } }
                )
                SettingsDivider(isDark)
                SettingSwitchRow(
                    icon = Icons.Rounded.VerifiedUser,
                    iconTint = Color(0xFF7986CB),
                    title = "仅在已关联项显示填充",
                    subtitle = "开启后在未关联项处保持静默",
                    checked = settings.autofillOnlyBoundEnabled,
                    isDark = isDark,
                    enabled = isAutofillServiceEnabled,
                    onDisabledClick = serviceRequiredHint,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(autofillOnlyBoundEnabled = v) } }
                )
                SettingsDivider(isDark)
                SettingSwitchRow(
                    icon = Icons.Rounded.Link,
                    iconTint = Color(0xFF9575CD),
                    title = "自动记忆手选关联",
                    subtitle = "选择填充后自动绑定应用或网址",
                    checked = settings.autofillAutoLearnEnabled,
                    isDark = isDark,
                    enabled = isAutofillServiceEnabled,
                    onDisabledClick = serviceRequiredHint,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(autofillAutoLearnEnabled = v) } }
                )
                SettingsDivider(isDark)
                SettingSwitchRow(
                    icon = Icons.Rounded.Save,
                    iconTint = Color(0xFFAF52DE),
                    title = "登录时提示保存/更新密码",
                    subtitle = "由系统原生保存弹窗提示导入",
                    checked = settings.autofillSavePromptEnabled,
                    isDark = isDark,
                    enabled = isAutofillServiceEnabled,
                    onDisabledClick = serviceRequiredHint,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(autofillSavePromptEnabled = v) } }
                )
                SettingsDivider(isDark)
                SettingSwitchRow(
                    icon = Icons.Rounded.Web,
                    iconTint = Color(0xFFBA68C8),
                    title = "非 Chrome 浏览器保存兼容",
                    subtitle = if (settings.autofillCompatBrowserSaveEnabled) {
                        "登录填充为密文时需忽略更新提示"
                    } else {
                        "开启后第三方浏览器可提示保存"
                    },
                    animateSubtitle = true,
                    checked = settings.autofillCompatBrowserSaveEnabled,
                    isDark = isDark,
                    enabled = isAutofillServiceEnabled && settings.autofillSavePromptEnabled,
                    onDisabledClick = {
                        if (!isAutofillServiceEnabled) {
                            serviceRequiredHint()
                        } else {
                            onShowAlert("请先启用登录时提示保存/更新密码", false)
                        }
                    },
                    onCheckedChange = { v -> onUpdateSettings { it.copy(autofillCompatBrowserSaveEnabled = v) } }
                )
                SettingsDivider(isDark)
                SettingActionRow(
                    Icons.Rounded.Link,
                    Color(0xFF9575CD),
                    "应用关联管理",
                    if (associations.isEmpty()) {
                        "查看 / 编辑 / 解除应用与网址关联"
                    } else {
                        "${associations.size} 条关联 · 查看 / 编辑 / 解除"
                    },
                    isDark
                ) { showAssociationManager = true }
            }

            Spacer(Modifier.height(20.dp))
        }

        SettingsGroup(title = "访问安全", isDark = isDark) {
            SettingSwitchRow(
                icon = if (settings.allowScreenshot) Icons.Rounded.Visibility else Icons.Rounded.VisibilityOff,
                iconTint = Color(0xFF7986CB),
                title = "密码截屏权限",
                subtitle = "密码明文状态下截屏",
                checked = settings.allowScreenshot,
                isDark = isDark,
                onCheckedChange = { v -> onUpdateSettings { it.copy(allowScreenshot = v) } }
            )
            SettingsDivider(isDark)
            SettingSwitchRow(
                icon = Icons.Rounded.ContentCopy,
                iconTint = Color(0xFF5856D6),
                title = "密码复制权限",
                subtitle = "密码明文状态下复制",
                checked = settings.allowPasswordCopy,
                isDark = isDark,
                onCheckedChange = { v -> onUpdateSettings { it.copy(allowPasswordCopy = v) } }
            )
            SettingsDivider(isDark)
            SettingActionRow(
                Icons.Rounded.Password,
                Color(0xFF34C759),
                if (masterPasswordSet) "修改主密码" else "设置主密码",
                if (masterPasswordSet) "保险库根验证 · Argon2id 保护" else "尚未设置主密码",
                isDark,
                onOpenChangeMasterPassword
            )
            SettingsDivider(isDark)
            SettingSwitchRow(
                icon = Icons.Rounded.Fingerprint,
                iconTint = Color(0xFF007AFF),
                title = "指纹解锁",
                subtitle = when {
                    biometricEnabled -> "已启用 · 与本机安全硬件绑定"
                    masterPasswordSet -> "用指纹快速解锁，主密码仍为根验证"
                    else -> "请先设置主密码"
                },
                checked = biometricEnabled,
                isDark = isDark,
                enabled = masterPasswordSet,
                onDisabledClick = { onShowAlert("请先设置主密码，再启用指纹解锁", false) },
                onCheckedChange = onToggleBiometric
            )
            SettingsDivider(isDark)
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 15.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f).padding(end = 12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Timer,
                        contentDescription = null,
                        tint = adaptAccentColor(Color(0xFF5856D6), isDark),
                        modifier = Modifier.size(dimens.iconBase)
                    )
                    Spacer(Modifier.width(15.dp))
                    Column {
                        Text(
                            "自动锁定", fontSize = dimens.textBase,
                            fontWeight = LaClaveBoldWeight
                        )
                        Text(
                            "前台无操作锁定 · 切后台 8 秒锁定",
                            fontSize = dimens.textXs, color = mutedColor
                        )
                    }
                }
                val autoLockOptions = listOf(40, 60, 120, 300)
                LaClaveSegmentedControl(
                    options = listOf("40秒", "1分", "2分", "5分"),
                    selectedIndex = autoLockOptions.indexOf(settings.autoLockSeconds)
                        .let { if (it >= 0) it else 0 },
                    activeTextColor = adaptAccentColor(Color(0xFF5856D6), isDark),
                    isDark = isDark,
                    onSelect = { idx ->
                        onUpdateSettings {
                            it.copy(autoLockSeconds = autoLockOptions[idx])
                        }
                    },
                    modifier = Modifier.width(175.dp),
                    height = 33.dp, cornerRadius = 10.dp,
                    innerPadding = 3.dp, fontSize = dimens.textSm
                )
            }
            SettingsDivider(isDark)
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 15.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f).padding(end = 12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ContentCopy,
                        contentDescription = null,
                        tint = adaptAccentColor(Color(0xFF30B0C7), isDark),
                        modifier = Modifier.size(dimens.iconBase)
                    )
                    Spacer(Modifier.width(15.dp))
                    Column {
                        Text(
                            "剪贴板清理", fontSize = dimens.textBase,
                            fontWeight = LaClaveBoldWeight
                        )
                        Text(
                            "复制敏感内容后自动清除",
                            fontSize = dimens.textXs, color = mutedColor
                        )
                    }
                }
                val clipboardOptions = listOf(30, 60, 120, 300)
                LaClaveSegmentedControl(
                    options = listOf("30秒", "1分", "2分", "5分"),
                    selectedIndex = clipboardOptions
                        .indexOf(settings.clipboardClearSeconds)
                        .let { if (it >= 0) it else 1 },
                    activeTextColor = adaptAccentColor(Color(0xFF30B0C7), isDark),
                    isDark = isDark,
                    onSelect = { idx ->
                        onUpdateSettings {
                            it.copy(clipboardClearSeconds = clipboardOptions[idx])
                        }
                    },
                    modifier = Modifier.width(175.dp),
                    height = 33.dp, cornerRadius = 10.dp,
                    innerPadding = 3.dp, fontSize = dimens.textSm
                )
            }
        }

        Spacer(Modifier.height(20.dp))

        SettingsGroup(title = "数据管理", isDark = isDark) {
            SettingActionRow(
                Icons.Rounded.Lock, Color(0xFF007AFF), "加密导出备份",
                if (settings.lastBackupAt > 0L) {
                    "重新验证后自选位置 · Argon2id · 上次 " +
                        java.text.SimpleDateFormat(
                            "yyyy-MM-dd", java.util.Locale.CHINA
                        ).format(java.util.Date(settings.lastBackupAt))
                } else {
                    "重新验证后自选位置 · Argon2id · 从未导出"
                },
                isDark, onOpenExport
            )
            SettingsDivider(isDark)
            SettingActionRow(
                Icons.Rounded.Key, Color(0xFFAF52DE), "从备份恢复",
                "预检预览后合并/替换恢复 · 失败不覆盖现有库",
                isDark, onOpenImport
            )
            SettingsDivider(isDark)
            SettingActionRow(Icons.Rounded.AssignmentReturned, Color(0xFFFF8A65), "从剪贴板智能转换", "从个人记录导入(仅支持段落式)", isDark, onOpenSmartConvert)
        }

        ExemptLargeOnlyFontScale {
            val exemptDimens = LocalLaClaveDimens.current
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(vertical = 40.dp)
                    .jellyClickable(onClick = onOpenAbout),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("- © 2026 梦浮桥 -", fontSize = exemptDimens.textXs, fontWeight = LaClaveBoldWeight, color = mutedColor)
                Text("A secure local password vault 🛡️", fontSize = exemptDimens.textXs, fontWeight = LaClaveBoldWeight, color = mutedColor)
                Text("Tun & PaMa AG", fontSize = exemptDimens.textXs, fontWeight = LaClaveBoldWeight, color = mutedColor)
            }
        }
    }

    if (showSecurityCenter) {
        SecurityCenterSheet(
            report = securityReport,
            events = securityEvents,
            vaultCreatedAt = vaultCreatedAt,
            onDismiss = { showSecurityCenter = false },
            onOpenEntry = { entryId ->
                showSecurityCenter = false
                onOpenSecurityEntry(entryId)
            },
            onOpened = { onSecurityCenterOpened(securityReport.toEventDetail()) }
        )
    }

    if (showAssociationManager) {
        AssociationManagerSheet(
            notes = loginNotes,
            associations = associations,
            onDismiss = { showAssociationManager = false },
            onAdd = onAddAssociation,
            onUpdate = onUpdateAssociation,
            onRemove = onRemoveAssociation,
            onClearAutoLearned = onClearAutoLearnedAssociations
        )
    }
}

@Composable
private fun SettingsGroup(
    title: String,
    isDark: Boolean,
    headerTrailing: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val dimens = LocalLaClaveDimens.current
    val titleColor = if (isDark) MaterialTheme.colorScheme.onSurfaceVariant else Color(0xFF8E8E93)
    Column {
        if (headerTrailing != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = title,
                    fontSize = dimens.textSm,
                    fontWeight = LaClaveBoldWeight,
                    color = titleColor
                )
                headerTrailing()
            }
        } else {
            Text(
                text = title,
                fontSize = dimens.textSm,
                fontWeight = LaClaveBoldWeight,
                color = titleColor,
                modifier = Modifier.padding(bottom = 10.dp)
            )
        }
        val border = if (isDark) MaterialTheme.colorScheme.outlineVariant else Color(0xFFE5E5EA)
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, border, RoundedCornerShape(20.dp))
        ) {
            Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 5.dp), content = content)
        }
    }
}

@Composable
private fun SettingsDivider(isDark: Boolean) {
    HorizontalDivider(color = if (isDark) MaterialTheme.colorScheme.outlineVariant else Color(0xFFF0F0F0))
}

@Composable
private fun SettingSwitchRow(
    icon: ImageVector,
    iconTint: Color,
    title: String,
    subtitle: String? = null,
    animateSubtitle: Boolean = false,
    checked: Boolean,
    isDark: Boolean,
    iconScaleY: Float = 1f,
    verticalPadding: androidx.compose.ui.unit.Dp = 15.dp,
    enabled: Boolean = true,
    onDisabledClick: (() -> Unit)? = null,
    onCheckedChange: (Boolean) -> Unit
) {
    val dimens = LocalLaClaveDimens.current
    val resolvedTint = adaptAccentColor(iconTint, isDark)
    val subtitleColor = if (isDark) MaterialTheme.colorScheme.onSurfaceVariant else Color(0xFF8E8E93)
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = verticalPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp)
                .alpha(if (enabled) 1f else 0.55f)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = resolvedTint,
                modifier = Modifier
                    .size(dimens.iconBase)
                    .then(if (iconScaleY != 1f) Modifier.graphicsLayer { scaleY = iconScaleY } else Modifier)
            )
            Spacer(Modifier.width(15.dp))
            Column {
                Text(title, fontSize = dimens.textBase, fontWeight = LaClaveBoldWeight)
                if (subtitle != null) {
                    if (animateSubtitle) {
                        AnimatedContent(
                            targetState = subtitle,
                            transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(150)) },
                            label = "setting_switch_subtitle"
                        ) { animSubtitle ->
                            Text(animSubtitle, fontSize = dimens.textXs, color = subtitleColor)
                        }
                    } else {
                        Text(subtitle, fontSize = dimens.textXs, color = subtitleColor)
                    }
                }
            }
        }
        LaClaveSwitch(
            checked = checked,
            activeColor = resolvedTint,
            isDark = isDark,
            onCheckedChange = onCheckedChange,
            enabled = enabled,
            onDisabledClick = onDisabledClick
        )
    }
}

@Composable
private fun SettingActionRow(
    icon: ImageVector,
    iconTint: Color,
    title: String,
    subtitle: String,
    isDark: Boolean,
    onClick: () -> Unit
) {
    val dimens = LocalLaClaveDimens.current
    val resolvedTint = adaptAccentColor(iconTint, isDark)
    val subtitleColor = if (isDark) MaterialTheme.colorScheme.onSurfaceVariant else Color(0xFF8E8E93)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .jellyClickable(onClick = onClick)
            .padding(vertical = 15.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = resolvedTint,
            modifier = Modifier.size(dimens.iconBase)
        )
        Spacer(Modifier.width(15.dp))
        Column {
            Text(title, fontSize = dimens.textBase, fontWeight = LaClaveBoldWeight)
            Text(subtitle, fontSize = dimens.textXs, color = subtitleColor)
        }
    }
}
