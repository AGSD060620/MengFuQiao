package com.ricardo.mengfuqiao.data.vault

import com.ricardo.mengfuqiao.core.crypto.CryptoJson
import com.ricardo.mengfuqiao.core.crypto.PassNoteDto
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import java.io.ByteArrayOutputStream
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * 阶段6 TOTP 动态密钥（纯 JVM，可单测）。
 *
 * 存储复用 vault_entries 扩展列：itemType="totp"，整包 TotpPayload JSON
 * （含密钥）加密进 payloadEnc（AAD 绑记录ID/类型/schemaVersion，见
 * VaultCryptoMapper），标题加密进 titleEnc。密钥明文仅存在于解锁态内存
 * 与加密备份容器内；验证码只在解锁态内存生成，绝不落盘、不进日志。
 * 算法：RFC 4226 HOTP + RFC 6238 TOTP，标准测试向量见 Stage6TotpHistoryTest。
 */

const val TOTP_ITEM_TYPE = "totp"

enum class TotpAlgorithm(val key: String, val macName: String) {
    SHA1("SHA1", "HmacSHA1"),
    SHA256("SHA256", "HmacSHA256"),
    SHA512("SHA512", "HmacSHA512");

    companion object {
        fun fromKey(key: String?): TotpAlgorithm =
            entries.firstOrNull { it.key.equals(key?.trim(), ignoreCase = true) } ?: SHA1

        fun isValidKey(key: String?): Boolean =
            entries.any { it.key.equals(key?.trim(), ignoreCase = true) }
    }
}

@Serializable
data class TotpPayload(
    /** 发行方/应用名称，如 GitHub */
    val issuer: String = "",
    /** 账号标识，如邮箱或用户名 */
    val account: String = "",
    /** Base32 密钥（规范化：大写、无空格/连字符、无填充符） */
    val secret: String = "",
    val algorithm: String = "SHA1",
    val digits: Int = 6,
    val periodSeconds: Int = 30,
    val note: String = "",
    /** 稳定品牌图标编号（BrandIcons.id）；随加密 payload 与备份一并保存 */
    val iconId: Int? = null,
    /** 自定义图标图片 Base64（优先于编号图标）；随加密 payload 与备份保存 */
    val customIconBase64: String? = null,
    /** 类型：TOTP / HOTP / STEAM */
    val type: String = "TOTP",
    /** HOTP 计数器 */
    val counter: Long = 0L
) {
    fun toJson(): String = CryptoJson.compact.encodeToString(this)

    companion object {
        fun fromJson(json: String?): TotpPayload {
            if (json.isNullOrBlank()) return TotpPayload()
            return runCatching {
                CryptoJson.compact.decodeFromString<TotpPayload>(json)
            }.getOrDefault(TotpPayload())
        }
    }
}

/** 解锁态内存中的动态密钥条目（由 PassNoteDto 派生） */
data class TotpItem(
    val id: Long,
    val title: String,
    val payload: TotpPayload,
    val isFavorite: Boolean = false,
    val tags: List<String> = emptyList(),
    val createdAt: Long = 0L,
    val updatedAt: Long? = null,
    val lastUsedAt: Long = 0L,
    val schemaVersion: Int = 1
) {
    val algorithm: TotpAlgorithm get() = TotpAlgorithm.fromKey(payload.algorithm)
    val displayIssuer: String get() = payload.issuer.ifBlank { title }
}

object TotpLogic {

    const val MIN_SECRET_BYTES = 8
    const val MIN_PERIOD_SECONDS = 5
    const val MAX_PERIOD_SECONDS = 300
    val SUPPORTED_DIGITS = setOf(6, 8)

    // ---- DTO 互转（备份往返：payloadJson 明文仅在加密备份容器内） ----

    fun fromDto(note: PassNoteDto): TotpItem? {
        if (note.itemType != TOTP_ITEM_TYPE) return null
        return TotpItem(
            id = note.id,
            title = note.title,
            payload = TotpPayload.fromJson(note.payloadJson).let { payload ->
                // 兼容 iconId/自定义图标放在 DTO 顶层的备份
                payload.copy(
                    iconId = payload.iconId ?: note.iconId,
                    customIconBase64 = payload.customIconBase64 ?: note.iconBase64
                )
            },
            isFavorite = note.isFavorite,
            tags = note.tags,
            createdAt = note.createdAt,
            updatedAt = note.updatedAt,
            lastUsedAt = note.lastUsedAt,
            schemaVersion = note.schemaVersion
        )
    }

