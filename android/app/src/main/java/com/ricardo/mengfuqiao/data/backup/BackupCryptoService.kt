package com.ricardo.mengfuqiao.data.backup

import com.ricardo.mengfuqiao.core.crypto.AesGcmCipher
import com.ricardo.mengfuqiao.core.crypto.Argon2id
import com.ricardo.mengfuqiao.core.crypto.BackupCryptoDto
import com.ricardo.mengfuqiao.core.crypto.BackupImportResult
import com.ricardo.mengfuqiao.core.crypto.BackupKdfDto
import com.ricardo.mengfuqiao.core.crypto.BackupV2PackageDto
import com.ricardo.mengfuqiao.core.crypto.CryptoJson
import com.ricardo.mengfuqiao.core.crypto.LegacyOpenSslDecryptor
import com.ricardo.mengfuqiao.core.crypto.PassNoteDto
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/** 阶段8 恢复预检拒绝原因（预检在输入备份密码前完成，不触碰现有保险库） */
enum class BackupPrecheckError {
    EMPTY, TOO_LARGE, UNENCRYPTED, MALFORMED, UNSUPPORTED_FORMAT,
    UNSUPPORTED_VERSION, UNSUPPORTED_KDF, KDF_PARAMS_OUT_OF_RANGE,
    CHECKSUM_MISMATCH, INVALID_ENCODING
}

/**
 * 备份包头预览信息（解密前可见）：版本/KDF/创建时间/条目数/校验和状态。
 * v3 条目数以 AAD 绑定包头，解密成功即证明未被篡改；解密前仅作预览。
 * v2/v1 旧备份无条目数字段，为 null（解密后确认）。
 */
data class BackupHeaderInfo(
    val version: Int,
    val kdfAlgorithm: String,
    val kdfSummary: String,
    val createdAt: Long?,
    val itemCount: Int?,
    val loginCount: Int?,
    val assetCount: Int?,
    val totpCount: Int?,
    /** SHA-256 校验和是否匹配；旧 v1 格式无校验和为 null */
    val checksumValid: Boolean?
)

sealed interface BackupPrecheckResult {
    data class Valid(val info: BackupHeaderInfo) : BackupPrecheckResult
    data class Invalid(val error: BackupPrecheckError, val message: String) :
        BackupPrecheckResult
}

/**
 * 手动加密备份服务（阶段8）：与单机硬件芯片解耦，跨设备可恢复；无自动云备份。
 * - v3（新导出）：独立备份密码 + Argon2id（46 MiB / t=2 / p=1，随机 Salt），
 *   AES-256-GCM，包头（版本/KDF 参数/创建时间/条目数）以 AAD 绑定。
 *   Argon2id 为内存硬 KDF，离线爆破成本显著高于 PBKDF2；备份为低频操作，
 *   t=2 的秒级耗时可接受。
 * - v2（旧导出，只读兼容）：PBKDF2-HMAC-SHA256 60 万次 + AES-256-GCM。
 * - v1（历史，只读兼容）：CryptoJS OpenSSL Salted__ 格式。
 * 恢复先预检再解密，解密后结构校验；写入由 VaultRepository 单一 Room
 * 事务完成，失败不覆盖现有库。遗失备份密码无法解密，无找回方式。
 */
@OptIn(ExperimentalEncodingApi::class)
object BackupCryptoService {

    const val BACKUP_FORMAT = "laclave_vault_backup"
    const val CURRENT_BACKUP_VERSION = 3
    const val BACKUP_PBKDF2_ITERATIONS = 600_000
    const val BACKUP_ARGON2_MEMORY_KIB = 47_104
    const val BACKUP_ARGON2_ITERATIONS = 2
    const val BACKUP_ARGON2_PARALLELISM = 1
    const val MAX_BACKUP_CHARS = 64 * 1024 * 1024
    const val LOST_PASSWORD_HINT =
        "请妥善保管备份密码：遗失备份密码将无法解密此备份，没有任何找回方式。"

    private const val SALT_BYTES = 16
    private const val KEY_BYTES = 32
    private const val PBKDF2_MIN_ITERATIONS = 100_000
    private const val PBKDF2_MAX_ITERATIONS = 5_000_000
    private const val ARGON2_MIN_MEMORY_KIB = 8_192
    private const val ARGON2_MAX_MEMORY_KIB = 262_144
    private const val ARGON2_MAX_ITERATIONS = 10
    private const val ARGON2_MAX_PARALLELISM = 4

