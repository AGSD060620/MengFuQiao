package com.ricardo.mengfuqiao.core.security

import android.app.KeyguardManager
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

/** 强生物识别（Class 3）可用性，旧 v1 过渡解封是否可走 CryptoObject 路径 */
enum class BiometricAvailability {
    AVAILABLE,
    NO_HARDWARE,
    NONE_ENROLLED,
    UNAVAILABLE
}

/**
 * 原生设备认证封装：带并发重入锁防止连点崩溃。
 *
 * 日常验证统一走 authenticateWithCrypto：API 30+ 允许 BIOMETRIC_STRONG or
 * DEVICE_CREDENTIAL（指纹或锁屏密码任一授权 Cipher 真解封 DEK）；API < 30
 * 的 CryptoObject 不支持 DEVICE_CREDENTIAL，只能强指纹，文案须如实说明。
 * 无 CryptoObject 的 authenticateLegacyGate 仅保留给旧 key_wrap 存量过渡的
 * 第一步 UI 认证，之后立即 v2 包裹并清除旧路径。
 * authenticateGate 为解锁后查看/复制明文密码等敏感动作的二次门控：
 * 数据已在内存解密，门控只确认本人，取消/失败绝不执行动作。
 */
object BiometricAuthHelper {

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

    /** 系统是否已设置锁屏密码/图案（设备凭据） */
    fun hasDeviceCredential(context: Context): Boolean =
        context.getSystemService(KeyguardManager::class.java)?.isDeviceSecure == true

