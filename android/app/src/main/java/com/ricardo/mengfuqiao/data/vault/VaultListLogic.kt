package com.ricardo.mengfuqiao.data.vault

import com.ricardo.mengfuqiao.core.crypto.PassNoteDto

/**
 * 阶段4 第一页纯逻辑：搜索 / 筛选 / 排序 / 多账号分组 / 标签规范化。
 * 全部在解锁态内存中对已解密列表运算，明文不落盘、不写日志；纯 JVM 可单测。
 */

/** 排序方式（持久化于 AppSettings.passwordSortMode，存枚举名） */
enum class VaultSortMode(val label: String) {
    NAME("名称"),
    RECENT("最近使用"),
    CREATED("创建时间"),
    FAVORITE_FIRST("收藏优先");

    companion object {
        fun fromName(name: String?): VaultSortMode =
            entries.firstOrNull { it.name == name } ?: NAME
    }
}

/** 第一页筛选条件：全部 / 收藏 / 最近使用 / 指定分类 / 指定标签（互斥单选） */
sealed interface VaultFilter {
    data object All : VaultFilter
    data object Favorites : VaultFilter
    data object Recent : VaultFilter
    data class Category(val name: String) : VaultFilter
    data class Tag(val name: String) : VaultFilter

    val isActive: Boolean get() = this !is All
}

object VaultListLogic {

    /** 最近使用筛选上限（按 lastUsedAt 倒序取前 N 条有使用记录的条目） */
    const val RECENT_LIMIT = 30

    private fun normalize(text: String): String =
        text.trim().lowercase().replace(Regex("\\s+"), " ")

    /**
     * 模糊搜索：标题 / 账号 / 分类 / 标签任一字段包含查询（大小写不敏感）。
     * 多词查询要求每个词都在同一条目的任一可搜字段中出现（跨字段 AND）。
     * 空查询返回原列表（不做过滤）。
     */
    fun search(notes: List<PassNoteDto>, rawQuery: String): List<PassNoteDto> {
        val query = normalize(rawQuery)
        if (query.isEmpty()) return notes
        val tokens = query.split(' ').filter { it.isNotEmpty() }
        return notes.filter { note ->
            val haystacks = listOf(
                normalize(note.title),
                normalize(note.account),
                normalize(note.category)
            ) + note.tags.map { normalize(it) }
            tokens.all { token -> haystacks.any { it.contains(token) } }
        }
    }

    fun applyFilter(notes: List<PassNoteDto>, filter: VaultFilter): List<PassNoteDto> =
        when (filter) {
            VaultFilter.All -> notes
            VaultFilter.Favorites -> notes.filter { it.isFavorite }
            VaultFilter.Recent -> notes
                .filter { it.lastUsedAt > 0L }
                .sortedByDescending { it.lastUsedAt }
                .take(RECENT_LIMIT)
            is VaultFilter.Category -> notes.filter { it.category == filter.name }
            is VaultFilter.Tag -> notes.filter { note ->
                note.tags.any { it.equals(filter.name, ignoreCase = true) }
            }
        }

    /** 排序：名称按标题字典序（不区分大小写）；其余模式以名称作稳定次序 */
    fun sort(notes: List<PassNoteDto>, mode: VaultSortMode): List<PassNoteDto> {
        val byName = compareBy<PassNoteDto> { it.title.lowercase() }.thenBy { it.id }
        return when (mode) {
            VaultSortMode.NAME -> notes.sortedWith(byName)
            VaultSortMode.RECENT -> notes.sortedWith(
                compareByDescending<PassNoteDto> { it.lastUsedAt }.then(byName)
            )
            VaultSortMode.CREATED -> notes.sortedWith(
                compareByDescending<PassNoteDto> { it.createdAt }.then(byName)
            )
            VaultSortMode.FAVORITE_FIRST -> notes.sortedWith(
                compareByDescending<PassNoteDto> { it.isFavorite }.then(byName)
            )
        }
    }

    /** 组合入口：先筛选、再搜索、最后排序（最近筛选本身已按时间截断，排序不破坏其集合） */
    fun visibleNotes(
        notes: List<PassNoteDto>,
        query: String,
        filter: VaultFilter,
        sortMode: VaultSortMode
    ): List<PassNoteDto> = sort(search(applyFilter(notes, filter), query), sortMode)

    /**
     * 多账号分组键：优先 groupId，否则同标题（规范化后）视为同一品牌/应用的多账号。
     * 不改变单条目模型，仅供详情页切换与卡片角标展示。
     */
    fun groupKey(note: PassNoteDto): String =
        note.groupId?.takeIf { it.isNotBlank() }?.let { "g:$it" }
            ?: "t:${normalize(note.title)}"

    /** 与指定条目同组（同品牌/同标题）的全部账号，含自身，按账号名排序 */
    fun siblings(notes: List<PassNoteDto>, note: PassNoteDto): List<PassNoteDto> {
        val key = groupKey(note)
        return notes.filter { groupKey(it) == key }
            .sortedWith(compareBy<PassNoteDto> { it.account.lowercase() }.thenBy { it.id })
    }

    /** 每组账号数（>1 时卡片显示「N 个账号」角标） */
    fun groupSizes(notes: List<PassNoteDto>): Map<String, Int> =
        notes.groupingBy { groupKey(it) }.eachCount()

    /** 全部标签（去重、按名称排序），供标签筛选入口 */
    fun allTags(notes: List<PassNoteDto>): List<String> =
        notes.flatMap { it.tags }
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinctBy { it.lowercase() }
            .sortedBy { it.lowercase() }

    /** 规范化单个标签：去首尾空白、压缩内部空白、限长 24 字、去前导 # */
    fun normalizeTag(raw: String): String =
        raw.trim().removePrefix("#").trim()
            .replace(Regex("\\s+"), " ")
            .take(24)
            .trim()

    /** 解析编辑器标签输入：中英文逗号/分号/顿号/换行分隔，去重（不区分大小写），最多 10 个 */
    fun parseTagsInput(raw: String): List<String> =
        raw.split(',', '，', ';', '；', '、', '\n')
            .map { normalizeTag(it) }
            .filter { it.isNotEmpty() }
            .distinctBy { it.lowercase() }
            .take(10)

    fun formatTagsInput(tags: List<String>): String = tags.joinToString("，")
}
