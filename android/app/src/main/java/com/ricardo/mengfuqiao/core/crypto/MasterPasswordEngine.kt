package com.ricardo.mengfuqiao.core.crypto

import com.ricardo.mengfuqiao.data.db.entities.VaultMetaEntity
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * 主密码引擎（阶段2）：主密码为保险库根验证。
 * 主密码经 Argon2id（独立随机 Salt）派生 KEK，AES-256-GCM 包裹 DEK 存 vault_meta；
 * 存量字段密文不动。验证失败统一返回 null，不区分原因、不泄露时序细节
 * （无论成败都完整执行一次 Argon2id 派生）。
 */
@OptIn(ExperimentalEncodingApi::class)
object MasterPasswordEngine {

    const val KDF_ALGORITHM = "argon2id"

    // OWASP 推荐档位附近，兼顾纯 Java 实现在中端机的解锁耗时（目标约 0.5–1.5 秒）；
    // 参数随 vault_meta 存储，后续可升级（验证时按存储参数派生）。
    const val DEFAULT_MEMORY_KIB = 47_104 // 46 MiB
    const val DEFAULT_ITERATIONS = 1
    const val DEFAULT_PARALLELISM = 1
    const val SALT_BYTES = 16
    const val KEK_BYTES = 32

    data class KdfParams(
        val memoryKiB: Int = DEFAULT_MEMORY_KIB,
        val iterations: Int = DEFAULT_ITERATIONS,
        val parallelism: Int = DEFAULT_PARALLELISM
    ) {
        fun toJson(): String =
            """{"memoryKiB":$memoryKiB,"iterations":$iterations,"parallelism":$parallelism,"version":19}"""

        companion object {
            fun fromJson(json: String?): KdfParams {
                if (json.isNullOrBlank()) return KdfParams()
                fun pick(key: String, fallback: Int): Int =
                    Regex(""""$key"\s*:\s*(\d+)""").find(json)?.groupValues?.get(1)?.toIntOrNull()
                        ?: fallback
                return KdfParams(
                    memoryKiB = pick("memoryKiB", DEFAULT_MEMORY_KIB),
                    iterations = pick("iterations", DEFAULT_ITERATIONS),
                    parallelism = pick("parallelism", DEFAULT_PARALLELISM)
                )
            }
        }
    }

    enum class Strength { WEAK, FAIR, GOOD, STRONG }

    /** 强度评估：长度优先，其次字符类别；仅提示，不拦截（最短 8 位由调用方校验） */
    fun evaluateStrength(password: CharArray): Strength {
        val len = password.size
        var classes = 0
        if (password.any { it.isLowerCase() }) classes++
        if (password.any { it.isUpperCase() }) classes++
        if (password.any { it.isDigit() }) classes++
        if (password.any { !it.isLetterOrDigit() }) classes++
        val score = when {
            len >= 16 -> 3
            len >= 12 -> 2
            len >= 10 -> 1
            else -> 0
        } + when {
            classes >= 4 -> 2
            classes == 3 -> 1
            else -> 0
        }
        return when {
            score >= 5 -> Strength.STRONG
            score >= 4 -> Strength.GOOD
            score >= 2 -> Strength.FAIR
            else -> Strength.WEAK
        }
    }

    fun isMasterSet(meta: VaultMetaEntity?): Boolean =
        meta?.wrappedDekByMaster != null && meta.masterSalt != null

    private fun wrapAad(dekVersion: Int): ByteArray =
        "vault_meta|master|dekVersion=$dekVersion".toByteArray(Charsets.UTF_8)

    private fun deriveKek(password: CharArray, salt: ByteArray, params: KdfParams): ByteArray {
        val pwdBytes = AesGcmCipher.charsToUtf8Bytes(password)
        return try {
            Argon2id.hash(
                pwdBytes, salt,
                params.memoryKiB, params.iterations, params.parallelism, KEK_BYTES
            )
        } finally {
            AesGcmCipher.wipe(pwdBytes)
        }
    }

    /**
     * 首次设置 / 修改主密码：生成新 Salt 派生 KEK 包裹现有 DEK，返回更新后的 meta。
     * 调用方负责持久化；本函数不保存密码、不写日志。
     */
    fun wrapDekWithMasterPassword(
        password: CharArray,
        dekBytes: ByteArray,
        base: VaultMetaEntity,
        params: KdfParams = KdfParams()
    ): VaultMetaEntity {
        val salt = ByteArray(SALT_BYTES).also { SecureRandom().nextBytes(it) }
        val kek = deriveKek(password, salt, params)
        return try {
            val wrapped = AesGcmCipher.encryptBytes(kek, dekBytes, wrapAad(base.dekVersion))
            base.copy(
                kdfAlgorithm = KDF_ALGORITHM,
                kdfParamsJson = params.toJson(),
                masterSalt = Base64.encode(salt),
                wrappedDekByMaster = wrapped.ciphertext,
                wrappedDekByMasterIv = wrapped.iv,
                updatedAt = System.currentTimeMillis()
            )
        } finally {
            AesGcmCipher.wipe(kek)
        }
    }

    /**
     * 验证主密码并解封 DEK。成功返回 DEK（调用方用后清零）；失败统一返回 null。
     */
    fun unwrapDekWithMasterPassword(password: CharArray, meta: VaultMetaEntity): ByteArray? {
        val saltB64 = meta.masterSalt ?: return null
        val wrapped = meta.wrappedDekByMaster ?: return null
        val iv = meta.wrappedDekByMasterIv ?: return null
        val params = KdfParams.fromJson(meta.kdfParamsJson)
        val salt = runCatching { Base64.decode(saltB64) }.getOrNull() ?: return null
        val kek = deriveKek(password, salt, params)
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
