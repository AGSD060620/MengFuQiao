package com.ricardo.mengfuqiao.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material.icons.rounded.AssignmentReturned
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ricardo.mengfuqiao.core.crypto.PassNoteDto
import com.ricardo.mengfuqiao.core.security.AutoLockCoordinator
import com.ricardo.mengfuqiao.core.security.BiometricAuthHelper
import com.ricardo.mengfuqiao.core.security.SecurityAudit
import com.ricardo.mengfuqiao.core.security.SecurityAuditContext
import com.ricardo.mengfuqiao.core.security.SecurityEventRecord
import com.ricardo.mengfuqiao.data.icons.IconPackStore
import com.ricardo.mengfuqiao.data.prefs.AppSettings
import com.ricardo.mengfuqiao.ui.components.LaClaveSegmentedControl
import com.ricardo.mengfuqiao.ui.components.LaClaveSwitch
import com.ricardo.mengfuqiao.ui.components.jellyClickable
import com.ricardo.mengfuqiao.ui.theme.ExemptLargeOnlyFontScale
import com.ricardo.mengfuqiao.ui.theme.LaClaveBoldWeight
import com.ricardo.mengfuqiao.ui.theme.LocalLaClaveDimens
import com.ricardo.mengfuqiao.ui.theme.adaptAccentColor

/**
 * 与底部液态玻璃导航栏（LiquidGlassTabBar）同一套磨砂玻璃配方，
 * 供设置页、设置弹窗与安全中心共用：半透明上亮下沉渐变底 +
 * 顶部高光渐变描边 + 内侧高光线 + 柔和投影。深浅色分别调透明度，
 * 底色透明度克制，保证文字可读。
 */
internal fun glassPanelBrush(isDark: Boolean): Brush = if (isDark) {
    Brush.verticalGradient(
        colors = listOf(
            Color(0xFF454545).copy(alpha = 0.62f),
            Color(0xFF333333).copy(alpha = 0.55f),
            Color(0xFF262626).copy(alpha = 0.60f)
        )
    )
} else {
    Brush.verticalGradient(
        colors = listOf(
            Color.White.copy(alpha = 0.78f),
            Color.White.copy(alpha = 0.55f),
            Color(0xFFF1F1F1).copy(alpha = 0.62f)
        )
    )
}

/** 玻璃边缘描边：顶部一条高光，向下迅速衰减（同导航栏 edgeBrush）。 */
internal fun glassEdgeBrush(isDark: Boolean): Brush = Brush.verticalGradient(
    colors = if (isDark) {
        listOf(
            Color.White.copy(alpha = 0.38f),
            Color.White.copy(alpha = 0.10f),
            Color.White.copy(alpha = 0.04f)
        )
    } else {
        listOf(
            Color.White.copy(alpha = 0.95f),
            Color(0xFF0D0D0D).copy(alpha = 0.06f),
            Color(0xFF0D0D0D).copy(alpha = 0.10f)
        )
    }
)

/** 贴在顶边内侧的一道细高光线（同导航栏 innerHighlightBrush）。 */
internal fun glassHighlightBrush(isDark: Boolean): Brush = Brush.horizontalGradient(
    colors = listOf(
        Color.Transparent,
        Color.White.copy(alpha = if (isDark) 0.35f else 0.85f),
        Color.Transparent
    )
)

/** 实色按钮（强调色/中性灰）的玻璃化渐变：顶部提亮、底部微沉。 */
internal fun glassButtonBrush(color: Color): Brush = Brush.verticalGradient(
    colors = listOf(
        lerp(color, Color.White, 0.16f),
        color,
        lerp(color, Color.Black, 0.07f)
    )
)

/**
 * 玻璃面板修饰链：柔和投影 + 裁剪 + 磨砂渐变底 + 高光渐变描边。
 * 内侧高光线需在内容层用 [GlassTopHighlight] 叠加（Box 顶边）。
 */