    fun totpsOf(notes: List<PassNoteDto>): List<TotpItem> =
        notes.mapNotNull { fromDto(it) }

    fun toDto(item: TotpItem): PassNoteDto = PassNoteDto(
        id = item.id,
        title = item.title.trim(),
        category = ASSET_CATEGORY_NAME,
        color = "#0A84FF",
        account = "",
        password = null,
        extra = null,
        iconBase64 = item.payload.customIconBase64,
        iconId = item.payload.iconId,
        updatedAt = item.updatedAt,
        uris = emptyList(),
        isFavorite = item.isFavorite,
        lastUsedAt = item.lastUsedAt,
        createdAt = item.createdAt,
        tags = item.tags,
        groupId = null,
        itemType = TOTP_ITEM_TYPE,
        payloadJson = item.payload.copy(
            issuer = item.payload.issuer.trim(),
            account = item.payload.account.trim(),
            secret = normalizeSecret(item.payload.secret),
            algorithm = TotpAlgorithm.fromKey(item.payload.algorithm).key,
            note = item.payload.note.trim()
        ).toJson(),
        schemaVersion = item.schemaVersion
    )

    /** 列表副标题：发行方 · 账号，绝不含密钥与验证码 */
    fun summary(item: TotpItem): String =
        listOf(item.displayIssuer.trim(), item.payload.account.trim())
            .filter { it.isNotEmpty() }
            .distinct()
            .joinToString(" · ")
            .ifEmpty { "动态密钥" }

    // ---- Base32（RFC 4648） ----

    private const val BASE32_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"

    /** 规范化密钥：去空格/连字符/填充符，转大写 */
    fun normalizeSecret(raw: String): String =
        raw.trim().uppercase()
            .replace(" ", "")
            .replace("-", "")
            .replace("\t", "")
            .trimEnd('=')

    /**
     * Base32 解码（容忍缺失填充与小写/空格/连字符）。
     * 非法字符或非法长度返回 null。
     */
    fun base32Decode(raw: String): ByteArray? {
        val clean = normalizeSecret(raw)
        if (clean.isEmpty()) return null
        // Base32 编码长度 mod 8 的合法余数：0,2,4,5,7
        if (clean.length % 8 !in setOf(0, 2, 4, 5, 7)) return null
        val out = ByteArrayOutputStream()
        var buffer = 0
        var bitsLeft = 0
        for (ch in clean) {
            val value = BASE32_ALPHABET.indexOf(ch)
            if (value < 0) return null
            buffer = (buffer shl 5) or value
            bitsLeft += 5
            if (bitsLeft >= 8) {
                bitsLeft -= 8
                out.write((buffer shr bitsLeft) and 0xFF)
            }
        }
        return out.toByteArray()
    }

    fun base32Encode(bytes: ByteArray): String {
        if (bytes.isEmpty()) return ""
        val sb = StringBuilder()
        var buffer = 0
        var bitsLeft = 0
        for (b in bytes) {
            buffer = (buffer shl 8) or (b.toInt() and 0xFF)
            bitsLeft += 8
            while (bitsLeft >= 5) {
                bitsLeft -= 5
                sb.append(BASE32_ALPHABET[(buffer shr bitsLeft) and 0x1F])
            }
        }
        if (bitsLeft > 0) {
            sb.append(BASE32_ALPHABET[(buffer shl (5 - bitsLeft)) and 0x1F])
        }
        return sb.toString()
    }

    fun isValidSecret(raw: String): Boolean {
        val decoded = base32Decode(raw) ?: return false
        return decoded.size >= MIN_SECRET_BYTES
    }

    // ---- HOTP / TOTP（RFC 4226 / RFC 6238） ----

