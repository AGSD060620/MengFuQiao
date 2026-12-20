package com.ricardo.mengfuqiao.data.backup

import com.ricardo.mengfuqiao.core.crypto.AesGcmCipher
import com.ricardo.mengfuqiao.core.crypto.Argon2id
import com.ricardo.mengfuqiao.core.crypto.CryptoJson
import com.ricardo.mengfuqiao.core.crypto.PassNoteDto
import com.ricardo.mengfuqiao.data.vault.TotpItem
import com.ricardo.mengfuqiao.data.vault.TotpLogic
import com.ricardo.mengfuqiao.data.vault.TotpPayload
import com.ricardo.mengfuqiao.ui.passwords.BrandIcons
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import javax.crypto.AEADBadTagException
import javax.crypto.BadPaddingException
import javax.crypto.Cipher
import javax.crypto.IllegalBlockSizeException
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Stratum（原 Authenticator Pro）备份导入解析器。
 *
 * 按其公开备份格式自研实现（未使用 Stratum 的任何代码），支持三种形态：
 * - Strong 加密：文件头 "AUTHENTICATORPRO"(16B) + salt(16B) + iv(12B) +
 *   AES-256-GCM 密文（AuthTag 附在密文尾部）；密钥由 Argon2id 派生
 *   （p=4、m=64MiB、t=3、输出 32B），密码按 UTF-8 编码。
 * - Legacy 加密：文件头 "AuthenticatorPro"(16B) + salt(20B) + iv(16B) +
 *   AES-CBC/PKCS7 密文；密钥由 PBKDF2-HmacSHA1 派生（64000 次、32B），
 *   密码按 UTF-8 编码（手工实现 PBKDF2，避免 PBEKeySpec 的平台差异）。
 * - 明文 JSON：顶层对象含 Authenticators / Categories /
 *   AuthenticatorCategories / CustomIcons 数组。
 *
 * 支持 TOTP / HOTP / Steam；mOTP / Yandex 条目跳过计数；位数
 * 仅支持 6/8（TotpLogic.SUPPORTED_DIGITS），7/9/10 等跳过计数；算法
 * 0=SHA1、1=SHA256、2=SHA512。分类名转为 tags；Icon 非自定义时用
 * BrandIcons.matchIconName(Icon) ?: BrandIcons.match(Issuer) 映射稳定
 * 编号；Icon 以 "@" 开头为自定义图标 id，其 base64 数据进
 * payload.customIconBase64（编号图标仍按 Issuer 匹配作回退）。
 *
 * 注意：返回条目的 id 为文件内顺序的临时编号（1 起），调用方合并进
 * 现有保险库前必须重新分配 id，避免与本地条目同 id 互相覆盖。
 * 跳过原因只含发行方/账号与原因，绝不含密钥。
 */
data class StratumImportResult(
    val notes: List<PassNoteDto>,
    val skippedCount: Int,
    val skippedReasons: List<String>
)

/** Stratum 备份解析失败（密码错误 / 文件损坏 / 格式不支持），文案可直接展示 */
class StratumImportException(message: String, cause: Throwable? = null) :
    IllegalArgumentException(message, cause)

object StratumBackupImporter {

    /**
     * 合并导入前重新分配 id：导入条目 id 是文件内临时编号（1 起），
     * 与本地条目同 id 时合并逻辑会按同类型覆盖/异类型跳过，导致
     * 密钥静默丢失。统一分配到现有最大 id 之后（至少从当前时间戳
     * 量级起，避免与后续新建条目撞号）。
     */
    fun reassignIdsForMerge(
        notes: List<PassNoteDto>,
        existingIds: Set<Long>,
        nowMs: Long = System.currentTimeMillis()
    ): List<PassNoteDto> {
        var next = maxOf(existingIds.maxOrNull() ?: 0L, nowMs)
        return notes.map { it.copy(id = ++next) }
    }

