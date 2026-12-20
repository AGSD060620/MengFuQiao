package com.ricardo.mengfuqiao.ui.settings

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AssignmentReturned
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.EnhancedEncryption
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.ManageSearch
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.ricardo.mengfuqiao.ui.components.LaClaveInputBox
import com.ricardo.mengfuqiao.ui.components.LaClaveModalContainer
import com.ricardo.mengfuqiao.ui.components.jellyClickable
import com.ricardo.mengfuqiao.core.security.SecureClipboardManager
import com.ricardo.mengfuqiao.data.backup.BackupCryptoService
import com.ricardo.mengfuqiao.data.backup.RestoreMode
import com.ricardo.mengfuqiao.ui.state.CryptoDialogMode
import com.ricardo.mengfuqiao.ui.state.CryptoDialogState
import com.ricardo.mengfuqiao.ui.theme.LaClaveBoldWeight
import com.ricardo.mengfuqiao.ui.theme.LocalLaClaveDimens
import com.ricardo.mengfuqiao.ui.theme.adaptAccentColor
import com.ricardo.mengfuqiao.ui.theme.onAccentColor

/**
 * 智能转换导入的 AI 提示词：用户复制后连同账号密码发给任意 AI，
 * AI 按梦浮桥段落格式输出，再粘贴回弹窗识别解析。
 * 注意第二、三行不带括号，解析器只剥离「账号:」「密码:」前缀。
 */
private const val SMART_CONVERT_AI_PROMPT = """请把我提供的账号密码整理成「梦浮桥」智能转换导入的段落格式，严格遵守以下规则：
- 每条记录为一个段落，共三行：第一行只写标题；第二行写「账号:xxx」；第三行写「密码:xxx」。其中 xxx 替换为实际账号或密码，冒号使用英文冒号，且不要加括号。
- 如有附加信息，写在第四行，直接写附加信息原文，不要加标签；没有附加信息时省略第四行。
- 段落之间空一行。
- 标题相同的记录表示同一项目的多个账号：每条都保持原标题，不要改名，不要添加编号或后缀。
- 账号、密码和附加信息保持原文，不要改动大小写、符号或内容；某项缺失时保留对应行并在冒号后留空，不要编造。
- 只输出整理后的格式内容，不要解释、不要代码块、不要编号，不要添加任何前后缀文字。

格式示例：
标题
账号:xxx
密码:xxx

标题
账号:yyy
密码:yyy
附加信息原文"""

