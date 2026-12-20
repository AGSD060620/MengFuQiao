package com.ricardo.mengfuqiao.ui.components

import android.content.Context
import android.content.ContextWrapper
import android.widget.Toast
import androidx.biometric.BiometricPrompt
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.fragment.app.FragmentActivity
import com.ricardo.mengfuqiao.core.security.BiometricAuthHelper

/**
 * 解锁后敏感动作的二次验证门控（查看/复制明文密码、敏感字段、TOTP 密钥）。
 *
 * 用法：val gate = rememberSensitiveGate()，点击时 gate("查看密码") { 显示明文 }。
 * 先弹 BiometricPrompt（指纹或锁屏密码，见 BiometricAuthHelper.authenticateGate），
 * 验证通过才执行动作；取消/失败不执行（保持遮蔽），除用户主动取消外以
 * Toast 说明原因。隐藏明文、复制账号、复制 TOTP 动态码不走此门控。
 */
@Composable
fun rememberSensitiveGate(): (title: String, action: () -> Unit) -> Unit {
    val context = LocalContext.current
    return remember(context) {
        { title, action ->
            val activity = context.findFragmentActivity()
            if (activity == null) {
                Toast.makeText(context, "无法验证身份，已取消", Toast.LENGTH_SHORT).show()
            } else {
                BiometricAuthHelper.authenticateGate(
                    activity = activity,
                    title = title,
                    onSuccess = action,
                    onError = { errorCode, errString ->
                        // 用户主动取消不打扰；其余（不可用/锁定/失败）如实提示
                        if (errorCode != BiometricPrompt.ERROR_USER_CANCELED &&
                            errorCode != BiometricPrompt.ERROR_NEGATIVE_BUTTON
                        ) {
                            Toast.makeText(context, errString, Toast.LENGTH_SHORT).show()
                        }
                    }
                )
            }
        }
    }
}

private fun Context.findFragmentActivity(): FragmentActivity? {
    var ctx: Context? = this
    while (ctx is ContextWrapper) {
        if (ctx is FragmentActivity) return ctx
        ctx = ctx.baseContext
    }
    return ctx as? FragmentActivity
}
