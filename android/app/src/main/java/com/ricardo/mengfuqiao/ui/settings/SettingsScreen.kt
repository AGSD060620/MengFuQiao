package com.ricardo.mengfuqiao.ui.settings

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
import androidx.compose.material.icons.rounded.AssignmentReturned
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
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
import com.ricardo.mengfuqiao.ui.theme.adaptAccentColor

@Composable
fun SettingsScreen(
    settings: AppSettings,
    onUpdateSettings: ((AppSettings) -> AppSettings) -> Unit,
    onOpenExport: () -> Unit,
    onOpenImport: () -> Unit,
    onOpenSmartConvert: () -> Unit,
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
    val isDark = settings.themeMode == "dark"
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

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = 14.dp)
    ) {
        ExemptLargeOnlyFontScale {
            val exemptDimens = LocalLaClaveDimens.current
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(bottom = 20.dp)
            ) {
                Text(
                    text = "梦浮桥",
                    fontSize = exemptDimens.text3xl,
                    fontWeight = FontWeight.Bold,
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
            // 设备认证是唯一解锁方式，不可停用（停用即无人能解锁）；
            // 健康时只显示状态，绑定不健康时提供重新绑定
            SettingActionRow(
                Icons.Rounded.Fingerprint,
                Color(0xFF007AFF),
                if (deviceAuthBound) "指纹和锁屏密码" else "重新绑定指纹和锁屏密码",
                if (deviceAuthBound) {
                    "已绑定 · 与本机安全硬件绑定，取消锁屏或换机只能靠加密备份恢复"
                } else {
                    "尚未绑定 · 锁定后将无法解锁，请立即重新绑定"
                },
                isDark
            ) {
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
            fontWeight = LaClaveBoldWeight,
            color = titleColor,
            modifier = Modifier.padding(bottom = 10.dp)
        )
        val border = if (isDark) MaterialTheme.colorScheme.outlineVariant else Color(0xFFE5E5E5)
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
    HorizontalDivider(color = if (isDark) MaterialTheme.colorScheme.outlineVariant else Color(0xFFE5E5E5))
}

@Composable
private fun SettingSwitchRow(
    icon: ImageVector,
    iconTint: Color,
    title: String,
    subtitle: String? = null,
    checked: Boolean,
    isDark: Boolean,
    verticalPadding: androidx.compose.ui.unit.Dp = 15.dp,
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
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = resolvedTint,
                modifier = Modifier.size(dimens.iconBase)
            )
            Spacer(Modifier.width(15.dp))
            Column {
                Text(title, fontSize = dimens.textBase, fontWeight = LaClaveBoldWeight)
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
    onClick: () -> Unit
) {
    val dimens = LocalLaClaveDimens.current
    val resolvedTint = adaptAccentColor(iconTint, isDark)
    val subtitleColor = if (isDark) MaterialTheme.colorScheme.onSurfaceVariant else Color(0xFF5D5D5D)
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