/**
 * 弹窗等不透明底面上的玻璃卡底：比 [glassPanelBrush] 更实，
 * 保证在白色/深灰弹窗面上仍能读出层次且文字可读。
 */
internal fun glassCardBrush(isDark: Boolean): Brush = if (isDark) {
    Brush.verticalGradient(
        colors = listOf(
            Color.White.copy(alpha = 0.16f),
            Color.White.copy(alpha = 0.09f),
            Color.White.copy(alpha = 0.07f)
        )
    )
} else {
    Brush.verticalGradient(
        colors = listOf(
            Color.White.copy(alpha = 0.92f),
            Color(0xFFF7F7F8).copy(alpha = 0.88f),
            Color(0xFFF1F1F1).copy(alpha = 0.90f)
        )
    )
}

internal fun Modifier.glassPanel(
    isDark: Boolean,
    shape: Shape,
    elevation: androidx.compose.ui.unit.Dp = 12.dp,
    brush: Brush = glassPanelBrush(isDark)
): Modifier = this
    .shadow(
        elevation = elevation,
        shape = shape,
        clip = false,
        ambientColor = Color.Black.copy(alpha = if (isDark) 0.45f else 0.10f),
        spotColor = Color.Black.copy(alpha = if (isDark) 0.45f else 0.10f)
    )
    .clip(shape)
    .background(brush)
    .border(width = 1.dp, brush = glassEdgeBrush(isDark), shape = shape)

/** 面板顶边内侧高光线，放在面板 Box 内 align TopCenter 处。 */
@Composable
internal fun GlassTopHighlight(
    isDark: Boolean,
    horizontalPadding: androidx.compose.ui.unit.Dp = 24.dp,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .padding(horizontal = horizontalPadding)
            .fillMaxWidth()
            .height(1.dp)
            .background(glassHighlightBrush(isDark))
    )
}