    private val secureRandom = SecureRandom()
    private val KNOWN_ITEM_TYPES = setOf(
        "login", "bank_card", "identity", "secure_note", "wifi", "license",
        "custom", "totp"
    )

    fun deriveBackupKey(
        password: CharArray,
        salt: ByteArray,
        iterations: Int = BACKUP_PBKDF2_ITERATIONS
    ): ByteArray {
        val spec = PBEKeySpec(password, salt, iterations, 256)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                .generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    private fun deriveArgon2Key(
        password: CharArray, salt: ByteArray,
        memoryKiB: Int, iterations: Int, parallelism: Int
    ): ByteArray {
        val pwdBytes = AesGcmCipher.charsToUtf8Bytes(password)
        return try {
            Argon2id.hash(pwdBytes, salt, memoryKiB, iterations, parallelism, KEY_BYTES)
        } finally {
            AesGcmCipher.wipe(pwdBytes)
        }
    }

    /** v3 包头 AAD：绑定版本/KDF 参数/创建时间/条目数，篡改任一字段解密即失败 */
    private fun headerAad(pkg: BackupV2PackageDto): ByteArray =
        listOf(
            pkg.format, "v${pkg.version}", pkg.createdAt.toString(),
            pkg.kdf.algorithm, pkg.kdf.hash, pkg.kdf.iterations.toString(),
            pkg.kdf.memoryKiB.toString(), pkg.kdf.parallelism.toString(),
            pkg.kdf.salt,
            pkg.itemCount?.toString() ?: "-", pkg.loginCount?.toString() ?: "-",
            pkg.assetCount?.toString() ?: "-", pkg.totpCount?.toString() ?: "-"
        ).joinToString("|").toByteArray(Charsets.UTF_8)

    private fun requireBackupPassword(password: CharArray) {
        require(password.isNotEmpty() && password.any { !it.isWhitespace() }) {
            "备份密码不能为空"
        }
    }

    private fun countsOf(notes: List<PassNoteDto>): IntArray {
        val login = notes.count { it.itemType == "login" }
        val totp = notes.count { it.itemType == "totp" }
        return intArrayOf(notes.size, login, notes.size - login - totp, totp)
    }

    /** 导出 v3 加密备份（Argon2id）；写出前内存自解密闭环校验，杜绝死档 */
    fun exportModernBackup(notes: List<PassNoteDto>, password: CharArray): String {
        requireBackupPassword(password)
        val salt = ByteArray(SALT_BYTES).also { secureRandom.nextBytes(it) }
        val key = deriveArgon2Key(
            password, salt, BACKUP_ARGON2_MEMORY_KIB,
            BACKUP_ARGON2_ITERATIONS, BACKUP_ARGON2_PARALLELISM
        )
        return try {
            val counts = countsOf(notes)
            val header = BackupV2PackageDto(
                format = BACKUP_FORMAT,
                version = CURRENT_BACKUP_VERSION,
                createdAt = System.currentTimeMillis(),
                kdf = BackupKdfDto(
                    algorithm = "Argon2id", hash = "v19",
                    iterations = BACKUP_ARGON2_ITERATIONS,
                    salt = Base64.encode(salt),
                    memoryKiB = BACKUP_ARGON2_MEMORY_KIB,
                    parallelism = BACKUP_ARGON2_PARALLELISM
                ),
                crypto = BackupCryptoDto(algorithm = "AES-256-GCM", iv = "", tagLength = 128),
                ciphertext = "", checksum = "",
                itemCount = counts[0], loginCount = counts[1],
                assetCount = counts[2], totpCount = counts[3]
            )
            val plaintext = CryptoJson.compact.encodeToString(notes)
            val encrypted = AesGcmCipher.encrypt(key, plaintext, headerAad(header))
            val verified = AesGcmCipher.decrypt(
                key, encrypted.ciphertext, encrypted.iv, headerAad(header)
            )
            if (AesGcmCipher.computeSha256Hex(plaintext) !=
                AesGcmCipher.computeSha256Hex(verified)
            ) {
                throw IllegalStateException("导出前完整性自检失败：数据一致性校验不匹配")
            }
            val pkg = header.copy(
                crypto = BackupCryptoDto(
                    algorithm = "AES-256-GCM", iv = encrypted.iv,
                    tagLength = encrypted.tagLength
                ),
                ciphertext = encrypted.ciphertext,
                checksum = AesGcmCipher.computeSha256Hex(encrypted.ciphertext)
            )
            CryptoJson.pretty.encodeToString(pkg)
        } finally {
            AesGcmCipher.wipe(key)
        }
    }

    /** 构造旧 v2 格式（PBKDF2 60 万次）：仅兼容读取测试用，正式导出用 v3 */
    fun exportLegacyPbkdf2BackupV2(notes: List<PassNoteDto>, password: CharArray): String {
        requireBackupPassword(password)
        val salt = ByteArray(SALT_BYTES).also { secureRandom.nextBytes(it) }
        val key = deriveBackupKey(password, salt, BACKUP_PBKDF2_ITERATIONS)
        return try {
            val plaintext = CryptoJson.compact.encodeToString(notes)
            val encrypted = AesGcmCipher.encrypt(key, plaintext)
            val pkg = BackupV2PackageDto(
                format = BACKUP_FORMAT, version = 2,
                createdAt = System.currentTimeMillis(),
                kdf = BackupKdfDto(
                    algorithm = "PBKDF2", hash = "SHA-256",
                    iterations = BACKUP_PBKDF2_ITERATIONS, salt = Base64.encode(salt)
                ),
                crypto = BackupCryptoDto(
                    algorithm = "AES-256-GCM", iv = encrypted.iv,
                    tagLength = encrypted.tagLength
                ),
                ciphertext = encrypted.ciphertext,
                checksum = AesGcmCipher.computeSha256Hex(encrypted.ciphertext)
            )
            CryptoJson.pretty.encodeToString(pkg)
        } finally {
            AesGcmCipher.wipe(key)
        }
    }

    /**
     * 恢复预检：不解密、不需要密码。检查大小/明文拦截/格式/版本/KDF 与
     * 参数范围/Salt 与 IV 编码/密文编码/校验和，返回包头预览或拒绝原因。
     */
    fun precheck(rawContent: String): BackupPrecheckResult {
        val trimmed = rawContent.trim()
        if (trimmed.isEmpty()) {
            return invalid(BackupPrecheckError.EMPTY, "备份文件内容为空")
        }
        if (trimmed.length > MAX_BACKUP_CHARS) {
            return invalid(BackupPrecheckError.TOO_LARGE, "备份文件过大，拒绝导入")
        }
        if (trimmed.startsWith("[")) {
            val parsed = runCatching {
                CryptoJson.compact.decodeFromString<JsonElement>(trimmed)
            }.getOrNull()
            return if (parsed is JsonArray) {
                invalid(
                    BackupPrecheckError.UNENCRYPTED,
                    "UNENCRYPTED_BACKUP: 拒绝导入：该文件未加密！"
                )
            } else {
                invalid(BackupPrecheckError.MALFORMED, "备份文件格式无法识别")
            }
        }
        if (!trimmed.startsWith("{")) {
            return if (LegacyOpenSslDecryptor.isLegacyBackupFormat(trimmed)) {
                BackupPrecheckResult.Valid(
                    BackupHeaderInfo(
                        version = 1,
                        kdfAlgorithm = "OpenSSL EVP_BytesToKey (MD5)",
                        kdfSummary = "旧版 v1 格式 · 条目数解密后确认",
                        createdAt = null, itemCount = null, loginCount = null,
                        assetCount = null, totpCount = null, checksumValid = null
                    )
                )
            } else {
                invalid(BackupPrecheckError.MALFORMED, "备份文件格式无法识别")
            }
        }

        val pkg = runCatching {
            CryptoJson.compact.decodeFromString<BackupV2PackageDto>(trimmed)
        }.getOrNull() ?: return invalid(
            BackupPrecheckError.MALFORMED, "备份文件已损坏：包头无法解析"
        )
        if (pkg.format != BACKUP_FORMAT) {
            val parsed = runCatching {
                CryptoJson.compact.decodeFromString<JsonElement>(trimmed)
            }.getOrNull()
            return if (parsed is JsonObject) {
                invalid(
                    BackupPrecheckError.UNSUPPORTED_FORMAT,
                    "这不是梦浮桥加密备份文件，拒绝导入"
                )
            } else {
                invalid(BackupPrecheckError.UNSUPPORTED_FORMAT, "备份格式标识不匹配")
            }
        }
        if (pkg.version > CURRENT_BACKUP_VERSION) {
            return invalid(
                BackupPrecheckError.UNSUPPORTED_VERSION,
                "备份版本 v${pkg.version} 高于当前应用支持的 " +
                    "v$CURRENT_BACKUP_VERSION，请升级应用后再恢复"
            )
        }
        if (pkg.version < 2) {
            return invalid(
                BackupPrecheckError.UNSUPPORTED_VERSION,
                "备份版本 v${pkg.version} 不受支持"
            )
        }
        if (pkg.crypto.algorithm != "AES-256-GCM" || pkg.crypto.tagLength != 128) {
            return invalid(
                BackupPrecheckError.UNSUPPORTED_FORMAT,
                "备份加密算法不受支持：${pkg.crypto.algorithm}"
            )
        }

        val kdfSummary: String = when (pkg.version) {
            3 -> {
                if (!pkg.kdf.algorithm.equals("Argon2id", ignoreCase = true)) {
                    return invalid(
                        BackupPrecheckError.UNSUPPORTED_KDF,
                        "v3 备份 KDF 应为 Argon2id，实际为 ${pkg.kdf.algorithm}"
                    )
                }
                if (pkg.kdf.memoryKiB !in ARGON2_MIN_MEMORY_KIB..ARGON2_MAX_MEMORY_KIB ||
                    pkg.kdf.iterations !in 1..ARGON2_MAX_ITERATIONS ||
                    pkg.kdf.parallelism !in 1..ARGON2_MAX_PARALLELISM
                ) {
                    return invalid(
                        BackupPrecheckError.KDF_PARAMS_OUT_OF_RANGE,
                        "备份 KDF 参数超出安全范围，拒绝导入"
                    )
                }
                "Argon2id · ${pkg.kdf.memoryKiB / 1024} MiB · " +
                    "t=${pkg.kdf.iterations} · p=${pkg.kdf.parallelism}"
            }
            else -> {
                if (!pkg.kdf.algorithm.equals("PBKDF2", ignoreCase = true) ||
                    !pkg.kdf.hash.equals("SHA-256", ignoreCase = true)
                ) {
                    return invalid(
                        BackupPrecheckError.UNSUPPORTED_KDF,
                        "v2 备份 KDF 不受支持：${pkg.kdf.algorithm}/${pkg.kdf.hash}"
                    )
                }
                if (pkg.kdf.iterations !in PBKDF2_MIN_ITERATIONS..PBKDF2_MAX_ITERATIONS) {
                    return invalid(
                        BackupPrecheckError.KDF_PARAMS_OUT_OF_RANGE,
                        "备份 KDF 迭代次数超出安全范围，拒绝导入"
                    )
                }
                "PBKDF2-HMAC-SHA256 · ${pkg.kdf.iterations} 次迭代（旧格式）"
            }
        }

        val saltBytes = runCatching { Base64.decode(pkg.kdf.salt) }.getOrNull()
            ?: return invalid(BackupPrecheckError.INVALID_ENCODING, "备份 Salt 编码损坏")
        if (saltBytes.size !in 16..64) {
            return invalid(BackupPrecheckError.INVALID_ENCODING, "备份 Salt 长度异常")
        }
        val ivBytes = runCatching { Base64.decode(pkg.crypto.iv) }.getOrNull()
            ?: return invalid(BackupPrecheckError.INVALID_ENCODING, "备份 IV 编码损坏")
        if (ivBytes.size != AesGcmCipher.GCM_IV_LENGTH_BYTES) {
            return invalid(BackupPrecheckError.INVALID_ENCODING, "备份 IV 长度异常")
        }
        val cipherBytes = runCatching { Base64.decode(pkg.ciphertext) }.getOrNull()
            ?: return invalid(BackupPrecheckError.INVALID_ENCODING, "备份密文编码损坏")
        if (cipherBytes.size < 16) {
            return invalid(BackupPrecheckError.MALFORMED, "备份密文过短，文件已损坏")
        }

        val counts = listOf(pkg.itemCount, pkg.loginCount, pkg.assetCount, pkg.totpCount)
        if (counts.any { it != null && it < 0 }) {
            return invalid(BackupPrecheckError.MALFORMED, "备份条目数预览异常")
        }
        if (pkg.itemCount != null && pkg.loginCount != null &&
            pkg.assetCount != null && pkg.totpCount != null &&
            pkg.loginCount + pkg.assetCount + pkg.totpCount != pkg.itemCount
        ) {
            return invalid(BackupPrecheckError.MALFORMED, "备份条目数预览不自洽")
        }

        val checksumValid = pkg.checksum.length == 64 &&
            AesGcmCipher.computeSha256Hex(pkg.ciphertext)
                .equals(pkg.checksum, ignoreCase = true)
        if (!checksumValid) {
            return invalid(
                BackupPrecheckError.CHECKSUM_MISMATCH,
                "备份文件已被损坏或篡改：校验和不匹配，拒绝恢复"
            )
        }

        return BackupPrecheckResult.Valid(
            BackupHeaderInfo(
                version = pkg.version,
                kdfAlgorithm = pkg.kdf.algorithm,
                kdfSummary = kdfSummary,
                createdAt = pkg.createdAt.takeIf { it > 0L },
                itemCount = pkg.itemCount,
                loginCount = pkg.loginCount,
                assetCount = pkg.assetCount,
                totpCount = pkg.totpCount,
                checksumValid = true
            )
        )
    }

    private fun invalid(error: BackupPrecheckError, message: String) =
        BackupPrecheckResult.Invalid(error, message)

    /**
     * 解密后结构校验：id 唯一且为正、类型已知、非 login 资产 payload 为
     * 合法 JSON、schemaVersion 合理。返回问题列表（空 = 通过）。
     */
    fun validateImportedNotes(notes: List<PassNoteDto>): List<String> {
        val problems = mutableListOf<String>()
        val seenIds = mutableSetOf<Long>()
        for (note in notes) {
            if (note.id <= 0L) problems += "条目 id 异常（${note.id}）"
            if (!seenIds.add(note.id)) problems += "条目 id 重复（${note.id}）"
            if (note.itemType !in KNOWN_ITEM_TYPES) {
                problems += "未知条目类型：${note.itemType}"
            }
            if (note.schemaVersion !in 1..100) {
                problems += "条目结构版本异常（${note.schemaVersion}）"
            }
            if (note.itemType != "login") {
                val payload = note.payloadJson
                if (payload.isNullOrBlank()) {
                    problems += "资产条目缺少负载内容（id=${note.id}）"
                } else if (runCatching {
                        CryptoJson.compact.decodeFromString<JsonElement>(payload)
                    }.getOrNull() !is JsonObject
                ) {
                    problems += "资产条目负载不是合法 JSON（id=${note.id}）"
                }
            }
            if (problems.size >= 10) break
        }
        return problems
    }

    /**
     * 解密备份（预检 → 按版本派生密钥解密 → 结构校验 → 条目数核对）。
     * 任一步失败抛 IllegalArgumentException，现有保险库不受影响。
     */
    fun importBackupSmart(rawContent: String, password: CharArray): BackupImportResult {
        requireBackupPassword(password)
        val trimmed = rawContent.trim()
        when (val pre = precheck(trimmed)) {
            is BackupPrecheckResult.Invalid -> throw IllegalArgumentException(pre.message)
            is BackupPrecheckResult.Valid -> Unit
        }
        if (!trimmed.startsWith("{")) {
            val legacyNotes = try {
                LegacyOpenSslDecryptor.decryptLegacyBackup(trimmed, password)
            } catch (e: IllegalArgumentException) {
                throw IllegalArgumentException("${e.message}。$LOST_PASSWORD_HINT")
            }
            validateOrThrow(legacyNotes)
            return BackupImportResult(notes = legacyNotes, version = 1)
        }

        val pkg = CryptoJson.compact.decodeFromString<BackupV2PackageDto>(trimmed)
        val salt = Base64.decode(pkg.kdf.salt)
        val key = when (pkg.version) {
            3 -> deriveArgon2Key(
                password, salt, pkg.kdf.memoryKiB, pkg.kdf.iterations, pkg.kdf.parallelism
            )
            else -> deriveBackupKey(password, salt, pkg.kdf.iterations)
        }
        val notes = try {
            val decrypted = AesGcmCipher.decrypt(
                key, pkg.ciphertext, pkg.crypto.iv,
                if (pkg.version == 3) headerAad(pkg) else null
            )
            CryptoJson.compact.decodeFromString<List<PassNoteDto>>(decrypted)
        } catch (_: Exception) {
            throw IllegalArgumentException(
                "解密失败：备份密码错误或备份文件已损坏。$LOST_PASSWORD_HINT"
            )
        } finally {
            AesGcmCipher.wipe(key)
        }
        validateOrThrow(notes)
        if (pkg.itemCount != null && pkg.itemCount != notes.size) {
            throw IllegalArgumentException(
                "备份条目数与包头预览不一致（预览 ${pkg.itemCount}，" +
                    "实际 ${notes.size}），拒绝恢复"
            )
        }
        return BackupImportResult(notes = notes, version = pkg.version)
    }

    private fun validateOrThrow(notes: List<PassNoteDto>) {
        val problems = validateImportedNotes(notes)
        if (problems.isNotEmpty()) {
            throw IllegalArgumentException(
                "备份数据结构校验失败，拒绝恢复：${problems.first()}"
            )
        }
    }
}