    fun hotp(
        secretBytes: ByteArray,
        counter: Long,
        digits: Int = 6,
        algorithm: TotpAlgorithm = TotpAlgorithm.SHA1
    ): String {
        require(digits in SUPPORTED_DIGITS) { "位数仅支持 6 或 8" }
        val counterBytes = ByteArray(8) { i ->
            (counter shr (56 - i * 8)).toByte()
        }
        val mac = Mac.getInstance(algorithm.macName)
        mac.init(SecretKeySpec(secretBytes, algorithm.macName))
        val hash = mac.doFinal(counterBytes)
        val offset = hash[hash.lastIndex].toInt() and 0x0F
        val binary = ((hash[offset].toInt() and 0x7F) shl 24) or
            ((hash[offset + 1].toInt() and 0xFF) shl 16) or
            ((hash[offset + 2].toInt() and 0xFF) shl 8) or
            (hash[offset + 3].toInt() and 0xFF)
        val modulus = if (digits == 8) 100_000_000 else 1_000_000
        return (binary % modulus).toString().padStart(digits, '0')
    }

    /** 指定时刻的验证码；密钥非法返回 null（UI 显示占位，不抛错刷屏） */
    fun codeAt(item: TotpItem, epochMs: Long): String? {
        val secretBytes = base32Decode(item.payload.secret) ?: return null
        return runCatching {
            when (item.payload.type.uppercase()) {
                "HOTP" -> hotp(
                    secretBytes, item.payload.counter,
                    item.payload.digits, item.algorithm
                )
                "STEAM" -> steamCode(secretBytes, epochMs)
                else -> {
                    val period = item.payload.periodSeconds
                        .coerceIn(MIN_PERIOD_SECONDS, MAX_PERIOD_SECONDS)
                    val counter = Math.floorDiv(epochMs, period * 1000L)
                    hotp(secretBytes, counter, item.payload.digits, item.algorithm)
                }
            }
        }.getOrNull()
    }

    /** Steam Guard：SHA1、30 秒、5 位自定义字母表 */
    fun steamCode(secretBytes: ByteArray, epochMs: Long): String {
        val counter = Math.floorDiv(epochMs, 30_000L)
        val counterBytes = ByteArray(8) { i -> (counter shr (56 - i * 8)).toByte() }
        val mac = Mac.getInstance("HmacSHA1")
        mac.init(SecretKeySpec(secretBytes, "HmacSHA1"))
        val hash = mac.doFinal(counterBytes)
        val offset = hash[hash.lastIndex].toInt() and 0x0F
        var binary = ((hash[offset].toInt() and 0x7F) shl 24) or
            ((hash[offset + 1].toInt() and 0xFF) shl 16) or
            ((hash[offset + 2].toInt() and 0xFF) shl 8) or
            (hash[offset + 3].toInt() and 0xFF)
        val alphabet = "23456789BCDFGHJKMNPQRTVWXY"
        val sb = StringBuilder()
        repeat(5) {
            sb.append(alphabet[binary % alphabet.length])
            binary /= alphabet.length
        }
        return sb.toString()
    }

    fun codeAt(
        secretBase32: String,
        epochSeconds: Long,
        periodSeconds: Int = 30,
        digits: Int = 6,
        algorithm: TotpAlgorithm = TotpAlgorithm.SHA1
    ): String? {
        val secretBytes = base32Decode(secretBase32) ?: return null
        if (periodSeconds <= 0) return null
        return runCatching {
            hotp(secretBytes, Math.floorDiv(epochSeconds, periodSeconds.toLong()), digits, algorithm)
        }.getOrNull()
    }

    /** 当前周期剩余秒数（1..period；恰在周期起点返回 period） */
    fun remainingSeconds(periodSeconds: Int, epochMs: Long): Int {
        val period = periodSeconds.coerceIn(MIN_PERIOD_SECONDS, MAX_PERIOD_SECONDS)
        val elapsedMs = Math.floorMod(epochMs, period * 1000L)
        val remainingMs = period * 1000L - elapsedMs
        return ((remainingMs + 999L) / 1000L).toInt().coerceIn(1, period)
    }

    /** 当前周期剩余比例 0..1（倒计时进度条） */
    fun remainingFraction(periodSeconds: Int, epochMs: Long): Float {
        val period = periodSeconds.coerceIn(MIN_PERIOD_SECONDS, MAX_PERIOD_SECONDS)
        val elapsedMs = Math.floorMod(epochMs, period * 1000L)
        return (1f - elapsedMs.toFloat() / (period * 1000f)).coerceIn(0f, 1f)
    }