@Composable
fun CryptoBackupDialogs(
    state: CryptoDialogState,
    isDark: Boolean,
    onDismiss: () -> Unit,
    onExportConfirm: (String) -> Unit,
    onImportConfirm: (String) -> Unit,
    onSmartImportUseDiscovered: () -> Unit,
    onSmartImportManualPick: () -> Unit,
    onSmartConvertParse: (String) -> Unit,
    onSmartConvertBack: () -> Unit,
    onSmartConvertCommit: () -> Unit,
    onShowAlert: (String) -> Unit,
    // 导出前重新验证（指纹/锁屏密码）/ 恢复模式
    deviceAuthBound: Boolean = false,
    onReauthDevice: () -> Unit = {},
    onRestoreModeChange: (RestoreMode) -> Unit = {},
    onStratumImportConfirm: (String) -> Unit = {},
    // v2.1.4 表单状态由 ViewModel 持有（内存）：切后台找密码/锁定恢复不丢
    onFormPasswordChange: (String) -> Unit = {},
    onFormPasswordConfirmChange: (String) -> Unit = {},
    onSmartTextChange: (String) -> Unit = {}
) {
    var latchedState by remember { mutableStateOf(state) }
    if (state.isOpen) {
        latchedState = state
    }
    val displayState = if (state.isOpen) state else latchedState
    var openSessionId by remember { mutableIntStateOf(0) }
    LaunchedEffect(state.isOpen) {
        if (state.isOpen) openSessionId++
    }

    val pwdInput = displayState.formPassword
    val pwdConfirm = displayState.formPasswordConfirm
    var showPwd by remember(openSessionId, displayState.mode) { mutableStateOf(false) }
    var showPwdConfirm by remember(openSessionId, displayState.mode) { mutableStateOf(false) }
    val smartText = displayState.smartText

    val topOffset = when (displayState.mode) {
        CryptoDialogMode.SMART_CONVERT -> 0.10f
        CryptoDialogMode.SMART_CONVERT_CONFIRM -> 0.20f
        CryptoDialogMode.SMART_IMPORT -> 0.25f
        CryptoDialogMode.EXPORT_REAUTH -> 0.20f
        CryptoDialogMode.EXPORT -> 0.18f
        CryptoDialogMode.IMPORT -> 0.08f
        CryptoDialogMode.STRATUM_IMPORT -> 0.18f
    }

    LaClaveModalContainer(
        isDark = isDark,
        visible = state.isOpen,
        onDismiss = { if (state.isOpen && !displayState.isProcessing) onDismiss() },
        dismissOnBackdrop = false,
        dismissOnBackPress = !displayState.isProcessing,
        widthFraction = 0.85f,
        maxWidth = 340.dp,
        cornerRadius = 24.dp,
        topOffsetFraction = topOffset,
        contentPadding = 25.dp,
        verticalPadding = 30.dp
    ) {
        val dimens = LocalLaClaveDimens.current
        val primaryText = if (isDark) MaterialTheme.colorScheme.onSurface else Color.Black
        val mutedText = if (isDark) MaterialTheme.colorScheme.onSurfaceVariant else Color(0xFF5D5D5D)
        val cancelBg = if (isDark) MaterialTheme.colorScheme.surfaceContainerHigh else Color(0xFFE5E5E5)
        val onAccent = onAccentColor(isDark)
        val smartConvertTint = adaptAccentColor(Color(0xFFFF8A65), isDark)
        val successTint = adaptAccentColor(Color(0xFF34C759), isDark)
        val warnTint = adaptAccentColor(Color(0xFFFF9500), isDark)
        val importTint = adaptAccentColor(Color(0xFFAF52DE), isDark)

        AnimatedContent(
            targetState = displayState.mode,
            transitionSpec = {
                (fadeIn(tween(durationMillis = 200, delayMillis = 50)) togetherWith
                    fadeOut(tween(durationMillis = 120))).using(
                    SizeTransform(clip = true) { _, _ ->
                        tween(durationMillis = 320, easing = CubicBezierEasing(0.16f, 1f, 0.3f, 1f))
                    }
                )
            },
            label = "crypto_dialog_mode"
        ) { mode ->
        when (mode) {
            CryptoDialogMode.SMART_CONVERT -> {
                val context = LocalContext.current
                Column(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(bottom = 20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AssignmentReturned,
                        contentDescription = null,
                        tint = smartConvertTint,
                        modifier = Modifier.size(dimens.iconXl)
                    )
                    Spacer(Modifier.height(10.dp))
                    Text("智能转换导入", fontSize = dimens.textXl, fontWeight = LaClaveBoldWeight, color = primaryText)
                    Spacer(Modifier.height(5.dp))
                    Text("支持段落式导入 (标题/账号/密码/备注)", fontSize = dimens.textSm, color = mutedText)
                }
                LaClaveInputBox(
                    value = smartText,
                    onValueChange = onSmartTextChange,
                    placeholder = "标题1\n账号:xxx\n密码:xxx\n附加信息\n\n标题2\n...\n(段落间需空行，仅支持追加导入)",
                    isDark = isDark,
                    singleLine = false,
                    autoFocus = state.isOpen,
                    minHeight = 140.dp,
                    maxHeight = 200.dp,
                    internalScroll = true,
                    cornerRadius = 16.dp,
                    fontSize = dimens.textSm,
                    fontFamily = FontFamily.Monospace
                )
                Spacer(Modifier.height(12.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .alpha(if (state.isOpen) 1f else 0.6f)
                        .clip(RoundedCornerShape(16.dp))
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(
                                    smartConvertTint.copy(alpha = if (isDark) 0.24f else 0.18f),
                                    smartConvertTint.copy(alpha = if (isDark) 0.13f else 0.10f)
                                )
                            )
                        )
                        .border(
                            width = 1.dp,
                            brush = Brush.verticalGradient(
                                colors = listOf(
                                    Color.White.copy(alpha = if (isDark) 0.30f else 0.70f),
                                    smartConvertTint.copy(alpha = if (isDark) 0.28f else 0.20f)
                                )
                            ),
                            shape = RoundedCornerShape(16.dp)
                        )
                        .jellyClickable(enabled = state.isOpen) {
                            // 提示词本身不含敏感信息，不标记敏感；给足粘贴时间，
                            // 仍走现有剪贴板的自动清除（上限 30 分钟）。
                            val copied = SecureClipboardManager.copySensitive(
                                context,
                                SMART_CONVERT_AI_PROMPT,
                                markSensitive = false,
                                clearDelayMs = 1_800_000L
                            )
                            onShowAlert(
                                if (copied) {
                                    "AI提示词已复制，连同账号密码发给任意AI即可"
                                } else {
                                    "复制失败，请重试"
                                }
                            )
                        }
                        .padding(vertical = 11.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.ContentCopy,
                            contentDescription = null,
                            tint = smartConvertTint,
                            modifier = Modifier.size(dimens.iconSm)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            "一键复制AI提示词",
                            fontSize = dimens.textSm,
                            fontWeight = LaClaveBoldWeight,
                            color = smartConvertTint
                        )
                    }
                }
                Spacer(Modifier.height(14.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(15.dp)) {
                    ModalActionButton("取消", cancelBg, primaryText, Modifier.weight(1f), enabled = state.isOpen, onClick = onDismiss)
                    ModalActionButton("识别解析", smartConvertTint, onAccent, Modifier.weight(1f), enabled = state.isOpen) {
                        if (smartText.isBlank()) onShowAlert("输入不能为空")
                        else onSmartConvertParse(smartText)
                    }
                }
                }
            }

            CryptoDialogMode.SMART_CONVERT_CONFIRM -> {
                Column(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(bottom = 25.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CheckCircle,
                        contentDescription = null,
                        tint = successTint,
                        modifier = Modifier.size(dimens.iconXl)
                    )
                    Spacer(Modifier.height(10.dp))
                    Text("识别完成", fontSize = dimens.textXl, fontWeight = LaClaveBoldWeight, color = primaryText)
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = buildAnnotatedString {
                            append("成功解析出 ")
                            withStyle(SpanStyle(color = successTint, fontWeight = LaClaveBoldWeight, fontSize = dimens.textLg)) {
                                append(displayState.parsedSmartNotes.size.toString())
                            }
                            append(" 条账号记录\n")
                            if (displayState.smartMergedDuplicateCount > 0) {
                                withStyle(SpanStyle(color = warnTint, fontWeight = LaClaveBoldWeight)) {
                                    append("已自动合并 ${displayState.smartMergedDuplicateCount} 条完全相同的重复记录\n")
                                }
                            }
                            append("即将存入「未分类」组 (随机分配颜色)")
                        },
                        fontSize = dimens.textSm,
                        lineHeight = dimens.textSm * 1.5f,
                        color = mutedText,
                        textAlign = TextAlign.Center
                    )
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(15.dp)) {
                    ModalActionButton("返回修改", cancelBg, primaryText, Modifier.weight(1f), enabled = state.isOpen, onClick = onSmartConvertBack)
                    ModalActionButton("确认导入", successTint, onAccent, Modifier.weight(1f), enabled = state.isOpen, onClick = onSmartConvertCommit)
                }
                }
            }

            CryptoDialogMode.SMART_IMPORT -> {
                Column(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(bottom = 25.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ManageSearch,
                        contentDescription = null,
                        tint = importTint,
                        modifier = Modifier.size(dimens.iconXl)
                    )
                    Spacer(Modifier.height(10.dp))
                    Text("发现最新备份", fontSize = dimens.textXl, fontWeight = LaClaveBoldWeight, color = primaryText)
                    Spacer(Modifier.height(5.dp))
                    Text(
                        text = displayState.discoveredFileName,
                        fontSize = dimens.textSm,
                        color = mutedText,
                        textAlign = TextAlign.Center
                    )
                }
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    ModalActionButton("使用此备份恢复", importTint, onAccent, Modifier.fillMaxWidth(), enabled = state.isOpen, onClick = onSmartImportUseDiscovered)
                    ModalActionButton("手动选择文件", cancelBg, primaryText, Modifier.fillMaxWidth(), enabled = state.isOpen, onClick = onSmartImportManualPick)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 5.dp)
                            .jellyClickable(enabled = state.isOpen, onClick = onDismiss)
                            .padding(vertical = 10.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("取消", fontSize = dimens.textSm, fontWeight = LaClaveBoldWeight, color = mutedText)
                    }
                }
                }
            }

            CryptoDialogMode.EXPORT_REAUTH -> {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(bottom = 20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.EnhancedEncryption,
                            contentDescription = null,
                            tint = adaptAccentColor(Color(0xFF007AFF), isDark),
                            modifier = Modifier.size(dimens.iconXl)
                        )
                        Spacer(Modifier.height(10.dp))
                        Text(
                            "导出前重新验证",
                            fontSize = dimens.textXl,
                            fontWeight = LaClaveBoldWeight, color = primaryText
                        )
                        Spacer(Modifier.height(5.dp))
                        Text(
                            "为防止他人趁解锁状态导出备份，请重新验证指纹或锁屏密码",
                            fontSize = dimens.textSm, color = mutedText,
                            textAlign = TextAlign.Center
                        )
                    }
                    if (!deviceAuthBound) {
                        Text(
                            "尚未绑定指纹和锁屏密码，请先在设置中重新绑定后再导出备份",
                            fontSize = dimens.textSm, color = warnTint,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth().padding(bottom = 20.dp)
                        )
                        ModalActionButton(
                            "关闭", cancelBg, primaryText,
                            Modifier.fillMaxWidth(), enabled = state.isOpen,
                            onClick = onDismiss
                        )
                    } else {
                        ModalActionButton(
                            "验证指纹或锁屏密码",
                            adaptAccentColor(Color(0xFF007AFF), isDark), onAccent,
                            Modifier.fillMaxWidth(),
                            enabled = state.isOpen && !displayState.isProcessing,
                            onClick = onReauthDevice
                        )
                        Spacer(Modifier.height(12.dp))
                        ModalActionButton(
                            "取消", cancelBg, primaryText,
                            Modifier.fillMaxWidth(),
                            enabled = state.isOpen && !displayState.isProcessing,
                            onClick = onDismiss
                        )
                    }
                }
            }

            CryptoDialogMode.IMPORT -> {
                Column(modifier = Modifier.fillMaxWidth()) {
                    val info = displayState.precheckInfo
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Key,
                            contentDescription = null,
                            tint = importTint,
                            modifier = Modifier.size(dimens.iconXl)
                        )
                        Spacer(Modifier.height(10.dp))
                        Text(
                            "恢复预检",
                            fontSize = dimens.textXl,
                            fontWeight = LaClaveBoldWeight, color = primaryText
                        )
                        if (displayState.importFileName.isNotBlank()) {
                            Spacer(Modifier.height(5.dp))
                            Text(
                                displayState.importFileName,
                                fontSize = dimens.textSm, color = mutedText,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                    if (displayState.precheckError != null || info == null) {
                        Text(
                            text = displayState.precheckError ?: "备份文件无法识别",
                            fontSize = dimens.textSm,
                            color = if (isDark) {
                                MaterialTheme.colorScheme.error
                            } else {
                                Color(0xFFFF3B30)
                            },
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)
                        )
                        Text(
                            "预检未通过，已拒绝恢复，现有保险库未受影响。",
                            fontSize = dimens.textSm, color = mutedText,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth().padding(bottom = 20.dp)
                        )
                        ModalActionButton(
                            "关闭", cancelBg, primaryText,
                            Modifier.fillMaxWidth(), enabled = state.isOpen,
                            onClick = onDismiss
                        )
                    } else {
                        val createdText = info.createdAt?.let { ts ->
                            java.text.SimpleDateFormat(
                                "yyyy-MM-dd HH:mm", java.util.Locale.CHINA
                            ).format(java.util.Date(ts))
                        } ?: "未知（旧格式）"
                        val countText = if (info.itemCount != null) {
                            "共 ${info.itemCount} 条（账号 ${info.loginCount ?: 0} · " +
                                "资产 ${info.assetCount ?: 0} · " +
                                "动态密钥 ${info.totpCount ?: 0}）"
                        } else {
                            "未知，解密后确认（旧格式无条目数预览）"
                        }
                        val integrityText = when (info.checksumValid) {
                            true -> "校验和通过"
                            false -> "校验和不匹配"
                            null -> "旧格式无校验和，解密时认证"
                        }
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .glassPanel(
                                    isDark = isDark,
                                    shape = RoundedCornerShape(18.dp),
                                    elevation = 6.dp,
                                    brush = glassCardBrush(isDark)
                                )
                                .padding(horizontal = 14.dp, vertical = 8.dp)
                        ) {
                        listOf(
                            "备份版本" to "v${info.version}",
                            "加密方式" to info.kdfSummary,
                            "创建时间" to createdText,
                            "条目预览" to countText,
                            "完整性" to integrityText
                        ).forEach { (label, value) ->
                            Row(
                                modifier = Modifier.fillMaxWidth()
                                    .padding(vertical = 4.dp),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    label, fontSize = dimens.textSm, color = mutedText
                                )
                                Text(
                                    value, fontSize = dimens.textSm,
                                    fontWeight = LaClaveBoldWeight,
                                    color = primaryText,
                                    textAlign = TextAlign.End,
                                    modifier = Modifier.padding(start = 16.dp)
                                )
                            }
                        }
                        }
                        Spacer(Modifier.height(14.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            val mergeSelected =
                                displayState.restoreMode == RestoreMode.MERGE
                            ModalActionButton(
                                "合并恢复",
                                if (mergeSelected) importTint else cancelBg,
                                if (mergeSelected) onAccent else primaryText,
                                Modifier.weight(1f),
                                enabled = state.isOpen && !displayState.isProcessing
                            ) { onRestoreModeChange(RestoreMode.MERGE) }
                            ModalActionButton(
                                "完全替换",
                                if (!mergeSelected) {
                                    adaptAccentColor(Color(0xFFFF3B30), isDark)
                                } else {
                                    cancelBg
                                },
                                if (!mergeSelected) onAccent else primaryText,
                                Modifier.weight(1f),
                                enabled = state.isOpen && !displayState.isProcessing
                            ) { onRestoreModeChange(RestoreMode.REPLACE) }
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = if (displayState.restoreMode == RestoreMode.MERGE) {
                                "合并恢复：备份条目并入现有保险库，本地独有条目保留；" +
                                    "恢复在单一事务内完成，失败不覆盖现有数据。"
                            } else {
                                "完全替换：保险库将以备份为准，本地独有条目将被删除；" +
                                    "恢复在单一事务内完成，失败不覆盖现有数据。"
                            },
                            fontSize = dimens.textXs,
                            color = if (displayState.restoreMode == RestoreMode.REPLACE) {
                                warnTint
                            } else {
                                mutedText
                            }
                        )
                        Spacer(Modifier.height(14.dp))
                        LaClaveInputBox(
                            value = pwdInput,
                            onValueChange = onFormPasswordChange,
                            placeholder = "输入备份密码...",
                            isDark = isDark,
                            enabled = state.isOpen && !displayState.isProcessing,
                            autoFocus = state.isOpen,
                            minHeight = 54.dp,
                            cornerRadius = 16.dp,
                            fontSize = dimens.textLg,
                            visualTransformation =
                                if (showPwd) VisualTransformation.None
                                else PasswordVisualTransformation(),
                            trailingReservedPadding = 36.dp,
                            trailingContent = {
                                Icon(
                                    imageVector = if (showPwd) {
                                        Icons.Rounded.VisibilityOff
                                    } else {
                                        Icons.Rounded.Visibility
                                    },
                                    contentDescription = null,
                                    tint = mutedText,
                                    modifier = Modifier
                                        .align(Alignment.CenterEnd)
                                        .padding(end = 15.dp)
                                        .size(dimens.iconBase)
                                        .jellyClickable { showPwd = !showPwd }
                                )
                            }
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            BackupCryptoService.LOST_PASSWORD_HINT,
                            fontSize = dimens.textXs, color = warnTint
                        )
                        if (displayState.isProcessing) {
                            Spacer(Modifier.height(12.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp), strokeWidth = 2.dp
                                )
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    "正在解密并原子恢复...",
                                    fontSize = dimens.textSm, color = mutedText
                                )
                            }
                        }
                        Spacer(Modifier.height(20.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(15.dp)
                        ) {
                            ModalActionButton(
                                "取消", cancelBg, primaryText, Modifier.weight(1f),
                                enabled = state.isOpen && !displayState.isProcessing,
                                onClick = onDismiss
                            )
                            ModalActionButton(
                                label = if (displayState.isProcessing) {
                                    "恢复中..."
                                } else {
                                    "解密并恢复"
                                },
                                bgColor = if (displayState.isProcessing) {
                                    cancelBg
                                } else {
                                    importTint
                                },
                                textColor = if (displayState.isProcessing) {
                                    mutedText
                                } else {
                                    onAccent
                                },
                                modifier = Modifier.weight(1f),
                                enabled = state.isOpen && !displayState.isProcessing
                            ) {
                                if (pwdInput.isBlank()) {
                                    onShowAlert("备份密码不能为空")
                                } else {
                                    onImportConfirm(pwdInput)
                                }
                            }
                        }
                    }
                }
            }

            CryptoDialogMode.STRATUM_IMPORT -> {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(bottom = 20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Key,
                            contentDescription = null,
                            tint = importTint,
                            modifier = Modifier.size(dimens.iconXl)
                        )
                        Spacer(Modifier.height(10.dp))
                        Text("导入 Stratum 备份", fontSize = dimens.textXl, fontWeight = LaClaveBoldWeight, color = primaryText)
                        Spacer(Modifier.height(5.dp))
                        Text(
                            "输入 Stratum 备份密码，动态密钥与图标合并导入" +
                                if (displayState.importFileName.isNotBlank()) {
                                    "\n${displayState.importFileName}"
                                } else {
                                    ""
                                },
                            fontSize = dimens.textSm, color = mutedText,
                            textAlign = TextAlign.Center
                        )
                    }
                    LaClaveInputBox(
                        value = pwdInput,
                        onValueChange = onFormPasswordChange,
                        placeholder = "Stratum 备份密码（明文备份可留空）...",
                        isDark = isDark,
                        enabled = state.isOpen && !displayState.isProcessing,
                        autoFocus = state.isOpen,
                        minHeight = 54.dp,
                        cornerRadius = 16.dp,
                        fontSize = dimens.textLg,
                        visualTransformation =
                            if (showPwd) VisualTransformation.None
                            else PasswordVisualTransformation(),
                        trailingReservedPadding = 36.dp,
                        trailingContent = {
                            Icon(
                                imageVector = if (showPwd) {
                                    Icons.Rounded.VisibilityOff
                                } else {
                                    Icons.Rounded.Visibility
                                },
                                contentDescription = null,
                                tint = mutedText,
                                modifier = Modifier
                                    .align(Alignment.CenterEnd)
                                    .padding(end = 15.dp)
                                    .size(dimens.iconBase)
                                    .jellyClickable { showPwd = !showPwd }
                            )
                        }
                    )
                    if (displayState.isProcessing) {
                        Spacer(Modifier.height(12.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp), strokeWidth = 2.dp
                            )
                            Spacer(Modifier.width(10.dp))
                            Text("正在解密并导入...", fontSize = dimens.textSm, color = mutedText)
                        }
                    }
                    Spacer(Modifier.height(20.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(15.dp)
                    ) {
                        ModalActionButton(
                            "取消", cancelBg, primaryText, Modifier.weight(1f),
                            enabled = state.isOpen && !displayState.isProcessing,
                            onClick = onDismiss
                        )
                        ModalActionButton(
                            label = if (displayState.isProcessing) "导入中..." else "解密并导入",
                            bgColor = if (displayState.isProcessing) cancelBg else importTint,
                            textColor = if (displayState.isProcessing) mutedText else onAccent,
                            modifier = Modifier.weight(1f),
                            enabled = state.isOpen && !displayState.isProcessing
                        ) { onStratumImportConfirm(pwdInput) }
                    }
                }
            }

            CryptoDialogMode.EXPORT -> {
                Column(modifier = Modifier.fillMaxWidth()) {
                val isExport = mode == CryptoDialogMode.EXPORT
                val accentColor = adaptAccentColor(if (isExport) Color(0xFF007AFF) else Color(0xFFAF52DE), isDark)
                val mismatch = isExport && pwdConfirm.isNotEmpty() && pwdInput != pwdConfirm

                Column(
                    modifier = Modifier.fillMaxWidth().padding(bottom = 20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(
                        imageVector = if (isExport) Icons.Rounded.EnhancedEncryption else Icons.Rounded.Key,
                        contentDescription = null,
                        tint = accentColor,
                        modifier = Modifier.size(dimens.iconXl)
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(if (isExport) "安全加密导出" else "解密恢复", fontSize = dimens.textXl, fontWeight = LaClaveBoldWeight, color = primaryText)
                    Spacer(Modifier.height(5.dp))
                    Text("设置独立备份密码 · Argon2id 加密，忘记备份密码无法恢复", fontSize = dimens.textSm, color = mutedText, textAlign = TextAlign.Center)
                }

                LaClaveInputBox(
                    value = pwdInput,
                    onValueChange = onFormPasswordChange,
                    placeholder = "设置备份密码...",
                    isDark = isDark,
                    enabled = state.isOpen && !displayState.isProcessing,
                    autoFocus = state.isOpen,
                    minHeight = 54.dp,
                    cornerRadius = 16.dp,
                    fontSize = dimens.textLg,
                    visualTransformation = if (showPwd) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingReservedPadding = 36.dp,
                    trailingContent = {
                        Icon(
                            imageVector = if (showPwd) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                            contentDescription = null,
                            tint = mutedText,
                            modifier = Modifier
                                .align(Alignment.CenterEnd)
                                .padding(end = 15.dp)
                                .size(dimens.iconBase)
                                .jellyClickable { showPwd = !showPwd }
                        )
                    }
                )

                if (isExport) {
                    Spacer(Modifier.height(15.dp))
                    LaClaveInputBox(
                        value = pwdConfirm,
                        onValueChange = onFormPasswordConfirmChange,
                        placeholder = "再次确认备份密码...",
                        isDark = isDark,
                        enabled = state.isOpen && !displayState.isProcessing,
                        isError = mismatch,
                        minHeight = 54.dp,
                        cornerRadius = 16.dp,
                        fontSize = dimens.textLg,
                        visualTransformation = if (showPwdConfirm) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingReservedPadding = 36.dp,
                        trailingContent = {
                            Icon(
                                imageVector = if (showPwdConfirm) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                contentDescription = null,
                                tint = mutedText,
                                modifier = Modifier
                                    .align(Alignment.CenterEnd)
                                    .padding(end = 15.dp)
                                    .size(dimens.iconBase)
                                    .jellyClickable { showPwdConfirm = !showPwdConfirm }
                            )
                        }
                    )
                    if (mismatch) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "两次输入的备份密码不一致",
                            fontSize = dimens.textXs,
                            color = if (isDark) MaterialTheme.colorScheme.error else Color(0xFFFF3B30),
                            modifier = Modifier.padding(start = 4.dp)
                        )
                    }
                }

                Spacer(Modifier.height(12.dp))
                Text(
                    BackupCryptoService.LOST_PASSWORD_HINT +
                        "下一步将由你选择保存位置，请确认位置确实为本地存储；" +
                        "本应用不做自动云备份。",
                    fontSize = dimens.textXs, color = warnTint
                )
                if (displayState.isProcessing) {
                    Spacer(Modifier.height(12.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(10.dp))
                        Text("正在执行密码学派生...", fontSize = dimens.textSm, color = mutedText)
                    }
                }

                Spacer(Modifier.height(if (isExport) 20.dp else 25.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(15.dp)) {
                    ModalActionButton("取消", cancelBg, primaryText, Modifier.weight(1f), enabled = state.isOpen && !displayState.isProcessing, onClick = onDismiss)
                    ModalActionButton(
                        label = if (displayState.isProcessing) "加密中..." else "选择位置并导出",
                        bgColor = if (mismatch || displayState.isProcessing) cancelBg else accentColor,
                        textColor = if (mismatch || displayState.isProcessing) mutedText else onAccent,
                        modifier = Modifier.weight(1f),
                        enabled = state.isOpen && !displayState.isProcessing && !mismatch
                    ) {
                        if (pwdInput.isBlank()) {
                            onShowAlert("备份密码不能为空")
                            return@ModalActionButton
                        }
                        if (isExport) {
                            if (pwdInput != pwdConfirm) onShowAlert("两次输入的备份密码不一致")
                            else onExportConfirm(pwdInput)
                        } else {
                            onImportConfirm(pwdInput)
                        }
                    }
                }
                }
            }
        }
        }
    }
}

@Composable
private fun ModalActionButton(
    label: String,
    bgColor: Color,
    textColor: Color,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    val dimens = LocalLaClaveDimens.current
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val buttonShape = RoundedCornerShape(16.dp)
    Box(
        modifier = modifier
            .alpha(if (enabled) 1f else 0.6f)
            .shadow(
                elevation = 7.dp,
                shape = buttonShape,
                clip = false,
                ambientColor = bgColor.copy(alpha = if (isDark) 0.35f else 0.22f),
                spotColor = bgColor.copy(alpha = if (isDark) 0.35f else 0.22f)
            )
            .clip(buttonShape)
            .background(glassButtonBrush(bgColor))
            .border(1.dp, glassEdgeBrush(isDark), buttonShape)
            .jellyClickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        GlassTopHighlight(
            isDark = isDark,
            horizontalPadding = 16.dp,
            modifier = Modifier.align(Alignment.TopCenter)
        )
        Text(
            text = label,
            fontSize = dimens.textBase,
            fontWeight = LaClaveBoldWeight,
            color = textColor,
            modifier = Modifier.padding(vertical = 15.dp)
        )
    }
}
