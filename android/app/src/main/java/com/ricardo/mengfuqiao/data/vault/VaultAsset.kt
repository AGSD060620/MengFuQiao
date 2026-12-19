package com.ricardo.mengfuqiao.data.vault

import com.ricardo.mengfuqiao.core.crypto.CryptoJson
import com.ricardo.mengfuqiao.core.crypto.PassNoteDto
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import java.util.Calendar

/**
 * 阶段5 扩展数字资产模型（纯 JVM，可单测）。
 *
 * 存储复用 vault_entries 扩展列：itemType 区分类型、payloadEnc 整包加密
 * AssetPayload JSON（AAD 绑记录ID/类型/schemaVersion，见 VaultCryptoMapper）、
 * titleEnc 加密标题。明文 payload 仅存在于解锁态内存与加密备份容器内，
 * 列表脱敏摘要由解锁后内存生成，绝不落盘。
 */

const val LOGIN_ITEM_TYPE = "login"

/** 资产条目的系统分类名（满足 vault_entries.categoryName 外键；不出现在密码页分类列表） */
const val ASSET_CATEGORY_NAME = "保险库"

enum class AssetType(val key: String, val label: String, val colorHex: String) {
    BANK_CARD("bank_card", "银行卡", "#007AFF"),
    IDENTITY("identity", "证件", "#5856D6"),
    SECURE_NOTE("secure_note", "安全笔记", "#FF9500"),
    WIFI("wifi", "Wi-Fi", "#34C759"),
    LICENSE("license", "软件许可证", "#AF52DE"),
    CUSTOM("custom", "自定义资产", "#8E8E93");

    companion object {
        fun fromKey(key: String?): AssetType? = entries.firstOrNull { it.key == key }
        fun isAssetType(key: String?): Boolean = fromKey(key) != null
    }
}

/** payload 内单个字段；label 随 payload 一起加密，自定义资产靠它还原表单 */
@Serializable
data class AssetField(
    val key: String,
    val label: String,
    val value: String = "",
    val sensitive: Boolean = false
)

@Serializable
data class AssetPayload(
    val fields: List<AssetField> = emptyList()
) {
    fun valueOf(key: String): String =
        fields.firstOrNull { it.key == key }?.value.orEmpty()

    fun toJson(): String = CryptoJson.compact.encodeToString(this)

    companion object {
        fun fromJson(json: String?): AssetPayload {
            if (json.isNullOrBlank()) return AssetPayload()
            return runCatching {
                CryptoJson.compact.decodeFromString<AssetPayload>(json)
            }.getOrDefault(AssetPayload())
        }
    }
}

/** 解锁态内存中的资产条目（由 PassNoteDto 派生，见 [AssetLogic.fromDto]） */
data class AssetItem(
    val id: Long,
    val type: AssetType,
    val title: String,
    val payload: AssetPayload,
    val isFavorite: Boolean = false,
    val tags: List<String> = emptyList(),
    val createdAt: Long = 0L,
    val updatedAt: Long? = null,
    val lastUsedAt: Long = 0L,
    val schemaVersion: Int = 1
)

/** 字段模板：表单/校验/详情展示的唯一依据 */
data class AssetFieldTemplate(
    val key: String,
    val label: String,
    val sensitive: Boolean = false,
    val required: Boolean = false,
    val multiline: Boolean = false,
    val hint: String = ""
)

object AssetTemplates {