    /**
     * v2 CryptoObject 认证当前是否可用：API 30+ 指纹或锁屏密码任一即可；
     * API < 30 锁屏密码不能授权 Cipher，只能强指纹。
     */
    fun canAuthenticateDeviceCrypto(context: Context): Boolean {
        val manager = BiometricManager.from(context)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            manager.canAuthenticate(
                BiometricManager.Authenticators.BIOMETRIC_STRONG or
                    BiometricManager.Authenticators.DEVICE_CREDENTIAL
            ) == BiometricManager.BIOMETRIC_SUCCESS
        } else {
            canAuthenticateStrong(context)
        }
    }

    /** 设备认证不可用时的如实文案（区分 API<30 锁屏不能解封的限制） */
    fun deviceAuthUnavailableMessage(context: Context): String = when {
        Build.VERSION.SDK_INT < Build.VERSION_CODES.R && hasDeviceCredential(context) ->
            "当前系统版本（Android 10 及以下）锁屏密码不能解封保险库，请录入指纹后重试"
        else ->
            "未检测到可用的指纹或锁屏密码，请先在系统设置中设置锁屏密码（或录入指纹）"
    }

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
     * CryptoObject 认证：Cipher 必须由 DeviceKeyManager（v2）或旧
     * BiometricKeyManager（v1 过渡）以认证绑定密钥构造，认证成功后回调拿到
     * 已授权 Cipher 才能包裹/解封 DEK；无认证不得解封。
     * API 30+ 允许指纹或锁屏密码，系统自带锁屏入口，故不设负按钮；
     * API < 30 仅强指纹，负按钮为「取消」。
     */
    fun authenticateWithCrypto(
        activity: FragmentActivity,
        cipher: Cipher,
        title: String,
        subtitle: String,
        // 旧 v1 过渡解封时为 false：v1 密钥只认强指纹，锁屏密码授权不了它，
        // 弹窗只给指纹 + 负按钮（改用一次性旧主密码）；v2 日常验证为 true
        allowDeviceCredential: Boolean = true,
        negativeButtonText: String = "取消",
        onSuccess: (Cipher) -> Unit,
        onError: (errorCode: Int, errString: CharSequence) -> Unit
    ) {
        val available = if (allowDeviceCredential) {
            canAuthenticateDeviceCrypto(activity)
        } else {
            canAuthenticateStrong(activity)
        }
        if (!available) {
            onError(
                BiometricPrompt.ERROR_HW_UNAVAILABLE,
                deviceAuthUnavailableMessage(activity)
            )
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
        val builder = BiometricPrompt.PromptInfo.Builder()
            .setTitle(title)
            .setSubtitle(subtitle)
        if (allowDeviceCredential && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            builder.setAllowedAuthenticators(
                BiometricManager.Authenticators.BIOMETRIC_STRONG or
                    BiometricManager.Authenticators.DEVICE_CREDENTIAL
            )
        } else {
            builder.setAllowedAuthenticators(
                BiometricManager.Authenticators.BIOMETRIC_STRONG
            )
            builder.setNegativeButtonText(negativeButtonText)
        }
        try {
            BiometricPrompt(activity, executor, callback)
                .authenticate(builder.build(), BiometricPrompt.CryptoObject(cipher))
        } catch (_: Exception) {
            isPromptActive.set(false)
            onError(BiometricPrompt.ERROR_HW_UNAVAILABLE, "指纹或锁屏密码不可用")
        }
    }

    /**
     * 解锁后敏感动作的通用门控（无 CryptoObject）：查看明文密码、复制密码、
     * 显示/复制保险库敏感字段与历史密码、显示 TOTP 密钥前先验证本人。
     * API 30+ 指纹或锁屏密码任一（系统自带锁屏入口，不设负按钮）；
     * API < 30 BiometricPrompt 不能组合锁屏密码，只能强指纹 +「取消」。
     * 验证不可用、取消或失败都走 onError，调用方不得执行动作（保持遮蔽）。
     */
    fun authenticateGate(
        activity: FragmentActivity,
        title: String,
        onSuccess: () -> Unit,
        onError: (errorCode: Int, errString: CharSequence) -> Unit
    ) {
        val manager = BiometricManager.from(activity)
        val authenticators = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            BiometricManager.Authenticators.BIOMETRIC_STRONG or
                BiometricManager.Authenticators.DEVICE_CREDENTIAL
        } else {
            BiometricManager.Authenticators.BIOMETRIC_STRONG
        }
        if (manager.canAuthenticate(authenticators) != BiometricManager.BIOMETRIC_SUCCESS) {
            onError(
                BiometricPrompt.ERROR_HW_UNAVAILABLE,
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R &&
                    hasDeviceCredential(activity)
                ) {
                    "当前系统版本（Android 10 及以下）只能用指纹验证，请录入指纹后重试"
                } else {
                    "未检测到可用的指纹或锁屏密码，请先在系统设置中设置锁屏密码（或录入指纹）"
                }
            )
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
                onSuccess()
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                isPromptActive.set(false)
                onError(errorCode, errString)
            }

            override fun onAuthenticationFailed() {
                // 系统弹窗会提示重试，直至用户取消或达到系统上限触发 onAuthenticationError
            }
        }

        val builder = BiometricPrompt.PromptInfo.Builder()
            .setTitle(title)
            .setSubtitle(
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    "验证指纹或锁屏密码"
                } else {
                    "验证指纹"
                }
            )
            .setAllowedAuthenticators(authenticators)
        // 允许锁屏密码时系统自带入口，不能再设负按钮
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            builder.setNegativeButtonText("取消")
        }

        try {
            BiometricPrompt(activity, executor, callback).authenticate(builder.build())
        } catch (_: Exception) {
            isPromptActive.set(false)
            onError(BiometricPrompt.ERROR_HW_UNAVAILABLE, "指纹或锁屏密码不可用")
        }
    }

    /**
     * 旧 key_wrap 存量过渡第一步的 UI 认证（无 CryptoObject）：旧包裹无认证
     * 绑定，只能先经指纹/锁屏确认本人，再取得 DEK 立即 v2 包裹并清除旧路径。
     * 日常解锁绝不走此路径。
     */
    fun authenticateLegacyGate(
        activity: FragmentActivity,
        onSuccess: () -> Unit,
        onUnavailable: () -> Unit,
        onError: (() -> Unit)? = null
    ) {
        val manager = BiometricManager.from(activity)
        val authenticators = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            BiometricManager.Authenticators.BIOMETRIC_STRONG or
                BiometricManager.Authenticators.DEVICE_CREDENTIAL
        } else {
            BiometricManager.Authenticators.BIOMETRIC_STRONG
        }
        if (manager.canAuthenticate(authenticators) != BiometricManager.BIOMETRIC_SUCCESS) {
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
                isPromptActive.set(false)
                onError?.invoke()
            }

            override fun onAuthenticationFailed() {
                // 系统弹窗会提示重试，直至用户取消或达到系统上限触发 onAuthenticationError
            }
        }

        val builder = BiometricPrompt.PromptInfo.Builder()
            .setTitle("一次性过渡验证")
            .setSubtitle("验证指纹或锁屏密码，之后只用指纹和锁屏密码解锁")
            .setAllowedAuthenticators(authenticators)
        // 允许锁屏密码时系统自带入口，不能再设负按钮
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            builder.setNegativeButtonText("取消")
        }

        try {
            BiometricPrompt(activity, executor, callback).authenticate(builder.build())
        } catch (_: Exception) {
            isPromptActive.set(false)
            onUnavailable()
        }
    }
}
