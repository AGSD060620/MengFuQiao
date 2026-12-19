package com.ricardo.mengfuqiao.core.autofill

import com.ricardo.mengfuqiao.core.crypto.PassNoteDto

/**
 * 阶段7 自动填充关联管理纯逻辑（可单测）。
 *
 * 关联仍存 vault_entry_uris（uriValue 密文 + uriHash 盲索引，结构不变）；
 * 本文件只做解锁态内存中的分组/搜索/校验，不触碰匹配与填充链路。
 * 同一应用/网址可关联多个账号（多账号选择），同一账号不可重复关联同一目标。
 */

/** 解锁态内存中的一条关联（uri 为解密后的规范化目标） */
data class AssociationRecord(
    val uriId: Long,
    val entryId: Long,
    val uri: String,
    val uriType: Int,
    val isAutoLearned: Boolean = false,
    val lastMatchedAt: Long = 0L
) {
    val isApp: Boolean get() = uriType == UriNormalizer.URI_TYPE_APP
    val isInsecureHttp: Boolean
        get() = !isApp &&
            UriNormalizer.normalizeWebUri(uri)?.isInsecureHttp == true
}

/** 同一目标（应用包名/网址）下的全部账号关联 */
data class AssociationGroup(
    val uri: String,
    val uriType: Int,
    val records: List<AssociationRecord>
) {
    val isApp: Boolean get() = uriType == UriNormalizer.URI_TYPE_APP
    val isMultiAccount: Boolean get() = records.size > 1
    val hasAutoLearned: Boolean get() = records.any { it.isAutoLearned }
    val lastMatchedAt: Long get() = records.maxOfOrNull { it.lastMatchedAt } ?: 0L
}

enum class AssociationFilter { ALL, APP, WEB, AUTO_LEARNED, MULTI_ACCOUNT }

object AssociationLogic {

    /** 目标显示名：应用显示包名，网址显示主机名 */
    fun displayLabel(uri: String): String {
        UriNormalizer.extractPackageName(uri)?.let { return it }
        return UriNormalizer.normalizeWebUri(uri)?.host ?: uri
    }

    fun groupByTarget(records: List<AssociationRecord>): List<AssociationGroup> =
        records.groupBy { it.uri }
            .map { (uri, rows) ->
                AssociationGroup(
                    uri = uri,
                    uriType = rows.first().uriType,
                    records = rows.sortedWith(
                        compareByDescending<AssociationRecord> { it.lastMatchedAt }
                            .thenBy { it.entryId }
                    )
                )
            }
            .sortedWith(
                compareByDescending<AssociationGroup> { it.isMultiAccount }
                    .thenBy { displayLabel(it.uri).lowercase() }
            )

    fun filterGroups(
        groups: List<AssociationGroup>,
        filter: AssociationFilter,
        rawQuery: String,
        notesById: Map<Long, PassNoteDto>
    ): List<AssociationGroup> {
        var result = when (filter) {
            AssociationFilter.ALL -> groups
            AssociationFilter.APP -> groups.filter { it.isApp }
            AssociationFilter.WEB -> groups.filter { !it.isApp }
            AssociationFilter.AUTO_LEARNED -> groups.filter { it.hasAutoLearned }
            AssociationFilter.MULTI_ACCOUNT -> groups.filter { it.isMultiAccount }
        }
        val query = rawQuery.trim().lowercase()
        if (query.isEmpty()) return result
        val tokens = query.split(Regex("\\s+")).filter { it.isNotEmpty() }
        result = result.filter { group ->
            val haystacks = mutableListOf(
                group.uri.lowercase(),
                displayLabel(group.uri).lowercase()
            )
            for (record in group.records) {
                val note = notesById[record.entryId] ?: continue
                haystacks += note.title.lowercase()
                haystacks += note.account.lowercase()
            }
            tokens.all { token -> haystacks.any { it.contains(token) } }
        }
        return result
    }

    sealed interface ValidationResult {
        data class Valid(val normalizedUri: String, val uriType: Int) : ValidationResult
        data class Invalid(val message: String) : ValidationResult
    }