    private const val STRONG_HEADER = "AUTHENTICATORPRO"
    private const val LEGACY_HEADER = "AuthenticatorPro"
    private const val HEADER_BYTES = 16

    private const val STRONG_SALT_BYTES = 16
    private const val STRONG_IV_BYTES = 12
    private const val STRONG_ARGON2_MEMORY_KIB = 64 * 1024
    private const val STRONG_ARGON2_ITERATIONS = 3
    private const val STRONG_ARGON2_PARALLELISM = 4

    private const val LEGACY_SALT_BYTES = 20
    private const val LEGACY_IV_BYTES = 16
    private const val LEGACY_PBKDF2_ITERATIONS = 64_000

    private const val KEY_BYTES = 32
    private const val GCM_TAG_BYTES = 16
    private const val MAX_BACKUP_BYTES = 64 * 1024 * 1024
    private const val MAX_AUTHENTICATORS = 10_000
    private const val MAX_CUSTOM_ICON_BASE64_CHARS = 4 * 1024 * 1024

    private const val TYPE_HOTP = 1
    private const val TYPE_TOTP = 2
    private const val TYPE_MOTP = 3
    private const val TYPE_STEAM = 4
    private const val TYPE_YANDEX = 5

    /**
     * 是否为加密形态（Strong/Legacy 头）：v2.1.4 待导入暂存只允许密文落盘，
     * 明文 JSON（含明文密钥）仅内存暂存，进程被杀需重新选文件。
     */
    fun isEncryptedBackup(bytes: ByteArray): Boolean =
        hasHeader(bytes, STRONG_HEADER) || hasHeader(bytes, LEGACY_HEADER)

    /** 是否为 Stratum 备份（Strong / Legacy 加密头，或含 Authenticators 的明文 JSON） */
    fun isStratumBackup(bytes: ByteArray): Boolean {
        if (bytes.isEmpty() || bytes.size > MAX_BACKUP_BYTES) return false
        if (hasHeader(bytes, STRONG_HEADER)) {
            return bytes.size >= HEADER_BYTES + STRONG_SALT_BYTES +
                STRONG_IV_BYTES + GCM_TAG_BYTES
        }
        if (hasHeader(bytes, LEGACY_HEADER)) {
            val cipherBytes = bytes.size - HEADER_BYTES -
                LEGACY_SALT_BYTES - LEGACY_IV_BYTES
            return cipherBytes > 0 && cipherBytes % 16 == 0
        }
        val root = parseJsonObjectOrNull(bytes) ?: return false
        return root.field("authenticators") is JsonArray
    }

    /**
     * 解析 Stratum 备份。明文 JSON 忽略 [password]（可为空）；
     * 加密备份密码错误/文件损坏抛 [StratumImportException]。
     * 调用方保留 [password] 所有权，本函数不擦除它。
     */
    fun importStratumBackup(
        bytes: ByteArray,
        password: CharArray
    ): StratumImportResult {
        if (bytes.isEmpty()) {
            throw StratumImportException("Stratum 备份文件为空")
        }
        if (bytes.size > MAX_BACKUP_BYTES) {
            throw StratumImportException("Stratum 备份文件过大，拒绝导入")
        }
        val jsonBytes = when {
            hasHeader(bytes, STRONG_HEADER) -> decryptStrong(bytes, password)
            hasHeader(bytes, LEGACY_HEADER) -> decryptLegacy(bytes, password)
            else -> bytes
        }
        return try {
            parseJson(jsonBytes)
        } finally {
            if (jsonBytes !== bytes) AesGcmCipher.wipe(jsonBytes)
        }
    }

    // ---- 解密 ----

    private fun hasHeader(bytes: ByteArray, header: String): Boolean {
        if (bytes.size < HEADER_BYTES) return false
        for (i in 0 until HEADER_BYTES) {
            if (bytes[i] != header[i].code.toByte()) return false
        }
        return true
    }

    private fun requirePassword(password: CharArray) {
        if (password.isEmpty()) {
            throw StratumImportException("该 Stratum 备份已加密，请输入备份密码")
        }
    }