@Composable
fun SettingsScreen(
    settings: AppSettings,
    onUpdateSettings: ((AppSettings) -> AppSettings) -> Unit,
    onOpenExport: () -> Unit,
    onOpenImport: () -> Unit,
    onOpenSmartConvert: () -> Unit,
    onOpenStratumImport: () -> Unit = {},
    onSetEntryAuthEnabled: (Boolean) -> Unit = {},
    onOpenAbout: () -> Unit,
    deviceAuthBound: Boolean = false,
    onRebindDeviceAuth: () -> Unit = {},
    onShowAlert: (String, Boolean) -> Unit,
    // 阶段9 安全中心
    allNotes: List<PassNoteDto> = emptyList(),
    securityEvents: List<SecurityEventRecord> = emptyList(),
    vaultCreatedAt: Long = 0L,
    onOpenSecurityEntry: (Long) -> Unit = {},
    onSecurityCenterOpened: (String) -> Unit = {}
) {
    var showSecurityCenter by remember { mutableStateOf(false) }
    // v2.2.0 图标包导入：SAF 选 zip，纯本地解析，选中图标随加密备份保存
    val iconPackContext = LocalContext.current
    var importedIconCount by remember {
        mutableStateOf(IconPackStore.count(iconPackContext))
    }
    val iconPackScope = androidx.compose.runtime.rememberCoroutineScope()
    val iconPackLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            iconPackScope.launch {
                val result = kotlinx.coroutines.withContext(
                    kotlinx.coroutines.Dispatchers.IO
                ) {
                    runCatching {
                        val bytes = iconPackContext.contentResolver
                            .openInputStream(uri)?.use { it.readBytes() }
                            ?: error("无法读取文件")
                        IconPackStore.importZip(iconPackContext, bytes)
                    }
                }
                result.onSuccess { r ->
                    importedIconCount = IconPackStore.count(iconPackContext)
                    onShowAlert(
                        "图标包「${r.packName}」导入成功：${r.imported} 个图标" +
                            if (r.skipped > 0) "，跳过 ${r.skipped} 个" else "",
                        true
                    )
                }.onFailure { e ->
                    onShowAlert("图标包导入失败：${e.message ?: "格式不正确"}", true)
                }
            }
        }
    }
    val systemDark = androidx.compose.foundation.isSystemInDarkTheme()
    val isDark = when (settings.themeMode) {
        "dark" -> true
        "light" -> false
        else -> systemDark
    }
    val dimens = LocalLaClaveDimens.current
    val mutedColor = if (isDark) MaterialTheme.colorScheme.onSurfaceVariant else Color(0xFF5D5D5D)
    val fontSizeIconTint = adaptAccentColor(Color(0xFFFF3B30), isDark)

    // 阶段9 安全中心真实检测（解锁态内存）
    val securityContext = LocalContext.current
    val securityReport = remember(allNotes, settings, deviceAuthBound) {
        SecurityAudit.audit(
            allNotes,
            SecurityAuditContext(
                deviceAuthBound = deviceAuthBound,
                deviceAuthAvailable = runCatching {
                    BiometricAuthHelper.canAuthenticateDeviceCrypto(securityContext)
                }.getOrDefault(false),
                autoLockSeconds = settings.autoLockSeconds,
                backgroundLockSeconds =
                    (AutoLockCoordinator.BACKGROUND_LOCK_TIMEOUT_MS / 1000).toInt(),
                allowScreenshot = settings.allowScreenshot,
                allowPasswordCopy = settings.allowPasswordCopy,
                clipboardClearSeconds = settings.clipboardClearSeconds,
                lastBackupAt = settings.lastBackupAt
            )
        )
    }

    val scoreColor = adaptAccentColor(
        when {
            securityReport.score >= 90 -> Color(0xFF34C759)
            securityReport.score >= 60 -> Color(0xFFFF9500)
            else -> Color(0xFFFF3B30)
        },
        isDark
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = 14.dp)
    ) {
        ExemptLargeOnlyFontScale {
            val exemptDimens = LocalLaClaveDimens.current
            Column(modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp).padding(bottom = 16.dp)) {
                Text(
                    text = "梦浮桥",
                    fontSize = exemptDimens.text3xl,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "密码本设置与安全中心",
                    fontSize = 13.sp,
                    color = mutedColor
                )
            }
        }

        SettingsGroup(title = "安全中心", isDark = isDark) {
            SettingActionRow(
                icon = Icons.Rounded.Shield,
                iconTint = when {
                    securityReport.score >= 90 -> Color(0xFF34C759)
                    securityReport.score >= 60 -> Color(0xFFFF9500)
                    else -> Color(0xFFFF3B30)
                },
                title = "安全检测与审计",
                subtitle = if (securityReport.issues.isEmpty()) {
                    "弱/重复/旧密码与备份、指纹、锁定等真实检测"
                } else {
                    "${securityReport.issues.size} 项待处理 · " +
                        "弱 ${securityReport.weakCount} · " +
                        "重复 ${securityReport.reusedEntryCount} · " +
                        "旧 ${securityReport.oldCount}"
                },
                isDark = isDark,
                trailingBadgeText = "${securityReport.score} 分",
                trailingBadgeColor = scoreColor,
                onClick = { showSecurityCenter = true }
            )
        }

        Spacer(Modifier.height(20.dp))

        SettingsGroup(title = "外观偏好", isDark = isDark) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 15.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SettingsIconBadge(
                        icon = Icons.Rounded.TextFields,
                        tint = fontSizeIconTint,
                        isDark = isDark
                    )
                    Spacer(Modifier.width(13.dp))
                    Text("字号调整", fontSize = dimens.textBase, fontWeight = FontWeight.SemiBold)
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
                        modifier = Modifier.width(172.dp),
                        height = 33.dp,
                        cornerRadius = 10.dp,
                        innerPadding = 3.dp,
                        fontSize = exemptDimens.textSm
                    )
                }
            }
            SettingsDivider(isDark)
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 15.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SettingsIconBadge(
                        icon = if (isDark) Icons.Rounded.DarkMode else Icons.Rounded.LightMode,
                        tint = Color(0xFFFFB000),
                        isDark = isDark
                    )
                    Spacer(Modifier.width(13.dp))
                    Column {
                        Text("外观主题", fontSize = dimens.textBase, fontWeight = FontWeight.SemiBold)
                        Text(
                            when (settings.themeMode) {
                                "dark" -> "深色"
                                "light" -> "浅色"
                                else -> "跟随系统"
                            },
                            fontSize = dimens.textXs,
                            color = mutedColor
                        )
                    }
                }
                val themeKeys = listOf("light", "dark", "system")
                LaClaveSegmentedControl(
                    options = listOf("浅色", "深色", "跟随系统"),
                    selectedIndex = themeKeys.indexOf(settings.themeMode)
                        .let { if (it >= 0) it else 2 },
                    activeTextColor = Color(0xFFFFB000),
                    isDark = isDark,
                    onSelect = { idx ->
                        onUpdateSettings { it.copy(themeMode = themeKeys[idx]) }
                    },
                    modifier = Modifier.width(196.dp),
                    height = 33.dp,
                    cornerRadius = 10.dp,
                    innerPadding = 3.dp,
                    fontSize = dimens.textSm
                )
            }
        }

        Spacer(Modifier.height(20.dp))

        SettingsGroup(title = "访问安全", isDark = isDark) {
            SettingSwitchRow(
                icon = Icons.Rounded.Fingerprint,
                iconTint = Color(0xFF34C759),
                title = "进软件验证",
                subtitle = if (settings.entryAuthEnabled) {
                    "打开应用需验证指纹或锁屏密码"
                } else {
                    "已关闭：打开直接进入。风险：拿到已解锁手机的人能看到条目列表，" +
                        "查看/复制敏感内容仍需验证"
                },
                checked = settings.entryAuthEnabled,
                isDark = isDark,
                onCheckedChange = onSetEntryAuthEnabled
            )
            SettingsDivider(isDark)
            SettingSwitchRow(
                icon = if (settings.allowScreenshot) Icons.Rounded.Visibility else Icons.Rounded.VisibilityOff,
                iconTint = Color(0xFF7986CB),
                title = "密码截屏权限",
                subtitle = "密码明文状态下允许截屏",
                checked = settings.allowScreenshot,
                isDark = isDark,
                onCheckedChange = { v -> onUpdateSettings { it.copy(allowScreenshot = v) } }
            )
            SettingsDivider(isDark)
            SettingSwitchRow(
                icon = Icons.Rounded.ContentCopy,
                iconTint = Color(0xFF5856D6),
                title = "密码复制权限",
                subtitle = "密码明文状态下允许复制",
                checked = settings.allowPasswordCopy,
                isDark = isDark,
                onCheckedChange = { v -> onUpdateSettings { it.copy(allowPasswordCopy = v) } }
            )
            SettingsDivider(isDark)
            SettingSwitchRow(
                icon = if (settings.totpPlaintextDisplay) Icons.Rounded.Visibility else Icons.Rounded.VisibilityOff,
                iconTint = Color(0xFF0A84FF),
                title = "动态验证码明文显示",
                subtitle = if (settings.totpPlaintextDisplay) {
                    "已开启：验证码直接明文显示，不用验证。风险：拿到已解锁手机或旁人瞄屏即可看到验证码"
                } else {
                    "验证码默认遮蔽，点小眼睛验证指纹/锁屏后显示"
                },
                checked = settings.totpPlaintextDisplay,
                isDark = isDark,
                onCheckedChange = { v -> onUpdateSettings { it.copy(totpPlaintextDisplay = v) } }
            )
            SettingsDivider(isDark)
            SettingSwitchRow(
                icon = Icons.Rounded.ContentCopy,
                iconTint = Color(0xFF0A84FF),
                title = "复制验证码需验证",
                subtitle = if (settings.totpCopyRequiresAuth) {
                    "点验证码复制前需验证指纹或锁屏密码"
                } else {
                    "已关闭：点验证码直接复制。风险：拿到已解锁手机的人可直接复制验证码"
                },
                checked = settings.totpCopyRequiresAuth,
                isDark = isDark,
                onCheckedChange = { v -> onUpdateSettings { it.copy(totpCopyRequiresAuth = v) } }
            )
            SettingsDivider(isDark)
            SettingActionRow(
                icon = Icons.Rounded.Fingerprint,
                iconTint = Color(0xFF007AFF),
                title = if (deviceAuthBound) "指纹和锁屏密码" else "重新绑定指纹和锁屏密码",
                subtitle = if (deviceAuthBound) {
                    "已绑定 · 与本机安全硬件绑定，换机请靠加密备份恢复"
                } else {
                    "尚未绑定 · 锁定后将无法解锁，请立即重新绑定"
                },
                isDark = isDark,
                trailingBadgeText = if (deviceAuthBound) "已绑定" else "未绑定",
                trailingBadgeColor = adaptAccentColor(
                    if (deviceAuthBound) Color(0xFF34C759) else Color(0xFFFF3B30),
                    isDark
                ),
                onClick = {
                    if (deviceAuthBound) {
                        onShowAlert(
                            "已绑定指纹和锁屏密码。请务必导出加密备份：" +
                                "取消锁屏密码或换机后只能靠备份恢复",
                            true
                        )
                    } else {
                        onRebindDeviceAuth()
                    }
                }
            )
            SettingsDivider(isDark)
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f).padding(end = 10.dp)
                ) {
                    SettingsIconBadge(
                        icon = Icons.Rounded.Timer,
                        tint = adaptAccentColor(Color(0xFF5856D6), isDark),
                        isDark = isDark
                    )
                    Spacer(Modifier.width(13.dp))
                    Column {
                        Text(
                            "自动锁定",
                            fontSize = dimens.textBase,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            "前台无操作 · 切后台 8 秒锁定",
                            fontSize = dimens.textXs,
                            color = mutedColor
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
                    modifier = Modifier.width(172.dp),
                    height = 33.dp,
                    cornerRadius = 10.dp,
                    innerPadding = 3.dp,
                    fontSize = dimens.textSm
                )
            }
            SettingsDivider(isDark)
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f).padding(end = 10.dp)
                ) {
                    SettingsIconBadge(
                        icon = Icons.Rounded.ContentCopy,
                        tint = adaptAccentColor(Color(0xFF30B0C7), isDark),
                        isDark = isDark
                    )
                    Spacer(Modifier.width(13.dp))
                    Column {
                        Text(
                            "剪贴板清理",
                            fontSize = dimens.textBase,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            "复制敏感内容后自动清除",
                            fontSize = dimens.textXs,
                            color = mutedColor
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
                    modifier = Modifier.width(172.dp),
                    height = 33.dp,
                    cornerRadius = 10.dp,
                    innerPadding = 3.dp,
                    fontSize = dimens.textSm
                )
            }
        }

        Spacer(Modifier.height(20.dp))

        SettingsGroup(title = "数据管理", isDark = isDark) {
            SettingActionRow(
                icon = Icons.Rounded.Lock,
                iconTint = Color(0xFF007AFF),
                title = "加密导出备份",
                subtitle = if (settings.lastBackupAt > 0L) {
                    "Argon2id 加密 · 上次 " +
                        java.text.SimpleDateFormat(
                            "yyyy-MM-dd", java.util.Locale.CHINA
                        ).format(java.util.Date(settings.lastBackupAt))
                } else {
                    "重新验证后自选位置 · Argon2id · 从未导出"
                },
                isDark = isDark,
                onClick = onOpenExport
            )
            SettingsDivider(isDark)
            SettingActionRow(
                icon = Icons.Rounded.Key,
                iconTint = Color(0xFFAF52DE),
                title = "从备份恢复",
                subtitle = "预检预览后合并/替换恢复 · 失败不覆盖现有库",
                isDark = isDark,
                onClick = onOpenImport
            )
            SettingsDivider(isDark)
            SettingActionRow(
                icon = Icons.Rounded.Timer,
                iconTint = Color(0xFF0A84FF),
                title = "导入 Stratum 备份",
                subtitle = "凭备份密码导入动态密钥与图标（合并，不覆盖现有库）",
                isDark = isDark,
                onClick = onOpenStratumImport
            )
            SettingsDivider(isDark)
            SettingActionRow(
                icon = Icons.Rounded.AssignmentReturned,
                iconTint = Color(0xFFFF8A65),
                title = "从剪贴板智能转换",
                subtitle = "从个人记录导入（仅支持段落式）",
                isDark = isDark,
                onClick = onOpenSmartConvert
            )
            SettingsDivider(isDark)
            SettingActionRow(
                icon = Icons.Rounded.Image,
                iconTint = Color(0xFF34C759),
                title = "导入图标包",
                subtitle = if (importedIconCount > 0) {
                    "已导入 $importedIconCount 个图标 · 选择图标时可搜索选用"
                } else {
                    "选择 .zip 图标包 · 纯本地导入，不联网"
                },
                isDark = isDark,
                onClick = {
                    iconPackLauncher.launch(
                        arrayOf("application/zip", "application/x-zip-compressed", "*/*")
                    )
                }
            )
            if (importedIconCount > 0) {
                SettingsDivider(isDark)
                SettingActionRow(
                    icon = Icons.Rounded.Image,
                    iconTint = Color(0xFFFF3B30),
                    title = "清空图标包",
                    subtitle = "删除已导入的 $importedIconCount 个图标（已选用的条目图标不受影响）",
                    isDark = isDark,
                    onClick = {
                        IconPackStore.clearAll(iconPackContext)
                        importedIconCount = 0
                        onShowAlert("图标包已清空", true)
                    }
                )
            }
        }

        ExemptLargeOnlyFontScale {
            val exemptDimens = LocalLaClaveDimens.current
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(vertical = 32.dp)
                    .jellyClickable(onClick = onOpenAbout),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Text(
                    "- © 2026 梦浮桥 -",
                    fontSize = exemptDimens.textXs,
                    fontWeight = LaClaveBoldWeight,
                    color = mutedColor.copy(alpha = 0.85f)
                )
                Text(
                    "A secure local password vault",
                    fontSize = exemptDimens.textXs,
                    color = mutedColor.copy(alpha = 0.7f)
                )
                Text(
                    "Tun & PaMa AG",
                    fontSize = exemptDimens.textXs,
                    color = mutedColor.copy(alpha = 0.6f)
                )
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
}