    private val templates: Map<AssetType, List<AssetFieldTemplate>> = mapOf(
        AssetType.BANK_CARD to listOf(
            AssetFieldTemplate("holder", "持卡人"),
            AssetFieldTemplate("cardNumber", "卡号", sensitive = true, required = true, hint = "12–19 位数字"),
            AssetFieldTemplate("bank", "发卡银行"),
            AssetFieldTemplate("cardKind", "卡种", hint = "储蓄卡 / 信用卡"),
            AssetFieldTemplate("expiry", "有效期", hint = "MM/YY，如 08/28"),
            AssetFieldTemplate("cvv", "CVV", sensitive = true),
            AssetFieldTemplate("pin", "取款密码", sensitive = true),
            AssetFieldTemplate("note", "备注", multiline = true)
        ),
        AssetType.IDENTITY to listOf(
            AssetFieldTemplate("docKind", "证件类型", required = true, hint = "身份证 / 护照 / 驾照 / 其他"),
            AssetFieldTemplate("docNumber", "证件号码", sensitive = true, required = true),
            AssetFieldTemplate("holder", "姓名"),
            AssetFieldTemplate("issueDate", "签发日期", hint = "YYYY-MM-DD"),
            AssetFieldTemplate("expiryDate", "有效期至", hint = "YYYY-MM-DD"),
            AssetFieldTemplate("issuer", "签发机关"),
            AssetFieldTemplate("note", "备注", multiline = true)
        ),
        AssetType.SECURE_NOTE to listOf(
            AssetFieldTemplate("content", "内容", sensitive = true, required = true, multiline = true)
        ),
        AssetType.WIFI to listOf(
            AssetFieldTemplate("ssid", "网络名称（SSID）", required = true),
            AssetFieldTemplate("password", "Wi-Fi 密码", sensitive = true),
            AssetFieldTemplate("security", "加密方式", hint = "WPA2 / WPA3"),
            AssetFieldTemplate("note", "备注", multiline = true)
        ),
        AssetType.LICENSE to listOf(
            AssetFieldTemplate("product", "软件 / 产品", required = true),
            AssetFieldTemplate("licenseKey", "许可证密钥", sensitive = true, required = true),
            AssetFieldTemplate("licensee", "授权人 / 邮箱"),
            AssetFieldTemplate("expiryDate", "到期日期", hint = "YYYY-MM-DD，永久授权可留空"),
            AssetFieldTemplate("note", "备注", multiline = true)
        ),
        // 自定义资产无固定模板，字段由用户增删（label/value/是否敏感）
        AssetType.CUSTOM to emptyList()
    )

    fun of(type: AssetType): List<AssetFieldTemplate> = templates[type].orEmpty()

    /** 按模板生成空 payload（编辑新建时预填字段骨架） */
    fun emptyPayload(type: AssetType): AssetPayload =
        AssetPayload(of(type).map { AssetField(it.key, it.label, "", it.sensitive) })

    /** 编辑既有资产时按模板补齐缺失字段、保留已有值与模板外字段顺序 */
    fun mergeWithTemplate(type: AssetType, payload: AssetPayload): AssetPayload {
        if (type == AssetType.CUSTOM) return payload
        val existing = payload.fields.associateBy { it.key }
        val merged = of(type).map { tpl ->
            existing[tpl.key]?.copy(label = tpl.label, sensitive = tpl.sensitive)
                ?: AssetField(tpl.key, tpl.label, "", tpl.sensitive)
        }
        val extra = payload.fields.filter { f -> of(type).none { it.key == f.key } }
        return AssetPayload(merged + extra)
    }
}

enum class ExpiryStatus { NONE, OK, EXPIRING_SOON, EXPIRED }

data class ExpiryInfo(val status: ExpiryStatus, val daysLeft: Long?) {
    val badgeText: String?
        get() = when (status) {
            ExpiryStatus.NONE, ExpiryStatus.OK -> null
            ExpiryStatus.EXPIRING_SOON -> "${daysLeft} 天后到期"
            ExpiryStatus.EXPIRED ->
                if (daysLeft == 0L) "今日到期" else "已过期 ${-(daysLeft ?: 0L)} 天"
        }
}

object AssetLogic {

    /** 到期提醒窗口：90 天内显示角标 */
    const val EXPIRY_WARN_DAYS = 90L

