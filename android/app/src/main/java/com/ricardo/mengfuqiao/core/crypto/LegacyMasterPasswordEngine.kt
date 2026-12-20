package com.ricardo.mengfuqiao.core.crypto

import com.ricardo.mengfuqiao.data.db.entities.VaultMetaEntity
import javax.crypto.AEADBadTagException
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * 旧主密码过渡解封——仅存量过渡保留的最小代码。
 *
 * 认证方式调整后主密码不再设置/修改/日常使用；本类只做一件事：存量用户首次
 * 解锁时，用旧主密码（Argon2id 派生 KEK，AES-256-GCM）解封 vault_meta 中
 * 旧包裹的 DEK，随即改由 v2 设备密钥（指纹/锁屏密码）包裹并清除旧包裹字段。
 * 不提供包裹/强度评估等任何新主密码能力。全部存量用户完成过渡后可整文件删除
 * （Argon2id 本体因备份加密仍在使用，保留不动）。
 */
@OptIn(ExperimentalEncodingApi::class)
object LegacyMasterPasswordEngine {

    private const val KEK_BYTES = 32

    /** 旧 KDF 参数解析（验证时按 vault_meta 存储参数派生，与旧格式完全一致） */
    data class KdfParams(
        val memoryKiB: Int = 47_104,
        val iterations: Int = 1,
        val parallelism: Int = 1
    ) {
        companion object {
            fun fromJson(json: String?): KdfParams {
                if (json.isNullOrBlank()) return KdfParams()
                fun pick(key: String, fallback: Int): Int =
                    Regex(""""$key"\s*:\s*(\d+)""").find(json)?.groupValues?.get(1)?.toIntOrNull()
                        ?: fallback
                return KdfParams(
                    memoryKiB = pick("memoryKiB", 47_104),
                    iterations = pick("iterations", 1),
                    parallelism = pick("parallelism", 1)
                )
            }
        }
    }

    /** vault_meta 是否仍有旧主密码包裹（待过渡） */
    fun hasLegacyMasterWrap(meta: VaultMetaEntity?): Boolean =
        meta?.wrappedDekByMaster != null && meta.masterSalt != null

    private fun wrapAad(dekVersion: Int): ByteArray =
        "vault_meta|master|dekVersion=$dekVersion".toByteArray(Charsets.UTF_8)

    /**
     * 一次性验证旧主密码并解封 DEK。成功返回 DEK（调用方用后清零）；
     * 失败统一返回 null，不区分原因（无论成败都完整执行一次 Argon2id 派生）。
     */
    fun unwrapDekWithLegacyMasterPassword(
        password: CharArray,
        meta: VaultMetaEntity
    ): ByteArray? {
        val saltB64 = meta.masterSalt ?: return null
        val wrapped = meta.wrappedDekByMaster ?: return null
        val iv = meta.wrappedDekByMasterIv ?: return null
        val params = KdfParams.fromJson(meta.kdfParamsJson)
        val salt = runCatching { Base64.decode(saltB64) }.getOrNull() ?: return null
        val pwdBytes = AesGcmCipher.charsToUtf8Bytes(password)
        val kek = try {
            Argon2id.hash(
                pwdBytes, salt,
                params.memoryKiB, params.iterations, params.parallelism, KEK_BYTES
            )
        } finally {
            AesGcmCipher.wipe(pwdBytes)
        }
        return try {
            AesGcmCipher.decryptBytes(kek, wrapped, iv, wrapAad(meta.dekVersion))
        } catch (_: AEADBadTagException) {
            null
        } catch (_: Exception) {
            null
        } finally {
            AesGcmCipher.wipe(kek)
        }
    }
}