    /** 验证码分组显示：6 位 123 456，8 位 1234 5678 */
    fun formatCode(code: String): String = when (code.length) {
        6 -> "${code.substring(0, 3)} ${code.substring(3)}"
        8 -> "${code.substring(0, 4)} ${code.substring(4)}"
        else -> code
    }

    // ---- otpauth URI 解析 ----

    sealed interface OtpAuthParseResult {
        data class Success(val payload: TotpPayload, val suggestedTitle: String) :
            OtpAuthParseResult

        data class Failure(val message: String) : OtpAuthParseResult
    }

    /**
     * 解析标准 otpauth://totp/Label?secret=...&issuer=...&algorithm=...&digits=...&period=...
     * （二维码内容粘贴导入与手动输入共用；HOTP 计数器型明确拒绝并说明）。
     */
    fun parseOtpAuthUri(raw: String): OtpAuthParseResult {
        val text = raw.trim()
        if (!text.startsWith("otpauth://", ignoreCase = true)) {
            return OtpAuthParseResult.Failure("不是 otpauth:// 链接，请粘贴二维码的完整内容")
        }
        val rest = text.substring("otpauth://".length)
        val type = rest.substringBefore('/').lowercase()
        if (type != "totp" && type != "hotp") {
            return OtpAuthParseResult.Failure("仅支持 otpauth://totp/ 或 otpauth://hotp/ 链接")
        }
        val afterType = rest.substringAfter('/', "")
        val labelRaw = afterType.substringBefore('?')
        val queryRaw = afterType.substringAfter('?', "")
        val params = linkedMapOf<String, String>()
        for (pair in queryRaw.split('&')) {
            if (pair.isBlank()) continue
            val key = pair.substringBefore('=').trim().lowercase()
            val value = percentDecode(pair.substringAfter('=', ""), plusAsSpace = true)
            if (key.isNotEmpty()) params[key] = value
        }
        val secret = normalizeSecret(params["secret"].orEmpty())
        if (secret.isEmpty()) {
            return OtpAuthParseResult.Failure("链接缺少 secret 密钥参数")
        }
        if (!isValidSecret(secret)) {
            return OtpAuthParseResult.Failure("链接中的密钥不是有效的 Base32 密钥")
        }
        val algorithmRaw = params["algorithm"]?.trim()?.uppercase()
        if (algorithmRaw != null && !TotpAlgorithm.isValidKey(algorithmRaw)) {
            return OtpAuthParseResult.Failure("不支持的算法：$algorithmRaw（仅 SHA1/SHA256/SHA512）")
        }
        val digits = params["digits"]?.trim()?.toIntOrNull() ?: 6
        if (digits !in SUPPORTED_DIGITS) {
            return OtpAuthParseResult.Failure("不支持的位数：$digits（仅 6 或 8 位）")
        }
        val period = params["period"]?.trim()?.toIntOrNull() ?: 30
        if (period !in MIN_PERIOD_SECONDS..MAX_PERIOD_SECONDS) {
            return OtpAuthParseResult.Failure(
                "不支持的周期：$period 秒（$MIN_PERIOD_SECONDS–$MAX_PERIOD_SECONDS 秒）"
            )
        }
        val label = percentDecode(labelRaw, plusAsSpace = false).trim()
        val labelIssuer: String
        val labelAccount: String
        if (label.contains(':')) {
            labelIssuer = label.substringBefore(':').trim()
            labelAccount = label.substringAfter(':').trim()
        } else {
            labelIssuer = ""
            labelAccount = label
        }
        val issuer = params["issuer"]?.trim()?.takeIf { it.isNotEmpty() } ?: labelIssuer
        val payload = TotpPayload(
            issuer = issuer,
            account = labelAccount,
            secret = secret,
            algorithm = TotpAlgorithm.fromKey(algorithmRaw).key,
            digits = digits,
            periodSeconds = period,
            type = if (type == "hotp") "HOTP" else "TOTP",
            counter = params["counter"]?.trim()?.toLongOrNull() ?: 0L
        )
        val title = issuer.ifBlank { labelAccount.ifBlank { "动态密钥" } }
        return OtpAuthParseResult.Success(payload, title)
    }


