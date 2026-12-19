package com.ricardo.mengfuqiao.ui.auth

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ricardo.mengfuqiao.core.crypto.MasterPasswordEngine
import com.ricardo.mengfuqiao.ui.components.LaClaveInputBox
import com.ricardo.mengfuqiao.ui.components.LaClaveModalContainer
import com.ricardo.mengfuqiao.ui.state.MasterPasswordDialogMode
import com.ricardo.mengfuqiao.ui.state.MasterPasswordState

/**
 * 主密码对话框（阶段2）：首次设置 / 验证解锁 / 修改，三种模式共用。
 * 设置与修改含两次确认、强度提示与遗失不可恢复警告；验证失败文案统一。
 */
@Composable
fun MasterPasswordDialog(
    state: MasterPasswordState,
    isDark: Boolean,
    onDismiss: () -> Unit,
    onSubmitVerify: (CharArray) -> Unit,
    onSubmitSetup: (CharArray) -> Unit,
    onSubmitChange: (CharArray, CharArray) -> Unit
) {
    val mode = state.dialogMode
    if (mode == MasterPasswordDialogMode.NONE) return

    var oldPassword by remember(mode) { mutableStateOf("") }
    var password by remember(mode) { mutableStateOf("") }
    var confirm by remember(mode) { mutableStateOf("") }
    var showPassword by remember(mode) { mutableStateOf(false) }
    var localError by remember(mode) { mutableStateOf<String?>(null) }

    val title = when (mode) {
        MasterPasswordDialogMode.SETUP -> "设置主密码"
        MasterPasswordDialogMode.VERIFY -> "输入主密码"
        MasterPasswordDialogMode.CHANGE -> "修改主密码"
        MasterPasswordDialogMode.NONE -> ""
    }
    val strength = if (password.isNotEmpty()) {
        MasterPasswordEngine.evaluateStrength(password.toCharArray())
    } else {
        null
    }
    val error = localError ?: state.errorMessage

    LaClaveModalContainer(
        isDark = isDark,
        visible = true,
        onDismiss = onDismiss,
        dismissOnBackdrop = !state.isProcessing && mode != MasterPasswordDialogMode.SETUP,
        dismissOnBackPress = !state.isProcessing && mode != MasterPasswordDialogMode.SETUP
    ) {
        Text(
            text = title,
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = when (mode) {
                MasterPasswordDialogMode.SETUP ->
                    "主密码是保险库的根验证方式，指纹只是便捷解锁。忘记主密码将无法恢复数据，请务必牢记并做好加密备份。"
                MasterPasswordDialogMode.CHANGE ->
                    "验证原主密码后设置新主密码。忘记主密码将无法恢复数据。"
                else -> "使用主密码解锁保险库。"
            },
            fontSize = 13.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(16.dp))

        if (mode == MasterPasswordDialogMode.CHANGE) {
            PasswordField(
                value = oldPassword,
                onValueChange = { oldPassword = it; localError = null },
                placeholder = "原主密码",
                isDark = isDark,
                enabled = !state.isProcessing,
                show = showPassword,
                onToggleShow = { showPassword = !showPassword }
            )
            Spacer(Modifier.height(12.dp))
        }
        PasswordField(
            value = password,
            onValueChange = { password = it; localError = null },
            placeholder = if (mode == MasterPasswordDialogMode.VERIFY) "主密码" else "新主密码（至少 8 位）",
            isDark = isDark,
            enabled = !state.isProcessing,
            show = showPassword,
            onToggleShow = { showPassword = !showPassword }
        )
        if (mode != MasterPasswordDialogMode.VERIFY && strength != null) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = "强度：" + when (strength) {
                    MasterPasswordEngine.Strength.WEAK -> "弱，建议加长并混合字符"
                    MasterPasswordEngine.Strength.FAIR -> "一般"
                    MasterPasswordEngine.Strength.GOOD -> "良好"
                    MasterPasswordEngine.Strength.STRONG -> "强"
                },
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (mode != MasterPasswordDialogMode.VERIFY) {
            Spacer(Modifier.height(12.dp))
            PasswordField(
                value = confirm,
                onValueChange = { confirm = it; localError = null },
                placeholder = "再次输入确认",
                isDark = isDark,
                enabled = !state.isProcessing,
                show = showPassword,
                onToggleShow = { showPassword = !showPassword }
            )
        }
        if (error != null) {
            Spacer(Modifier.height(10.dp))
            Text(text = error, fontSize = 13.sp, color = MaterialTheme.colorScheme.error)
        }
        Spacer(Modifier.height(20.dp))
        Row(modifier = Modifier.fillMaxWidth()) {
            if (mode != MasterPasswordDialogMode.SETUP) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .background(
                            if (isDark) MaterialTheme.colorScheme.surfaceContainerHigh
                            else Color(0xFFF5F5F7),
                            RoundedCornerShape(14.dp)
                        )
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            enabled = !state.isProcessing
                        ) { onDismiss() },
                    contentAlignment = Alignment.Center
                ) {
                    Text("取消", color = MaterialTheme.colorScheme.onSurface)
                }
                Spacer(Modifier.padding(horizontal = 6.dp))
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(14.dp))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        enabled = !state.isProcessing
                    ) {
                        when (mode) {
                            MasterPasswordDialogMode.VERIFY -> {
                                if (password.isEmpty()) {
                                    localError = "请输入主密码"
                                } else {
                                    onSubmitVerify(password.toCharArray())
                                    password = ""
                                }
                            }
                            MasterPasswordDialogMode.SETUP -> {
                                when {
                                    password.length < 8 -> localError = "主密码至少 8 位"
                                    password != confirm -> localError = "两次输入不一致"
                                    else -> {
                                        onSubmitSetup(password.toCharArray())
                                        password = ""; confirm = ""
                                    }
                                }
                            }
                            MasterPasswordDialogMode.CHANGE -> {
                                when {
                                    oldPassword.isEmpty() -> localError = "请输入原主密码"
                                    password.length < 8 -> localError = "新主密码至少 8 位"
                                    password != confirm -> localError = "两次输入不一致"
                                    else -> {
                                        onSubmitChange(
                                            oldPassword.toCharArray(),
                                            password.toCharArray()
                                        )
                                        oldPassword = ""; password = ""; confirm = ""
                                    }
                                }
                            }
                            MasterPasswordDialogMode.NONE -> Unit
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                if (state.isProcessing) {
                    CircularProgressIndicator(
                        modifier = Modifier.height(20.dp),
                        color = MaterialTheme.colorScheme.onPrimary,
                        strokeWidth = 2.dp
                    )
                } else {
                    Text(
                        text = when (mode) {
                            MasterPasswordDialogMode.VERIFY -> "解锁"
                            MasterPasswordDialogMode.SETUP -> "设置并进入"
                            else -> "确认修改"
                        },
                        color = MaterialTheme.colorScheme.onPrimary,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

@Composable
private fun PasswordField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    isDark: Boolean,
    enabled: Boolean,
    show: Boolean,
    onToggleShow: () -> Unit
) {
    LaClaveInputBox(
        value = value,
        onValueChange = onValueChange,
        placeholder = placeholder,
        isDark = isDark,
        enabled = enabled,
        visualTransformation = if (show) {
            VisualTransformation.None
        } else {
            PasswordVisualTransformation()
        },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        trailingContent = {
            Icon(
                imageVector = if (show) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                contentDescription = if (show) "隐藏密码" else "显示密码",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(end = 12.dp)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { onToggleShow() }
            )
        },
        trailingReservedPadding = 44.dp
    )
}