    // ---- DTO 互转（备份往返：payloadJson 明文仅在加密备份容器内） ----

    fun fromDto(note: PassNoteDto): AssetItem? {
        val type = AssetType.fromKey(note.itemType) ?: return null
        return AssetItem(
            id = note.id,
            type = type,
            title = note.title,
            payload = AssetPayload.fromJson(note.payloadJson),
            isFavorite = note.isFavorite,
            tags = note.tags,
            createdAt = note.createdAt,
            updatedAt = note.updatedAt,
            lastUsedAt = note.lastUsedAt,
            schemaVersion = note.schemaVersion
        )
    }

    fun assetsOf(notes: List<PassNoteDto>): List<AssetItem> =
        notes.mapNotNull { fromDto(it) }

    /** 密码页只显示 login；资产与动态密钥（totp，阶段6）各有独立列表，不混杂 */
    fun loginNotesOf(notes: List<PassNoteDto>): List<PassNoteDto> =
        notes.filter { it.itemType == LOGIN_ITEM_TYPE }

    fun toDto(asset: AssetItem): PassNoteDto = PassNoteDto(
        id = asset.id,
        title = asset.title.trim(),
        category = ASSET_CATEGORY_NAME,
        color = asset.type.colorHex,
        account = "",
        password = null,
        extra = null,
        iconBase64 = null,
        updatedAt = asset.updatedAt,
        uris = emptyList(),
        isFavorite = asset.isFavorite,
        lastUsedAt = asset.lastUsedAt,
        createdAt = asset.createdAt,
        tags = asset.tags,
        groupId = null,
        itemType = asset.type.key,
        payloadJson = asset.payload.toJson(),
        schemaVersion = asset.schemaVersion
    )

    // ---- 脱敏与列表摘要（解锁后内存生成） ----

    /** 敏感值脱敏：保留后 4 位，其余圆点；长度 ≤4 全部遮蔽 */
    fun maskValue(raw: String): String {
        val value = raw.trim()
        if (value.isEmpty()) return ""
        if (value.length <= 4) return "••••"
        return "•••• " + value.takeLast(4)
    }

    /** 卡号脱敏：按 4 位分组展示尾号，如 •••• •••• •••• 1234 */
    fun maskCardNumber(raw: String): String {
        val digits = raw.filter { it.isDigit() }
        if (digits.length <= 4) return maskValue(raw)
        return "•••• •••• •••• " + digits.takeLast(4)
    }

    /** 列表副标题摘要：只含类型信息与脱敏尾号，绝不含完整敏感值 */
    fun summary(asset: AssetItem): String {
        val p = asset.payload
        return when (asset.type) {
            AssetType.BANK_CARD -> {
                val tail = p.valueOf("cardNumber").filter { it.isDigit() }.takeLast(4)
                listOf(p.valueOf("bank").trim(), if (tail.isNotEmpty()) "尾号 $tail" else "")
                    .filter { it.isNotEmpty() }.joinToString(" · ")
                    .ifEmpty { asset.type.label }
            }
            AssetType.IDENTITY -> {
                val tail = p.valueOf("docNumber").trim().takeLast(4)
                listOf(p.valueOf("docKind").trim(), if (tail.isNotEmpty()) "••••$tail" else "")
                    .filter { it.isNotEmpty() }.joinToString(" · ")
                    .ifEmpty { asset.type.label }
            }
            AssetType.SECURE_NOTE -> {
                val len = p.valueOf("content").length
                if (len > 0) "安全笔记 · $len 字" else asset.type.label
            }
            AssetType.WIFI -> p.valueOf("ssid").trim().ifEmpty { asset.type.label }
            AssetType.LICENSE -> p.valueOf("product").trim().ifEmpty { asset.type.label }
            AssetType.CUSTOM -> asset.payload.fields
                .firstOrNull { it.label.isNotBlank() }?.label?.trim()
                ?: asset.type.label
        }
    }

