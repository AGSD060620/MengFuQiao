package com.ricardo.mengfuqiao.core.crypto

import android.security.keystore.KeyPermanentlyInvalidatedException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * 旧 v1 指纹绑定密钥（alias mengfuqiao_biometric_kek_v1）——仅存量过渡保留。
 *
 * 旧契约：仅 AUTH_BIOMETRIC_STRONG、setInvalidatedByBiometricEnrollment(true)，
 * 锁屏密码不能解封。认证方式调整后不再生成 v1 密钥、不再写 v1 包裹；本类只剩
 * 过渡首次解锁时经 CryptoObject 解封旧包裹，以及过渡成功后删除旧密钥。
 * 全部存量用户完成过渡后可整文件删除。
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

    private fun loadKey(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        val entry = keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry
            ?: throw IllegalStateException("BIOMETRIC_KEY_NOT_FOUND: 旧指纹绑定密钥不存在")
        return entry.secretKey
    }

    /** 构造待 CryptoObject 授权的解密 Cipher（过渡时解封旧 v1 包裹） */
    fun newDecryptCipher(wrapIvBase64: String): Cipher {
        val ivBytes = Base64.decode(wrapIvBase64.trim())
        val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, loadKey(), GCMParameterSpec(GCM_TAG_LENGTH_BITS, ivBytes))
        return cipher
    }

    /** 用已获授权的 Cipher 解封旧 v1 包裹的 DEK；未经认证由 Keystore 拒绝 */
    fun unwrapDekWithAuthorizedCipher(
        authorizedCipher: Cipher,
        wrappedDekBase64: String,
        dekVersion: Int
    ): ByteArray {
        authorizedCipher.updateAAD(wrapAad(dekVersion))
        return authorizedCipher.doFinal(Base64.decode(wrappedDekBase64.trim()))
    }

    fun isKeyInvalidated(e: Throwable): Boolean =
        e is KeyPermanentlyInvalidatedException ||
            generateSequence(e.cause) { it.cause }.any { it is KeyPermanentlyInvalidatedException }
}