@Composable
private fun SettingsIconBadge(
    icon: ImageVector,
    tint: Color,
    isDark: Boolean
) {
    val badgeShape = RoundedCornerShape(11.dp)
    Box(
        modifier = Modifier
            .size(34.dp)
            .clip(badgeShape)
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        tint.copy(alpha = if (isDark) 0.26f else 0.18f),
                        tint.copy(alpha = if (isDark) 0.14f else 0.09f)
                    )
                )
            )
            .border(
                width = 1.dp,
                brush = Brush.verticalGradient(
                    colors = listOf(
                        Color.White.copy(alpha = if (isDark) 0.28f else 0.65f),
                        tint.copy(alpha = if (isDark) 0.22f else 0.16f)
                    )
                ),
                shape = badgeShape
            ),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(19.dp)
        )
    }
}

@Composable
private fun SettingsGroup(
    title: String,
    isDark: Boolean,
    content: @Composable ColumnScope.() -> Unit
) {
    val dimens = LocalLaClaveDimens.current
    val titleColor = if (isDark) MaterialTheme.colorScheme.onSurfaceVariant else Color(0xFF5D5D5D)
    Column {
        Text(
            text = title,
            fontSize = dimens.textSm,
            fontWeight = FontWeight.SemiBold,
            color = titleColor,
            modifier = Modifier.padding(start = 6.dp, bottom = 8.dp)
        )
        val groupShape = RoundedCornerShape(24.dp)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .glassPanel(isDark = isDark, shape = groupShape)
        ) {
            GlassTopHighlight(
                isDark = isDark,
                modifier = Modifier.align(Alignment.TopCenter)
            )
            Column(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
                content = content
            )
        }
    }
}