    private fun decryptStrong(bytes: ByteArray, password: CharArray): ByteArray {
        val minSize = HEADER_BYTES + STRONG_SALT_BYTES + STRONG_IV_BYTES + GCM_TAG_BYTES
        if (bytes.size < minSize) {
            throw StratumImportException("Stratum 备份文件已损坏（Strong 加密数据不完整）")
        }
        requirePassword(password)
        val salt = bytes.copyOfRange(HEADER_BYTES, HEADER_BYTES + STRONG_SALT_BYTES)
        val ivStart = HEADER_BYTES + STRONG_SALT_BYTES
        val iv = bytes.copyOfRange(ivStart, ivStart + STRONG_IV_BYTES)
        val ciphertext = bytes.copyOfRange(ivStart + STRONG_IV_BYTES, bytes.size)
        val passwordBytes = AesGcmCipher.charsToUtf8Bytes(password)
        val key = try {
            Argon2id.hash(
                passwordBytes, salt,
                STRONG_ARGON2_MEMORY_KIB, STRONG_ARGON2_ITERATIONS,
                STRONG_ARGON2_PARALLELISM, KEY_BYTES
            )
        } finally {
            AesGcmCipher.wipe(passwordBytes)
        }
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                Cipher.DECRYPT_MODE,
                SecretKeySpec(key, "AES"),
                GCMParameterSpec(GCM_TAG_BYTES * 8, iv)
            )
            cipher.doFinal(ciphertext)
        } catch (e: AEADBadTagException) {
            throw StratumImportException(
                "Stratum 备份密码错误或文件已损坏，无法解密", e
            )
        } catch (e: Exception) {
            throw StratumImportException(
                "Stratum 备份解密失败，文件可能已损坏", e
            )
        } finally {
            AesGcmCipher.wipe(key)
        }
    }

    private fun decryptLegacy(bytes: ByteArray, password: CharArray): ByteArray {
        val headerSize = HEADER_BYTES + LEGACY_SALT_BYTES + LEGACY_IV_BYTES
        val cipherSize = bytes.size - headerSize
        if (cipherSize <= 0 || cipherSize % 16 != 0) {
            throw StratumImportException("Stratum 备份文件已损坏（Legacy 加密数据不完整）")
        }
        requirePassword(password)
        val salt = bytes.copyOfRange(HEADER_BYTES, HEADER_BYTES + LEGACY_SALT_BYTES)
        val ivStart = HEADER_BYTES + LEGACY_SALT_BYTES
        val iv = bytes.copyOfRange(ivStart, ivStart + LEGACY_IV_BYTES)
        val ciphertext = bytes.copyOfRange(headerSize, bytes.size)
        val passwordBytes = AesGcmCipher.charsToUtf8Bytes(password)
        val key = try {
            pbkdf2HmacSha1(
                passwordBytes, salt, LEGACY_PBKDF2_ITERATIONS, KEY_BYTES
            )
        } finally {
            AesGcmCipher.wipe(passwordBytes)
        }
        return try {
            // JCA 的 PKCS5Padding 对 AES（16B 块）即 PKCS7 填充
            val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
            cipher.init(
                Cipher.DECRYPT_MODE,
                SecretKeySpec(key, "AES"),
                IvParameterSpec(iv)
            )
            cipher.doFinal(ciphertext)
        } catch (e: BadPaddingException) {
            throw StratumImportException(
                "Stratum 备份密码错误或文件已损坏，无法解密", e
            )
        } catch (e: IllegalBlockSizeException) {
            throw StratumImportException(
                "Stratum 备份密码错误或文件已损坏，无法解密", e
            )
        } catch (e: Exception) {
            throw StratumImportException(
                "Stratum 备份解密失败，文件可能已损坏", e
            )
        } finally {
            AesGcmCipher.wipe(key)
        }
    }

    /** PBKDF2-HMAC-SHA1（RFC 2898），密码字节由调用方按 UTF-8 编码 */
    private fun pbkdf2HmacSha1(
        passwordBytes: ByteArray,
        salt: ByteArray,
        iterations: Int,
        keyBytes: Int
    ): ByteArray {
        val mac = Mac.getInstance("HmacSHA1")
        // HMAC 密钥为空时等价于全零块；SecretKeySpec 不接受空密钥
        val macKey = if (passwordBytes.isEmpty()) ByteArray(1) else passwordBytes
        mac.init(SecretKeySpec(macKey, "HmacSHA1"))
        val hashBytes = mac.macLength
        val blockCount = (keyBytes + hashBytes - 1) / hashBytes
        val derived = ByteArray(keyBytes)
        var offset = 0
        for (block in 1..blockCount) {
            mac.update(salt)
            mac.update(
                byteArrayOf(
                    (block ushr 24).toByte(), (block ushr 16).toByte(),
                    (block ushr 8).toByte(), block.toByte()
                )
            )
            var u = mac.doFinal()
            val t = u.copyOf()
            for (round in 1 until iterations) {
                u = mac.doFinal(u)
                for (i in t.indices) {
                    t[i] = (t[i].toInt() xor u[i].toInt()).toByte()
                }
            }
            val take = minOf(hashBytes, keyBytes - offset)
            t.copyInto(derived, offset, 0, take)
            offset += take
            AesGcmCipher.wipe(t)
            AesGcmCipher.wipe(u)
        }
        return derived
    }

    // ---- JSON 解析 ----

    private fun parseJsonObjectOrNull(bytes: ByteArray): JsonObject? {
        val text = decodeUtf8(bytes) ?: return null
        val element = runCatching {
            CryptoJson.compact.parseToJsonElement(text)
        }.getOrNull() ?: return null
        return element as? JsonObject
    }

    private fun decodeUtf8(bytes: ByteArray): String? {
        var start = 0
        // 容忍 UTF-8 BOM
        if (bytes.size >= 3 &&
            bytes[0] == 0xEF.toByte() &&
            bytes[1] == 0xBB.toByte() &&
            bytes[2] == 0xBF.toByte()
        ) {
            start = 3
        }
        return runCatching {
            String(bytes, start, bytes.size - start, Charsets.UTF_8)
        }.getOrNull()?.trim().takeIf { !it.isNullOrEmpty() }
    }

    private fun parseJson(bytes: ByteArray): StratumImportResult {
        val root = parseJsonObjectOrNull(bytes)
            ?: throw StratumImportException(
                "不是有效的 Stratum 备份：内容不是 JSON，或密码错误导致解密结果无效"
            )
        val authenticators = root.field("authenticators") as? JsonArray
            ?: throw StratumImportException(
                "不是有效的 Stratum 备份：缺少 Authenticators 数组"
            )
        if (authenticators.size > MAX_AUTHENTICATORS) {
            throw StratumImportException("Stratum 备份条目过多，拒绝导入")
        }

        val categoryNamesById = parseCategories(root)
        val categoryIdsByAuthenticator = parseAuthenticatorCategories(root)
        val customIconsById = parseCustomIcons(root)

        val notes = mutableListOf<PassNoteDto>()
        val skippedReasons = mutableListOf<String>()

        for (element in authenticators) {
            val entry = element as? JsonObject
            if (entry == null) {
                skippedReasons += "未知条目：结构无效，已跳过"
                continue
            }
            val issuer = entry.stringField("issuer").orEmpty().trim()
            val username = entry.stringField("username").orEmpty().trim()
            val label = listOf(issuer, username)
                .filter { it.isNotEmpty() }
                .joinToString(" · ")
                .ifEmpty { "未命名条目" }

            val entryType = entry.intField("type")
            when (entryType) {
                TYPE_TOTP, TYPE_HOTP, TYPE_STEAM -> Unit
                TYPE_MOTP -> {
                    skippedReasons += "$label：mOTP 类型不支持，已跳过"
                    continue
                }
                TYPE_YANDEX -> {
                    skippedReasons += "$label：Yandex 类型不支持，已跳过"
                    continue
                }
                else -> {
                    skippedReasons += "$label：未知类型（${entryType ?: "缺失"}）不支持，已跳过"
                    continue
                }
            }

            val digits = entry.intField("digits") ?: 6
            if (entryType != TYPE_STEAM && digits !in TotpLogic.SUPPORTED_DIGITS) {
                skippedReasons += "$label：验证码位数 $digits 不支持（仅 6/8 位），已跳过"
                continue
            }
            val algorithm = when (val rawAlgorithm = entry.intField("algorithm") ?: 0) {
                0 -> "SHA1"
                1 -> "SHA256"
                2 -> "SHA512"
                else -> {
                    skippedReasons += "$label：算法编号 $rawAlgorithm 不支持，已跳过"
                    continue
                }
            }
            val period = entry.intField("period")?.takeIf { it > 0 } ?: 30
            if (period !in TotpLogic.MIN_PERIOD_SECONDS..TotpLogic.MAX_PERIOD_SECONDS) {
                skippedReasons += "$label：周期 $period 秒不支持，已跳过"
                continue
            }
            val secret = TotpLogic.normalizeSecret(
                entry.stringField("secret").orEmpty()
            )
            if (!TotpLogic.isValidSecret(secret)) {
                skippedReasons += "$label：密钥不是有效的 Base32，已跳过"
                continue
            }

            val icon = entry.stringField("icon")?.trim().orEmpty()
            val customIconBase64 = if (icon.startsWith("@")) {
                customIconsById[icon.removePrefix("@").trim()]
            } else {
                null
            }
            val iconId = if (customIconBase64 != null) {
                BrandIcons.match(issuer)?.id
            } else {
                (BrandIcons.matchIconName(icon) ?: BrandIcons.match(issuer))?.id
            }

            val authenticatorId = entry.idField("id", "authenticatorid")
            val tags = authenticatorId
                ?.let { categoryIdsByAuthenticator[it] }
                .orEmpty()
                .mapNotNull { categoryNamesById[it] }
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .distinctBy { it.lowercase() }

            val item = TotpItem(
                // 临时编号，调用方合并前必须重新分配（见类注释）
                id = (notes.size + 1).toLong(),
                title = issuer.ifBlank { username.ifBlank { "动态密钥" } },
                payload = TotpPayload(
                    issuer = issuer,
                    account = username,
                    secret = secret,
                    algorithm = algorithm,
                    digits = digits,
                    periodSeconds = period,
                    type = when (entryType) {
                        TYPE_HOTP -> "HOTP"
                        TYPE_STEAM -> "STEAM"
                        else -> "TOTP"
                    },
                    counter = entry.longField("counter") ?: 0L,
                    iconId = iconId,
                    customIconBase64 = customIconBase64
                ),
                tags = tags
            )
            notes += TotpLogic.toDto(item)
        }

        return StratumImportResult(
            notes = notes,
            skippedCount = skippedReasons.size,
            skippedReasons = skippedReasons
        )
    }

    /** Categories: [{Id, Name}] → id(字符串化) → 名称 */
    private fun parseCategories(root: JsonObject): Map<String, String> {
        val array = root.field("categories") as? JsonArray ?: return emptyMap()
        val result = linkedMapOf<String, String>()
        for (element in array) {
            val obj = element as? JsonObject ?: continue
            val id = obj.idField("id", "categoryid") ?: continue
            val name = obj.stringField("name")?.trim().orEmpty()
            if (name.isNotEmpty()) result[id] = name
        }
        return result
    }

    /** AuthenticatorCategories: [{AuthenticatorId, CategoryId}] → 条目 id → 分类 id 列表 */
    private fun parseAuthenticatorCategories(
        root: JsonObject
    ): Map<String, List<String>> {
        val array = root.field("authenticatorcategories") as? JsonArray
            ?: return emptyMap()
        val result = linkedMapOf<String, MutableList<String>>()
        for (element in array) {
            val obj = element as? JsonObject ?: continue
            val authenticatorId = obj.idField("authenticatorid", "authenticator")
                ?: continue
            val categoryId = obj.idField("categoryid", "category") ?: continue
            result.getOrPut(authenticatorId) { mutableListOf() } += categoryId
        }
        return result
    }

    /** CustomIcons: [{Id, Data(base64)}] → id → 清洗后的 base64 */
    private fun parseCustomIcons(root: JsonObject): Map<String, String> {
        val array = root.field("customicons") as? JsonArray ?: return emptyMap()
        val result = linkedMapOf<String, String>()
        for (element in array) {
            val obj = element as? JsonObject ?: continue
            val id = obj.idField("id", "iconid") ?: continue
            val data = sanitizeBase64(obj.stringField("data")) ?: continue
            result[id] = data
        }
        return result
    }

    private fun sanitizeBase64(raw: String?): String? {
        var value = raw?.trim().orEmpty()
        if (value.isEmpty()) return null
        // 容忍 data URI 形式
        val dataUriMarker = ";base64,"
        val markerIndex = value.indexOf(dataUriMarker, ignoreCase = true)
        if (value.startsWith("data:", ignoreCase = true) && markerIndex >= 0) {
            value = value.substring(markerIndex + dataUriMarker.length)
        }
        value = value.filterNot { it.isWhitespace() }
        if (value.isEmpty() || value.length > MAX_CUSTOM_ICON_BASE64_CHARS) {
            return null
        }
        val valid = value.all {
            it.isLetterOrDigit() || it == '+' || it == '/' || it == '=' ||
                it == '-' || it == '_'
        }
        return if (valid) value else null
    }

    // ---- JsonObject 容错字段读取（键名忽略大小写） ----

    private fun JsonObject.field(lowercaseName: String): JsonElement? {
        for ((key, value) in this) {
            if (key.lowercase() == lowercaseName) return value
        }
        return null
    }

    private fun JsonObject.stringField(lowercaseName: String): String? {
        val primitive = field(lowercaseName) as? JsonPrimitive ?: return null
        if (primitive.isString) return primitive.content
        // 数字/布尔等非字符串原样转文本（如 Id 为数字时）
        return primitive.content.takeIf { it != "null" }
    }

    private fun JsonObject.longField(lowercaseName: String): Long? {
        val primitive = field(lowercaseName) as? JsonPrimitive ?: return null
        return primitive.content.trim().toLongOrNull()
            ?: primitive.content.trim().toDoubleOrNull()?.toLong()
    }

    private fun JsonObject.intField(lowercaseName: String): Int? {
        val primitive = field(lowercaseName) as? JsonPrimitive ?: return null
        return primitive.content.trim().toIntOrNull()
            ?: primitive.content.trim().toDoubleOrNull()?.toInt()
    }

    /** id 字段统一字符串化，使数字 1 与字符串 "1" 能互相匹配 */
    private fun JsonObject.idField(vararg lowercaseNames: String): String? {
        for (name in lowercaseNames) {
            val value = stringField(name)?.trim()
            if (!value.isNullOrEmpty()) {
                // 1.0 之类浮点写法归一为整数文本
                val asDouble = value.toDoubleOrNull()
                return if (asDouble != null &&
                    asDouble == asDouble.toLong().toDouble()
                ) {
                    asDouble.toLong().toString()
                } else {
                    value
                }
            }
        }
        return null
    }
}

/** 顶层入口，委托 [StratumBackupImporter.importStratumBackup] */
fun importStratumBackup(
    bytes: ByteArray,
    password: CharArray
): StratumImportResult =
    StratumBackupImporter.importStratumBackup(bytes, password)

/** 顶层入口，委托 [StratumBackupImporter.isStratumBackup] */
fun isStratumBackup(bytes: ByteArray): Boolean =
    StratumBackupImporter.isStratumBackup(bytes)