    // ---- 校验 ----

    /** 返回错误文案列表，空表示通过 */
    fun validate(type: AssetType, title: String, payload: AssetPayload): List<String> {
        val errors = mutableListOf<String>()
        if (title.isBlank()) errors += "请填写标题"
        if (type == AssetType.CUSTOM) {
            val usable = payload.fields.filter { it.label.isNotBlank() && it.value.isNotBlank() }
            if (usable.isEmpty()) errors += "请至少填写一个字段（名称和内容）"
            if (payload.fields.any { it.label.isBlank() && it.value.isNotBlank() }) {
                errors += "有字段缺少名称"
            }
            return errors
        }
        for (tpl in AssetTemplates.of(type)) {
            val value = payload.valueOf(tpl.key).trim()
            if (tpl.required && value.isEmpty()) {
                errors += "请填写${tpl.label}"
                continue
            }
            if (value.isEmpty()) continue
            when (tpl.key) {
                "cardNumber" -> {
                    val digits = value.filter { it.isDigit() }
                    val onlyDigitsAndSep = value.all { it.isDigit() || it == ' ' || it == '-' }
                    if (!onlyDigitsAndSep || digits.length !in 12..19) {
                        errors += "卡号应为 12–19 位数字"
                    }
                }
                "expiry" -> if (parseCardExpiryEpochDay(value) == null) {
                    errors += "有效期格式应为 MM/YY"
                }
                "expiryDate", "issueDate" -> if (parseDateEpochDay(value) == null) {
                    errors += "${tpl.label}格式应为 YYYY-MM-DD"
                }
                "cvv" -> if (!value.all { it.isDigit() } || value.length !in 3..4) {
                    errors += "CVV 应为 3–4 位数字"
                }
            }
        }
        return errors
    }

    /** 保存前清理：去空白、丢弃全空字段（自定义资产保留用户字段顺序） */
    fun cleanedPayload(type: AssetType, payload: AssetPayload): AssetPayload {
        val fields = payload.fields.map {
            it.copy(label = it.label.trim(), value = it.value.trim())
        }
        return AssetPayload(
            if (type == AssetType.CUSTOM) {
                fields.filter { it.label.isNotEmpty() || it.value.isNotEmpty() }
            } else {
                fields.filter { it.value.isNotEmpty() }
            }
        )
    }

    // ---- 到期判定（本地计算，仅列表角标） ----

    /** 资产的到期日（epoch day）；无到期字段/未填写/格式错误返回 null */
    fun expiryEpochDay(asset: AssetItem): Long? = when (asset.type) {
        AssetType.BANK_CARD -> parseCardExpiryEpochDay(asset.payload.valueOf("expiry"))
        AssetType.IDENTITY, AssetType.LICENSE ->
            parseDateEpochDay(asset.payload.valueOf("expiryDate"))
        else -> null
    }

    fun expiryInfo(asset: AssetItem, todayEpochDay: Long): ExpiryInfo {
        val expiry = expiryEpochDay(asset) ?: return ExpiryInfo(ExpiryStatus.NONE, null)
        val daysLeft = expiry - todayEpochDay
        return when {
            daysLeft < 0L -> ExpiryInfo(ExpiryStatus.EXPIRED, daysLeft)
            daysLeft == 0L -> ExpiryInfo(ExpiryStatus.EXPIRED, 0L)
            daysLeft <= EXPIRY_WARN_DAYS -> ExpiryInfo(ExpiryStatus.EXPIRING_SOON, daysLeft)
            else -> ExpiryInfo(ExpiryStatus.OK, daysLeft)
        }
    }

    /** 本地时区今日 epoch day */
    fun todayEpochDay(nowMs: Long = System.currentTimeMillis()): Long {
        val cal = Calendar.getInstance()
        cal.timeInMillis = nowMs
        return epochDay(
            cal.get(Calendar.YEAR),
            cal.get(Calendar.MONTH) + 1,
            cal.get(Calendar.DAY_OF_MONTH)
        )
    }