@Composable
private fun SettingsDivider(isDark: Boolean) {
    HorizontalDivider(
        color = if (isDark) {
            Color.White.copy(alpha = 0.09f)
        } else {
            Color(0xFF0D0D0D).copy(alpha = 0.07f)
        },
        modifier = Modifier.padding(start = 47.dp)
    )
}

@Composable
private fun SettingSwitchRow(
    icon: ImageVector,
    iconTint: Color,
    title: String,
    subtitle: String? = null,
    checked: Boolean,
    isDark: Boolean,
    verticalPadding: androidx.compose.ui.unit.Dp = 14.dp,
    onCheckedChange: (Boolean) -> Unit
) {
    val dimens = LocalLaClaveDimens.current
    val resolvedTint = adaptAccentColor(iconTint, isDark)
    val subtitleColor = if (isDark) MaterialTheme.colorScheme.onSurfaceVariant else Color(0xFF5D5D5D)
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
        ) {
            SettingsIconBadge(icon = icon, tint = resolvedTint, isDark = isDark)
            Spacer(Modifier.width(13.dp))
            Column {
                Text(title, fontSize = dimens.textBase, fontWeight = FontWeight.SemiBold)
                if (subtitle != null) {
                    Text(subtitle, fontSize = dimens.textXs, color = subtitleColor)
                }
            }
        }
        LaClaveSwitch(
            checked = checked,
            activeColor = resolvedTint,
            isDark = isDark,
            onCheckedChange = onCheckedChange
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
    trailingBadgeText: String? = null,
    trailingBadgeColor: Color? = null,
    onClick: () -> Unit
) {
    val dimens = LocalLaClaveDimens.current
    val resolvedTint = adaptAccentColor(iconTint, isDark)
    val subtitleColor = if (isDark) MaterialTheme.colorScheme.onSurfaceVariant else Color(0xFF5D5D5D)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .jellyClickable(onClick = onClick)
            .padding(vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        SettingsIconBadge(icon = icon, tint = resolvedTint, isDark = isDark)
        Spacer(Modifier.width(13.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontSize = dimens.textBase, fontWeight = FontWeight.SemiBold)
            Text(subtitle, fontSize = dimens.textXs, color = subtitleColor)
        }
        if (trailingBadgeText != null && trailingBadgeColor != null) {
            Spacer(Modifier.width(8.dp))
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                trailingBadgeColor.copy(alpha = if (isDark) 0.26f else 0.18f),
                                trailingBadgeColor.copy(alpha = if (isDark) 0.15f else 0.10f)
                            )
                        )
                    )
                    .border(
                        width = 1.dp,
                        brush = Brush.verticalGradient(
                            colors = listOf(
                                Color.White.copy(alpha = if (isDark) 0.30f else 0.70f),
                                trailingBadgeColor.copy(alpha = if (isDark) 0.25f else 0.18f)
                            )
                        ),
                        shape = RoundedCornerShape(999.dp)
                    )
                    .padding(horizontal = 9.dp, vertical = 4.dp)
            ) {
                Text(
                    text = trailingBadgeText,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = trailingBadgeColor
                )
            }
        }
        Spacer(Modifier.width(4.dp))
        Icon(
            imageVector = Icons.Rounded.ChevronRight,
            contentDescription = null,
            tint = subtitleColor.copy(alpha = 0.65f),
            modifier = Modifier.size(18.dp)
        )
    }
}