    /**
     * Google Authenticator 迁移码 otpauth-migration://offline?data=<base64 protobuf>
     * 自研极简 protobuf 解析（OtpParameters: secret/name/issuer/algorithm/digits/type），
     * 仅取 TOTP 条目，返回 (payload, 建议标题) 列表；解析失败返回空列表。
     */
    fun parseMigrationUri(raw: String): List<Pair<TotpPayload, String>> {
        val text = raw.trim()
        if (!text.startsWith("otpauth-migration://", ignoreCase = true)) return emptyList()
        val dataParam = text.substringAfter("data=", "").substringBefore('&')
        if (dataParam.isBlank()) return emptyList()
        val bytes = runCatching {
            java.util.Base64.getUrlDecoder().decode(
                percentDecode(dataParam, plusAsSpace = false)
            )
        }.getOrNull() ?: runCatching {
            java.util.Base64.getDecoder().decode(
                percentDecode(dataParam, plusAsSpace = false)
            )
        }.getOrNull() ?: return emptyList()

        fun readVarint(buf: ByteArray, pos: IntArray): Long {
            var result = 0L
            var shift = 0
            while (pos[0] < buf.size) {
                val b = buf[pos[0]++].toInt() and 0xFF
                result = result or ((b and 0x7F).toLong() shl shift)
                if (b and 0x80 == 0) break
                shift += 7
                if (shift > 63) break
            }
            return result
        }
        fun readBytes(buf: ByteArray, pos: IntArray): ByteArray {
            val len = readVarint(buf, pos).toInt()
            if (len < 0 || pos[0] + len > buf.size) return ByteArray(0)
            val out = buf.copyOfRange(pos[0], pos[0] + len)
            pos[0] += len
            return out
        }
        fun skipField(buf: ByteArray, pos: IntArray, wire: Int) {
            when (wire) {
                0 -> readVarint(buf, pos)
                1 -> pos[0] = minOf(buf.size, pos[0] + 8)
                2 -> readBytes(buf, pos)
                5 -> pos[0] = minOf(buf.size, pos[0] + 4)
                else -> pos[0] = buf.size
            }
        }

        val results = mutableListOf<Pair<TotpPayload, String>>()
        val pos = intArrayOf(0)
        while (pos[0] < bytes.size) {
            val tag = readVarint(bytes, pos).toInt()
            val field = tag ushr 3
            val wire = tag and 0x7
            if (field == 1 && wire == 2) {
                val entry = readBytes(bytes, pos)
                var secretBytes = ByteArray(0)
                var name = ""
                var issuer = ""
                var algorithm = TotpAlgorithm.SHA1
                var digits = 6
                var type = 2 // 1=HOTP 2=TOTP
                val ep = intArrayOf(0)
                while (ep[0] < entry.size) {
                    val etag = readVarint(entry, ep).toInt()
                    val efield = etag ushr 3
                    val ewire = etag and 0x7
                    when {
                        efield == 1 && ewire == 2 -> secretBytes = readBytes(entry, ep)
                        efield == 2 && ewire == 2 ->
                            name = readBytes(entry, ep).toString(Charsets.UTF_8)
                        efield == 3 && ewire == 2 ->
                            issuer = readBytes(entry, ep).toString(Charsets.UTF_8)
                        efield == 4 && ewire == 0 -> algorithm = when (
                            readVarint(entry, ep).toInt()
                        ) {
                            2 -> TotpAlgorithm.SHA256
                            3 -> TotpAlgorithm.SHA512
                            else -> TotpAlgorithm.SHA1
                        }
                        efield == 5 && ewire == 0 ->
                            digits = if (readVarint(entry, ep).toInt() == 2) 8 else 6
                        efield == 6 && ewire == 0 -> type = readVarint(entry, ep).toInt()
                        else -> skipField(entry, ep, ewire)
                    }
                }
                if (type == 2 && secretBytes.isNotEmpty()) {
                    val account = name.substringAfter(':', name).trim()
                    val payload = TotpPayload(
                        issuer = issuer.trim(),
                        account = account,
                        secret = base32Encode(secretBytes),
                        algorithm = algorithm.key,
                        digits = digits,
                        periodSeconds = 30
                    )
                    if (isValidSecret(payload.secret)) {
                        results += payload to
                            payload.issuer.ifBlank { account.ifBlank { "动态密钥" } }
                    }
                }
            } else {
                skipField(bytes, pos, wire)
            }
        }
        return results
    }

