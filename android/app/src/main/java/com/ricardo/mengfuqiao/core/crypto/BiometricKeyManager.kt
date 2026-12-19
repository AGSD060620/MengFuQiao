package com.ricardo.mengfuqiao.core.crypto

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * 阶段3 生物识别绑定密钥：Keystore AES-256-GCM，与旧无认证 KEK（laclave_kek）别名隔离。
 *
 * 安全契约：
 * - setUserAuthenticationRequired(true) + 每次使用都需认证（有效期 0 / -1），
 *   包裹与解封 DEK 都必须经 BiometricPrompt CryptoObject 授权的 Cipher 完成，
 *   无认证时 Cipher.doFinal 由 Keystore 拒绝（UserNotAuthenticatedException）；
 * - setInvalidatedByBiometricEnrollment(true)：新增/删除指纹后密钥永久失效，
 *   Cipher 初始化抛 KeyPermanentlyInvalidatedException，调用方回退主密码并清除绑定；
 * - StrongBox 优先，硬件不支持或生成失败时回退 TEE；
 * - DEK 包裹密文存 vault_meta.wrappedDekByDevice(+Iv)，AAD 绑定 dekVersion，
 *   与主密码包裹的 AAD 域分离，防止跨域替换。
 */
@OptIn(ExperimentalEncodingApi::class)
object BiometricKeyManager {

    const val KEY_ALIAS = "mengfuqiao_biometric_kek_v1"
    private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
    private const val AES_GCM_TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_TAG_LENGTH_BITS = 128

    private fun wrapAad(dekVersion: Int): ByteArray =
        "vault_meta|device|dekVersion=$dekVersion".toByteArray(Charsets.UTF_8)

    fun keyExists(): Boolean = runCatching {
        KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }.containsAlias(KEY_ALIAS)
    }.getOrDefault(false)

    fun deleteKey() {
        runCatching {
            val keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
            if (keyStore.containsAlias(KEY_ALIAS)) keyStore.deleteEntry(KEY_ALIAS)
        }
    }

    /**
     * 启用指纹绑定时生成全新密钥（先删旧别名，保证绑定的是当前指纹集）。
     * StrongBox 生成失败（含部分机型 StrongBox 不支持认证绑定）时清理残留并回退 TEE。
     */
    @Synchronized
    fun createFreshKey() {
        deleteKey()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                generateKey(useStrongBox = true)
                return
            } catch (_: Exception) {
                deleteKey()
            }
        }
        generateKey(useStrongBox = false)
    }

    private fun generateKey(useStrongBox: Boolean) {
        val builder = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setUserAuthenticationRequired(true)
            // 随机 IV 强制（默认即 true，显式声明防回归）
            .setRandomizedEncryptionRequired(true)

        // 新增/删除生物识别信息后密钥失效（API 24+，minSdk=24 恒可用，仍做版本守卫）
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            builder.setInvalidatedByBiometricEnrollment(true)
        }
        // 每次使用都需强生物识别认证：API 30+ 用新接口限定 BIOMETRIC_STRONG，
        // 设备凭据（锁屏密码）不授权此密钥——回退路径是主密码，不是锁屏密码。
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            builder.setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)
        } else {
            @Suppress("DEPRECATION")
            builder.setUserAuthenticationValidityDurationSeconds(-1)
        }
        if (useStrongBox && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            builder.setIsStrongBoxBacked(true)
        }

        val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        keyGenerator.init(builder.build())
        keyGenerator.generateKey()
    }

    private fun loadKey(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        val entry = keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry
            ?: throw IllegalStateException("BIOMETRIC_KEY_NOT_FOUND: 指纹绑定密钥不存在")
        return entry.secretKey
    }

    /**
     * 构造待 BiometricPrompt CryptoObject 授权的加密 Cipher（启用绑定时包裹 DEK）。
     * 密钥已失效时在此抛 KeyPermanentlyInvalidatedException。
     */
    fun newEncryptCipher(): Cipher {
        val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, loadKey())
        return cipher
    }

    /**
     * 构造待 BiometricPrompt CryptoObject 授权的解密 Cipher（指纹解锁时解封 DEK）。
     * 密钥已失效时在此抛 KeyPermanentlyInvalidatedException，调用方须回退主密码。
     */
    fun newDecryptCipher(wrapIvBase64: String): Cipher {
        val ivBytes = Base64.decode(wrapIvBase64.trim())
        val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, loadKey(), GCMParameterSpec(GCM_TAG_LENGTH_BITS, ivBytes))
        return cipher
    }

    /**
     * 用已获 CryptoObject 授权的 Cipher 包裹 DEK，返回 (wrappedDekBase64, wrapIvBase64)。
     * 未经认证调用将由 Keystore 抛 UserNotAuthenticatedException。
     */
    fun wrapDekWithAuthorizedCipher(
        authorizedCipher: Cipher,
        dekBytes: ByteArray,
        dekVersion: Int
    ): Pair<String, String> {
        require(dekBytes.size == 32) { "DEK 必须为 32 字节 (256-bit)" }
        authorizedCipher.updateAAD(wrapAad(dekVersion))
        val wrapped = authorizedCipher.doFinal(dekBytes)
        val iv = authorizedCipher.iv
            ?: throw IllegalStateException("BIOMETRIC_WRAP_IV_MISSING")
        return Base64.encode(wrapped) to Base64.encode(iv)
    }

    /**
     * 用已获 CryptoObject 授权的 Cipher 解封 DEK。未经认证调用将由 Keystore 拒绝；
     * AAD 不匹配或密文被篡改时抛 AEADBadTagException，调用方回退主密码。
     */
    fun unwrapDekWithAuthorizedCipher(
        authorizedCipher: Cipher,
        wrappedDekBase64: String,
        dekVersion: Int
    ): ByteArray {
        authorizedCipher.updateAAD(wrapAad(dekVersion))
        return authorizedCipher.doFinal(Base64.decode(wrappedDekBase64.trim()))
    }

    /** 判定异常是否为密钥永久失效（指纹集变更），供调用方决定清除绑定 */
    fun isKeyInvalidated(e: Throwable): Boolean =
        e is KeyPermanentlyInvalidatedException ||
            generateSequence(e.cause) { it.cause }.any { it is KeyPermanentlyInvalidatedException }
}