    /**
     * 校验新增/编辑关联输入。
     * @param rawInput 用户输入：包名、androidapp://包名、域名或完整网址
     * @param entryId 目标账号条目 id
     * @param existing 现有关联（查重用）
     * @param excludeUriId 编辑时排除自身行
     */
    fun validate(
        rawInput: String,
        entryId: Long,
        existing: List<AssociationRecord>,
        excludeUriId: Long? = null,
        forceType: Int? = null
    ): ValidationResult {
        val raw = rawInput.trim()
        if (raw.isEmpty()) {
            return ValidationResult.Invalid("请输入应用包名或网址")
        }
        val normalized = when (forceType) {
            UriNormalizer.URI_TYPE_APP ->
                UriNormalizer.normalizeAppPackage(raw)
                    ?.let { it to UriNormalizer.URI_TYPE_APP }
            UriNormalizer.URI_TYPE_WEB ->
                UriNormalizer.normalizeWebUri(raw)
                    ?.let { it.normalizedOrigin to UriNormalizer.URI_TYPE_WEB }
            else -> normalizeInput(raw)
        }
            ?: return ValidationResult.Invalid(
                "无法识别：应用请填包名（如 com.example.app），网址请填域名或 https:// 地址"
            )
        val (uri, uriType) = normalized
        val duplicate = existing.any {
            it.uriId != excludeUriId && it.entryId == entryId && it.uri == uri
        }
        if (duplicate) {
            return ValidationResult.Invalid("该账号已关联此应用/网址")
        }
        return ValidationResult.Valid(uri, uriType)
    }

    /**
     * 输入规范化：裸包名（多段点分且非域名形态）按应用处理，
     * 其余走 UriNormalizer（androidapp:// 或网址）。
     * 裸包名与域名的区分：含大写字母或段数>=3 且末段不在常见顶级域
     * 集合时视为包名；不确定时按网址处理，用户可用 androidapp:// 前缀明示。
     */
    fun normalizeInput(raw: String): Pair<String, Int>? {
        val trimmed = raw.trim()
        if (trimmed.startsWith(UriNormalizer.APP_SCHEME_PREFIX, ignoreCase = true)) {
            return UriNormalizer.normalizeAnyUri(trimmed)
        }
        if (trimmed.contains("://")) {
            return UriNormalizer.normalizeAnyUri(trimmed)
        }
        val looksLikePackage = PACKAGE_LIKE_REGEX.matches(trimmed) &&
            (trimmed.any { it.isUpperCase() } ||
                trimmed.substringAfterLast('.').lowercase() !in COMMON_TLDS)
        if (looksLikePackage) {
            UriNormalizer.normalizeAppPackage(trimmed)?.let {
                return it to UriNormalizer.URI_TYPE_APP
            }
        }
        return UriNormalizer.normalizeAnyUri(trimmed)
    }

    private val PACKAGE_LIKE_REGEX =
        Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+$")

    private val COMMON_TLDS = setOf(
        "com", "cn", "net", "org", "io", "co", "me", "tv", "cc", "xyz",
        "top", "site", "online", "app", "dev", "ai", "gov", "edu", "hk",
        "tw", "jp", "kr", "uk", "de", "fr", "us", "info", "biz", "name"
    )

    /** 自动记忆关联（批量解除的对象） */
    fun autoLearned(records: List<AssociationRecord>): List<AssociationRecord> =
        records.filter { it.isAutoLearned }

    /** 概要计数：关联总数 / 目标数 / 多账号目标数 */
    data class Summary(
        val totalRecords: Int,
        val totalTargets: Int,
        val multiAccountTargets: Int,
        val autoLearnedRecords: Int
    )

    fun summary(records: List<AssociationRecord>): Summary {
        val groups = groupByTarget(records)
        return Summary(
            totalRecords = records.size,
            totalTargets = groups.size,
            multiAccountTargets = groups.count { it.isMultiAccount },
            autoLearnedRecords = records.count { it.isAutoLearned }
        )
    }
}