    private fun percentDecode(raw: String, plusAsSpace: Boolean): String {
        val bytes = ByteArrayOutputStream()
        var i = 0
        while (i < raw.length) {
            val ch = raw[i]
            when {
                ch == '%' && i + 2 < raw.length -> {
                    val hex = raw.substring(i + 1, i + 3)
                    val value = hex.toIntOrNull(16)
                    if (value != null) {
                        bytes.write(value)
                        i += 3
                    } else {
                        bytes.write(ch.code)
                        i++
                    }
                }
                ch == '+' && plusAsSpace -> {
                    bytes.write(' '.code)
                    i++
                }
                else -> {
                    bytes.write(ch.toString().toByteArray(Charsets.UTF_8))
                    i++
                }
            }
        }
        return bytes.toString(Charsets.UTF_8.name())
    }

    // ---- 校验 / 查重 / 搜索排序 ----

    /** 返回错误文案列表，空表示通过 */
    fun validate(title: String, payload: TotpPayload): List<String> {
        val errors = mutableListOf<String>()
        if (title.isBlank() && payload.issuer.isBlank()) {
            errors += "请填写标题或发行方"
        }
        val secret = normalizeSecret(payload.secret)
        if (secret.isEmpty()) {
            errors += "请填写密钥（Base32）"
        } else if (base32Decode(secret) == null) {
            errors += "密钥不是有效的 Base32（仅 A–Z、2–7，可带空格分组）"
        } else if (!isValidSecret(secret)) {
            errors += "密钥太短，至少需要 ${MIN_SECRET_BYTES} 字节（约 13 个 Base32 字符）"
        }
        if (!TotpAlgorithm.isValidKey(payload.algorithm)) {
            errors += "算法仅支持 SHA1 / SHA256 / SHA512"
        }
        if (payload.digits !in SUPPORTED_DIGITS) {
            errors += "位数仅支持 6 或 8 位"
        }
        if (payload.periodSeconds !in MIN_PERIOD_SECONDS..MAX_PERIOD_SECONDS) {
            errors += "周期应在 $MIN_PERIOD_SECONDS–$MAX_PERIOD_SECONDS 秒之间"
        }
        return errors
    }

    /** 同发行方+账号+密钥视为重复（编辑自身时传 excludeId 排除） */
    fun findDuplicate(
        items: List<TotpItem>,
        payload: TotpPayload,
        excludeId: Long? = null
    ): TotpItem? {
        val secret = normalizeSecret(payload.secret)
        return items.firstOrNull { item ->
            item.id != excludeId &&
                normalizeSecret(item.payload.secret) == secret &&
                item.payload.issuer.trim().equals(payload.issuer.trim(), ignoreCase = true) &&
                item.payload.account.trim().equals(payload.account.trim(), ignoreCase = true)
        }
    }

    fun search(items: List<TotpItem>, rawQuery: String): List<TotpItem> {
        val query = rawQuery.trim().lowercase()
        if (query.isEmpty()) return items
        val tokens = query.split(Regex("\\s+")).filter { it.isNotEmpty() }
        return items.filter { item ->
            val haystacks = listOf(
                item.title.lowercase(),
                item.payload.issuer.lowercase(),
                item.payload.account.lowercase(),
                item.payload.note.lowercase()
            ) + item.tags.map { it.lowercase() }
            tokens.all { token -> haystacks.any { it.contains(token) } }
        }
    }

    /** 收藏优先，其次发行方/标题，最后账号（动态密钥列表稳定排序） */
    fun sorted(items: List<TotpItem>): List<TotpItem> = items.sortedWith(
        compareByDescending<TotpItem> { it.isFavorite }
            .thenBy { it.displayIssuer.lowercase() }
            .thenBy { it.payload.account.lowercase() }
            .thenBy { it.id }
    )

    fun visibleItems(
        items: List<TotpItem>,
        query: String,
        favoritesOnly: Boolean
    ): List<TotpItem> {
        var result = items
        if (favoritesOnly) result = result.filter { it.isFavorite }
        return sorted(search(result, query))
    }
}