    /** 银行卡有效期 MM/YY 或 MM/YYYY → 该月最后一天 */
    fun parseCardExpiryEpochDay(raw: String): Long? {
        val parts = raw.trim().split('/', '-')
        if (parts.size != 2) return null
        val month = parts[0].trim().toIntOrNull() ?: return null
        var year = parts[1].trim().toIntOrNull() ?: return null
        if (month !in 1..12) return null
        if (year in 0..99) year += 2000
        if (year !in 2000..2099) return null
        val lastDay = daysInMonth(year, month)
        return epochDay(year, month, lastDay)
    }

    /** YYYY-MM-DD / YYYY/MM/DD / YYYY.MM.DD → epoch day，非法日期返回 null */
    fun parseDateEpochDay(raw: String): Long? {
        val text = raw.trim()
        if (text.isEmpty()) return null
        val parts = text.split('-', '/', '.')
        if (parts.size != 3) return null
        val year = parts[0].trim().toIntOrNull() ?: return null
        val month = parts[1].trim().toIntOrNull() ?: return null
        val day = parts[2].trim().toIntOrNull() ?: return null
        if (year !in 1900..2200 || month !in 1..12) return null
        if (day !in 1..daysInMonth(year, month)) return null
        return epochDay(year, month, day)
    }

    fun daysInMonth(year: Int, month: Int): Int = when (month) {
        1, 3, 5, 7, 8, 10, 12 -> 31
        4, 6, 9, 11 -> 30
        2 -> if (isLeapYear(year)) 29 else 28
        else -> 0
    }

    fun isLeapYear(year: Int): Boolean =
        (year % 4 == 0 && year % 100 != 0) || year % 400 == 0

    /** Howard Hinnant days-from-civil：公历日期 → 1970-01-01 起天数 */
    fun epochDay(year: Int, month: Int, day: Int): Long {
        val y = if (month <= 2) year - 1 else year
        val era = if (y >= 0) y else y - 399
        val yoe = (era / 400).let { y - it * 400 }
        val eraAdj = era / 400
        val mp = if (month > 2) month - 3 else month + 9
        val doy = (153 * mp + 2) / 5 + day - 1
        val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
        return eraAdj * 146097L + doe - 719468L
    }

    // ---- 搜索 / 筛选 / 排序（解锁态内存，与第一页一致体验） ----

    fun search(assets: List<AssetItem>, rawQuery: String): List<AssetItem> {
        val query = rawQuery.trim().lowercase()
        if (query.isEmpty()) return assets
        val tokens = query.split(Regex("\\s+")).filter { it.isNotEmpty() }
        return assets.filter { asset ->
            val haystacks = listOf(
                asset.title.lowercase(),
                asset.type.label.lowercase(),
                summary(asset).lowercase()
            ) + asset.tags.map { it.lowercase() } +
                asset.payload.fields.flatMap {
                    listOf(it.label.lowercase(), it.value.lowercase())
                }
            tokens.all { token -> haystacks.any { it.contains(token) } }
        }
    }

    /** 收藏优先，其次最近更新，最后标题 */
    fun sorted(assets: List<AssetItem>): List<AssetItem> = assets.sortedWith(
        compareByDescending<AssetItem> { it.isFavorite }
            .thenByDescending { it.updatedAt ?: 0L }
            .thenBy { it.title.lowercase() }
            .thenBy { it.id }
    )

    fun visibleAssets(
        assets: List<AssetItem>,
        query: String,
        typeFilter: AssetType?,
        favoritesOnly: Boolean
    ): List<AssetItem> {
        var result = assets
        if (typeFilter != null) result = result.filter { it.type == typeFilter }
        if (favoritesOnly) result = result.filter { it.isFavorite }
        return sorted(search(result, query))
    }
}
