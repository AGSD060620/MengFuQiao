package com.ricardo.mengfuqiao.core.security

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import java.util.concurrent.atomic.AtomicBoolean
import javax.crypto.Cipher

enum class BiometricHardwareType {
    FINGERPRINT,
    FACE,
    NONE
}

/** 强生物识别（Class 3）可用性，决定指纹绑定/解锁是否可走 CryptoObject 路径 */
enum class BiometricAvailability {
    AVAILABLE,
    NO_HARDWARE,
    NONE_ENROLLED,
    UNAVAILABLE
}

/**
 * 原生生物识别认证封装：带并发重入锁防止连点崩溃，收紧为 Class 3 强生物识别（屏蔽 2D 弱面容）。
 * 阶段3 起解锁/启用走 authenticateWithCrypto（CryptoObject 绑定密钥）；
 * 无 CryptoObject 的 authenticate 仅保留给主密码未设置时的一次性 bootstrap。
 */
object BiometricAuthHelper {

    // 指纹/面容（强生物识别）或手机锁屏密码（设备凭据）
    private val ALLOWED_AUTHENTICATORS: Int
        get() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            BiometricManager.Authenticators.BIOMETRIC_STRONG or
                BiometricManager.Authenticators.DEVICE_CREDENTIAL
        } else {
            BiometricManager.Authenticators.BIOMETRIC_STRONG
        }

    private val isPromptActive = AtomicBoolean(false)

    fun resolveHardwareType(context: Context): BiometricHardwareType {
        val pm = context.packageManager
        val hasFingerprint = pm.hasSystemFeature(PackageManager.FEATURE_FINGERPRINT)
        val hasFace = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            pm.hasSystemFeature(PackageManager.FEATURE_FACE)
        return when {
            hasFingerprint -> BiometricHardwareType.FINGERPRINT
            hasFace -> BiometricHardwareType.FACE
            else -> BiometricHardwareType.NONE
        }
    }

    fun canAuthenticate(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P &&
            !context.packageManager.hasSystemFeature(PackageManager.FEATURE_FINGERPRINT)
        ) {
            return false
        }
        val manager = BiometricManager.from(context)
        return manager.canAuthenticate(ALLOWED_AUTHENTICATORS) == BiometricManager.BIOMETRIC_SUCCESS
    }

    /**
     * 强生物识别可用性（阶段3）：绑定密钥只接受 BIOMETRIC_STRONG 授权，
     * 锁屏密码不能替代，因此可用性判定不含 DEVICE_CREDENTIAL。
     */
    fun strongBiometricAvailability(context: Context): BiometricAvailability {
        val manager = BiometricManager.from(context)
        return when (manager.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG)) {
            BiometricManager.BIOMETRIC_SUCCESS -> BiometricAvailability.AVAILABLE
            BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE -> BiometricAvailability.NO_HARDWARE
            BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED -> BiometricAvailability.NONE_ENROLLED
            else -> BiometricAvailability.UNAVAILABLE
        }
    }

    fun canAuthenticateStrong(context: Context): Boolean =
        strongBiometricAvailability(context) == BiometricAvailability.AVAILABLE

    fun resetPromptState() {
        isPromptActive.set(false)
    }

    /**
     * 阶段3 CryptoObject 认证：Cipher 必须由 BiometricKeyManager 以认证绑定密钥构造，
     * 认证成功后回调拿到已授权 Cipher 才能包裹/解封 DEK；无认证不得解封。
     * 仅允许 BIOMETRIC_STRONG，负按钮（如「使用主密码」）触发 onError(ERROR_NEGATIVE_BUTTON)，
     * 调用方据此回退主密码。失败/取消/锁定统一经 onError 报告错误码。
     */
    fun authenticateWithCrypto(
        activity: FragmentActivity,
        cipher: Cipher,
        title: String,
        subtitle: String,
        negativeButtonText: String,
        onSuccess: (Cipher) -> Unit,
        onError: (errorCode: Int, errString: CharSequence) -> Unit
    ) {
        if (!canAuthenticateStrong(activity)) {
            onError(BiometricPrompt.ERROR_HW_UNAVAILABLE, "指纹不可用")
            return
        }
        if (!isPromptActive.compareAndSet(false, true)) {
            onError(BiometricPrompt.ERROR_CANCELED, "验证已在进行中")
            return
        }
        val executor = ContextCompat.getMainExecutor(activity)
        val callback = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                isPromptActive.set(false)
                val authorized = result.cryptoObject?.cipher
                if (authorized == null) {
                    onError(BiometricPrompt.ERROR_UNABLE_TO_PROCESS, "授权对象缺失")
                } else {
                    onSuccess(authorized)
                }
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                isPromptActive.set(false)
                onError(errorCode, errString)
            }

            override fun onAuthenticationFailed() {
                // 单次识别失败由系统弹窗提示重试，直至取消或锁定触发 onAuthenticationError
            }
        }
        val promptInfo = BiometricPrompt.PromptInfo.Builder()
            .setTitle(title)
            .setSubtitle(subtitle)
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
            .setNegativeButtonText(negativeButtonText)
            .build()
        try {
            BiometricPrompt(activity, executor, callback)
                .authenticate(promptInfo, BiometricPrompt.CryptoObject(cipher))
        } catch (_: Exception) {
            isPromptActive.set(false)
            onError(BiometricPrompt.ERROR_HW_UNAVAILABLE, "指纹不可用")
        }
    }

    fun authenticate(
        activity: FragmentActivity,
        onSuccess: () -> Unit,
        onUnavailable: () -> Unit,
        subtitleOverride: String? = null,
        onError: (() -> Unit)? = null
    ) {
        if (!canAuthenticate(activity)) {
            onUnavailable()
            return
        }
        if (!isPromptActive.compareAndSet(false, true)) return

        val executor = ContextCompat.getMainExecutor(activity)
        val callback = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                isPromptActive.set(false)
                onSuccess()
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                // 用户取消或验证失败：主入口停留在启动页可重试；自动填充等场景由 onError 关闭
                isPromptActive.set(false)
                onError?.invoke()
            }

            override fun onAuthenticationFailed() {
                // 系统弹窗会提示重试，直至用户取消或达到系统上限触发 onAuthenticationError
            }
        }

        val subtitle = subtitleOverride ?: resolveBiometricSubtitle(activity)
        val builder = BiometricPrompt.PromptInfo.Builder()
            .setTitle("安全验证")
            .setSubtitle(subtitle)
            .setAllowedAuthenticators(ALLOWED_AUTHENTICATORS)
        // 允许锁屏密码时系统自带“使用锁屏密码”入口，不能再设负按钮
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            builder.setNegativeButtonText("取消")
        }
        val promptInfo = builder.build()

        try {
            BiometricPrompt(activity, executor, callback).authenticate(promptInfo)
        } catch (_: Exception) {
            isPromptActive.set(false)
            onUnavailable()
        }
    }

    private fun resolveBiometricSubtitle(context: Context): String {
        return when (resolveHardwareType(context)) {
            BiometricHardwareType.FINGERPRINT -> "验证指纹或锁屏密码以进入梦浮桥"
            BiometricHardwareType.FACE -> "验证面容或锁屏密码以进入梦浮桥"
            BiometricHardwareType.NONE -> "验证锁屏密码以进入梦浮桥"
        }
    }
}

