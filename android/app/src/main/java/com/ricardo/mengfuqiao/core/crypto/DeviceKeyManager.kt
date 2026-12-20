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
 * 设备认证绑定密钥 v2：Keystore AES-256-GCM，DEK 唯一包裹方式。
 *
 * 认证契约（指纹和锁屏密码够了，不再有主密码）：
 * - setUserAuthenticationRequired(true)，每次使用都需认证（有效期 0 / -1）；
 * - API 30+：setUserAuthenticationParameters(0, AUTH_BIOMETRIC_STRONG or
 *   AUTH_DEVICE_CREDENTIAL)，强指纹与锁屏密码任一即可经 BiometricPrompt
 *   CryptoObject 授权 Cipher 真解封 DEK（不是 UI 门）；
 * - setInvalidatedByBiometricEnrollment(false)：关键权衡——若为 true，新增/删除
 *   指纹会让密钥永久失效，锁屏密码也解不开，在无主密码兜底时等于丢数据。
 *   代价是新录入的指纹同样能解锁（与系统锁屏本身的信任模型一致：能录入指纹
 *   必须先通过锁屏密码）。取消锁屏密码本身仍会使密钥失效，只能靠备份恢复；
 * - StrongBox 优先，硬件不支持或生成失败时回退 TEE；
 * - API < 30：setUserAuthenticationValidityDurationSeconds(-1)。该版本
 *   CryptoObject + DEVICE_CREDENTIAL 不受支持，锁屏密码无法授权 Cipher，
 *   实际只能指纹解封，界面文案必须如实说明（minSdk 24 保留此兼容路径，
 *   以 API 30+ 为准）。
 *
 * 包裹密文存 vault_meta.wrappedDekByDevice(+Iv)，值带 "v2:" 前缀标记以区分
 * 旧 v1 指纹包裹（无前缀的纯 Base64），过渡取消/中断时不会误判；AAD 绑定
 * dekVersion 且与旧域分离，防止跨域替换。
 */
@OptIn(ExperimentalEncodingApi::class)
object DeviceKeyManager {

    const val KEY_ALIAS = "mengfuqiao_device_kek_v2"
    const val WRAP_PREFIX = "v2:"
    private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
    private const val AES_GCM_TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_TAG_LENGTH_BITS = 128

    private fun wrapAad(dekVersion: Int): ByteArray =
        "vault_meta|device-v2|dekVersion=$dekVersion".toByteArray(Charsets.UTF_8)

    /** 该包裹值是否为 v2 设备包裹（旧 v1 包裹为无前缀纯 Base64） */
    fun isV2Wrap(wrappedDekByDevice: String?): Boolean =
        wrappedDekByDevice?.startsWith(WRAP_PREFIX) == true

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
     * 生成全新 v2 密钥（先删旧别名）。仅在首次创建、存量过渡、绑定损坏后
     * 重新绑定时调用；健康绑定绝不重建，否则旧包裹立即失效。
     * StrongBox 生成失败时清理残留并回退 TEE。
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

        // 指纹集变更不失效：否则锁屏密码也解不开、无主密码兜底会丢数据（见类注释）
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            builder.setInvalidatedByBiometricEnrollment(false)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            builder.setUserAuthenticationParameters(
                0,
                KeyProperties.AUTH_BIOMETRIC_STRONG or
                    KeyProperties.AUTH_DEVICE_CREDENTIAL
            )
        } else {
            // API < 30 无 AUTH_DEVICE_CREDENTIAL 的 CryptoObject 支持，
            // 每次使用需强生物识别认证（锁屏密码不能授权此 Cipher）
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
            ?: throw IllegalStateException("DEVICE_KEY_NOT_FOUND: 设备认证绑定密钥不存在")
        return entry.secretKey
    }

    /**
     * 构造待 BiometricPrompt CryptoObject 授权的加密 Cipher（创建/过渡/重新绑定时包裹 DEK）。
     * 密钥已失效时在此抛 KeyPermanentlyInvalidatedException。
     */
    fun newEncryptCipher(): Cipher {
        val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, loadKey())
        return cipher
    }

    /**
     * 构造待 BiometricPrompt CryptoObject 授权的解密 Cipher（解锁/导出再验证时解封 DEK）。
     * 密钥已失效（如取消锁屏密码）时在此抛 KeyPermanentlyInvalidatedException。
     */
    fun newDecryptCipher(wrapIvBase64: String): Cipher {
        val ivBytes = Base64.decode(wrapIvBase64.trim())
        val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, loadKey(), GCMParameterSpec(GCM_TAG_LENGTH_BITS, ivBytes))
        return cipher
    }

    /**
     * 用已获 CryptoObject 授权的 Cipher 包裹 DEK，返回 (带 v2: 前缀的包裹值, wrapIvBase64)。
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
            ?: throw IllegalStateException("DEVICE_WRAP_IV_MISSING")
        return (WRAP_PREFIX + Base64.encode(wrapped)) to Base64.encode(iv)
    }

    /**
     * 用已获 CryptoObject 授权的 Cipher 解封 DEK。未经认证调用将由 Keystore 拒绝；
     * AAD 不匹配或密文被篡改时抛 AEADBadTagException。
     */
    fun unwrapDekWithAuthorizedCipher(
        authorizedCipher: Cipher,
        wrappedDekByDevice: String,
        dekVersion: Int
    ): ByteArray {
        require(isV2Wrap(wrappedDekByDevice)) { "不是 v2 设备包裹" }
        authorizedCipher.updateAAD(wrapAad(dekVersion))
        return authorizedCipher.doFinal(
            Base64.decode(wrappedDekByDevice.removePrefix(WRAP_PREFIX).trim())
        )
    }

    /** 判定异常是否为密钥永久失效（取消锁屏等），供调用方标记绑定损坏 */
    fun isKeyInvalidated(e: Throwable): Boolean =
        e is KeyPermanentlyInvalidatedException ||
            generateSequence(e.cause) { it.cause }.any { it is KeyPermanentlyInvalidatedException }
}
