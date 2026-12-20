package com.ricardo.mengfuqiao.ui.auth

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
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
import com.ricardo.mengfuqiao.ui.components.LaClaveInputBox
import com.ricardo.mengfuqiao.ui.components.LaClaveModalContainer
import com.ricardo.mengfuqiao.ui.state.LegacyTransitionState

/**
 * 一次性旧主密码过渡对话框：仅存量用户首次解锁时出现。
 * 验证通过后立即改用指纹和锁屏密码绑定，旧主密码随即失效、永不再用；
 * 取消则保留旧包裹，下次解锁再过渡，数据不受影响。
 */
@Composable
fun LegacyMasterPasswordDialog(
    state: LegacyTransitionState,
    isDark: Boolean,
    onDismiss: () -> Unit,
    onSubmitVerify: (CharArray) -> Unit
) {
    if (!state.showDialog) return

    var password by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    var localError by remember { mutableStateOf<String?>(null) }
    val error = localError ?: state.errorMessage

    LaClaveModalContainer(
        isDark = isDark,
        visible = true,
        onDismiss = onDismiss,
        dismissOnBackdrop = !state.isProcessing,
        dismissOnBackPress = !state.isProcessing
    ) {
        Text(
            text = "一次性过渡验证",
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = "输入旧主密码完成一次性过渡，之后只用指纹和锁屏密码解锁，" +
                "旧主密码将失效。取消不会丢失数据，下次解锁可再过渡。",
            fontSize = 13.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(16.dp))
        LaClaveInputBox(
            value = password,
            onValueChange = { password = it; localError = null },
            placeholder = "旧主密码",
            isDark = isDark,
            enabled = !state.isProcessing,
            visualTransformation = if (showPassword) {
                VisualTransformation.None
            } else {
                PasswordVisualTransformation()
            },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            trailingContent = {
                Icon(
                    imageVector = if (showPassword) {
                        Icons.Rounded.VisibilityOff
                    } else {
                        Icons.Rounded.Visibility
                    },
                    contentDescription = if (showPassword) "隐藏密码" else "显示密码",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .padding(end = 12.dp)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) { showPassword = !showPassword }
                )
            },
            trailingReservedPadding = 44.dp
        )
        if (error != null) {
            Spacer(Modifier.height(10.dp))
            Text(text = error, fontSize = 13.sp, color = MaterialTheme.colorScheme.error)
        }
        Spacer(Modifier.height(20.dp))
        Row(modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .background(
                        if (isDark) MaterialTheme.colorScheme.surfaceContainerHigh
                        else Color(0xFFF4F4F4),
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
                        if (password.isEmpty()) {
                            localError = "请输入旧主密码"
                        } else {
                            onSubmitVerify(password.toCharArray())
                            password = ""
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
                        text = "验证并过渡",
                        color = MaterialTheme.colorScheme.onPrimary,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}
