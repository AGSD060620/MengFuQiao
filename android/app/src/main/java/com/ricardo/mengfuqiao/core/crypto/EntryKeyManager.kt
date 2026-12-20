package com.ricardo.mengfuqiao.core.crypto

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * 入口验证关闭时的 DEK 包裹（用户在设置中主动关闭「进软件验证」后才存在）。
 *
 * 安全模型（风险必须在设置文案中明说）：
 * - 密钥是 Android Keystore 内的 AES-256-GCM 密钥（StrongBox 优先），
 *   不可导出、绑定本机硬件；但不要求用户认证——应用进程能直接解封 DEK，
 *   打开应用即进入。拿到已解锁手机的人打开应用就能看到条目列表
 *   （标题/账号/分类等），敏感内容查看/复制仍需指纹/锁屏验证门控，
 *   但 DEK 已在内存，门控是界面层防线而非密码学防线（Root/恶意软件
 *   可绕过）。这正是关闭入口验证的代价，用户知情选择。
 * - 重新开启入口验证时立即删除本密钥与包裹，恢复 v2 设备密钥
 *   CryptoObject 真解封（见 DeviceKeyManager），不留无认证通道。
 * - 包裹密文+IV 存 DataStore（entry_wrap），AAD 与 v2 域分离。
 */
@OptIn(ExperimentalEncodingApi::class)
object EntryKeyManager {

    const val KEY_ALIAS = "mengfuqiao_entry_kek_noauth"
    private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private val AAD = "entry-noauth|dek-wrap|v1".toByteArray(Charsets.UTF_8)

    fun keyExists(): Boolean = runCatching {
        KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
            .containsAlias(KEY_ALIAS)
    }.getOrDefault(false)

    fun deleteKey() {
        runCatching {
            val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
            if (ks.containsAlias(KEY_ALIAS)) ks.deleteEntry(KEY_ALIAS)
        }
    }

    @Synchronized
    private fun getOrCreateKey(): SecretKey {
        val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        (ks.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.let {
            return it.secretKey
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                return generateKey(useStrongBox = true)
            } catch (_: Exception) {
                deleteKey()
            }
        }
        return generateKey(useStrongBox = false)
    }

    private fun generateKey(useStrongBox: Boolean): SecretKey {
        val builder = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            // 明确不要求用户认证：这是「关闭入口验证」的实现前提，风险见类注释
            .setUserAuthenticationRequired(false)
            .setRandomizedEncryptionRequired(true)
        if (useStrongBox && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            builder.setIsStrongBoxBacked(true)
        }
        val generator = KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER
        )
        generator.init(builder.build())
        return generator.generateKey()
    }

    /** 包裹 DEK，返回 (wrappedBase64, ivBase64) */
    fun wrapDek(dekBytes: ByteArray): Pair<String, String> {
        require(dekBytes.size == 32) { "DEK 必须为 32 字节" }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        cipher.updateAAD(AAD)
        val wrapped = cipher.doFinal(dekBytes)
        val iv = cipher.iv ?: throw IllegalStateException("ENTRY_WRAP_IV_MISSING")
        return Base64.encode(wrapped) to Base64.encode(iv)
    }

    fun unwrapDek(wrappedBase64: String, ivBase64: String): ByteArray {
        val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        val key = (ks.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.secretKey
            ?: throw IllegalStateException("ENTRY_KEY_NOT_FOUND")
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(
            Cipher.DECRYPT_MODE, key,
            GCMParameterSpec(128, Base64.decode(ivBase64.trim()))
        )
        cipher.updateAAD(AAD)
        return cipher.doFinal(Base64.decode(wrappedBase64.trim()))
    }
}
