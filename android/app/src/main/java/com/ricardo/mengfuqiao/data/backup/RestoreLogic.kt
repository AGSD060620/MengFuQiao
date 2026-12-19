package com.ricardo.mengfuqiao.data.backup

import com.ricardo.mengfuqiao.core.autofill.UriNormalizer
import com.ricardo.mengfuqiao.core.crypto.PassNoteDto
import com.ricardo.mengfuqiao.data.vault.ASSET_CATEGORY_NAME
import com.ricardo.mengfuqiao.data.vault.LOGIN_ITEM_TYPE
import com.ricardo.mengfuqiao.data.vault.PasswordHistoryLogic

/** 阶段8 恢复模式：合并（保留本地独有条目）/ 完全替换（以备份为准） */
enum class RestoreMode(val label: String) {
    MERGE("合并恢复"),
    REPLACE("完全替换")
}

/** 恢复结果概要（只含计数，不含任何秘密内容，可进安全事件 detail） */
data class RestoreSummary(
    val mode: RestoreMode,
    val importedCount: Int,
    val finalCount: Int,
    val addedCount: Int,
    val updatedCount: Int,
    val removedCount: Int
) {
    fun toEventDetail(): String =
        "mode=${mode.name.lowercase()},imported=$importedCount," +
            "final=$finalCount,added=$addedCount,updated=$updatedCount," +
            "removed=$removedCount"
}

/**
 * 阶段8 恢复纯逻辑（可单测）：在触碰数据库之前，先在内存中算出恢复后的
 * 完整条目集（暂存集）并校验；仓库层随后把暂存集在单一 Room 事务内
 * 写入并回读校验，事务失败整体回滚，现有保险库不被覆盖。
 */
object RestoreLogic {

    /**
     * 计算恢复后的完整条目集。导入数据结构校验失败直接抛错，
     * 调用方此时尚未写入任何数据。
     */
    fun buildFinalNotes(
        current: List<PassNoteDto>,
        imported: List<PassNoteDto>,
        mode: RestoreMode,
        nowMs: Long = System.currentTimeMillis()
    ): List<PassNoteDto> {
        val problems = BackupCryptoService.validateImportedNotes(imported)
        require(problems.isEmpty()) {
            "备份数据结构校验失败，拒绝恢复：${problems.first()}"
        }
        val finalNotes = when (mode) {
            RestoreMode.MERGE -> mergeNotesPreservingUris(current, imported, nowMs)
            RestoreMode.REPLACE -> imported.map { normalizeImported(it) }
        }
        val finalProblems = BackupCryptoService.validateImportedNotes(finalNotes)
        require(finalProblems.isEmpty()) {
            "恢复结果校验失败，拒绝写入：${finalProblems.first()}"
        }
        return finalNotes
    }

    fun summarize(
        current: List<PassNoteDto>,
        imported: List<PassNoteDto>,
        finalNotes: List<PassNoteDto>,
        mode: RestoreMode
    ): RestoreSummary {
        val currentIds = current.map { it.id }.toSet()
        val importedIds = imported.map { it.id }.toSet()
        val finalIds = finalNotes.map { it.id }.toSet()
        return RestoreSummary(
            mode = mode,
            importedCount = imported.size,
            finalCount = finalNotes.size,
            addedCount = finalIds.count { it !in currentIds },
            updatedCount = importedIds.count { it in currentIds },
            removedCount = currentIds.count { it !in finalIds }
        )
    }

    /** 完全替换模式的导入条目规范化：资产归系统分类、URI/历史/标签清理 */
    fun normalizeImported(item: PassNoteDto): PassNoteDto {
        val isLogin = item.itemType == LOGIN_ITEM_TYPE
        return item.copy(
            // 与落盘映射一致的归一化：资产账号类字段为空，login 无 payload，
            // 使事务内回读校验的规范哈希可直接比对
            account = if (isLogin) item.account else "",
            password = if (isLogin) item.password else null,
            extra = if (isLogin) item.extra else null,
            iconBase64 = if (isLogin) item.iconBase64 else null,
            payloadJson = if (isLogin) null else item.payloadJson,
            groupId = if (isLogin) item.groupId else null,
            category = when {
                !isLogin -> ASSET_CATEGORY_NAME
                item.category.isBlank() -> "未分类"
                else -> item.category
            },
            uris = if (isLogin) {
                item.uris.mapNotNull { UriNormalizer.normalizeAnyUri(it)?.first }
                    .distinct()
            } else {
                emptyList()
            },
            passwordHistory = if (isLogin) {
                PasswordHistoryLogic.capped(item.passwordHistory)
            } else {
                emptyList()
            },
            tags = item.tags.map { it.trim() }.filter { it.isNotEmpty() }
                .distinctBy { it.lowercase() }
        )
    }

    /**
     * 合并外部/老版本备份时保留同 id 条目的本地既有 URI 绑定
     * （绝不被老备份空列表清空）；同 id 类型不一致保留本地条目，
     * 绝不跨类型覆盖导致 payload 丢失（阶段5/6 规则延续）。
     */
    fun mergeNotesPreservingUris(
        existingNotes: List<PassNoteDto>,
        importedNotes: List<PassNoteDto>,
        nowMs: Long = System.currentTimeMillis()
    ): List<PassNoteDto> {
        val merged = existingNotes.toMutableList()
        for (item in importedNotes) {
            val idx = merged.indexOfFirst { it.id == item.id }
            if (idx >= 0) {
                val existing = merged[idx]
                if (existing.itemType != item.itemType) continue
                val combinedUris = (existing.uris + item.uris)
                    .mapNotNull { UriNormalizer.normalizeAnyUri(it)?.first }
                    .distinct()
                val overwriteArchive =
                    PasswordHistoryLogic.archiveOnImportOverwrite(
                        localPassword = existing.password,
                        importedPassword = item.password,
                        localUpdatedAt = existing.updatedAt,
                        nowMs = nowMs
                    )
                val mergedHistory = PasswordHistoryLogic.merge(
                    existing.passwordHistory,
                    item.passwordHistory + listOfNotNull(overwriteArchive)
                )
                merged[idx] = normalizeImported(item).copy(
                    uris = combinedUris,
                    passwordHistory = if (item.itemType == LOGIN_ITEM_TYPE) {
                        mergedHistory
                    } else {
                        emptyList()
                    },
                    isFavorite = existing.isFavorite || item.isFavorite,
                    lastUsedAt = maxOf(existing.lastUsedAt, item.lastUsedAt),
                    createdAt = listOf(existing.createdAt, item.createdAt)
                        .filter { it > 0L }.minOrNull() ?: 0L,
                    tags = (existing.tags + item.tags)
                        .distinctBy { it.lowercase() }
                )
            } else {
                merged.add(normalizeImported(item))
            }
        }
        return merged
    }
}

/**
 * 暂存切换：先把新状态完整暂存，写入/校验全部成功后才切换为当前状态；
 * 写入中途失败时当前状态保持原样（仓库层内存状态与此同理，
 * 数据库侧由 Room 事务回滚保证）。
 */
class StagedRestore<T>(initial: T) {
    var current: T = initial
        private set

    /**
     * 以 [staged] 为目标执行 [commit]（写库+回读校验）；成功才切换，
     * 抛错时 [current] 不变并原样上抛。
     */
    fun switchTo(staged: T, commit: (T) -> Unit) {
        commit(staged)
        current = staged
    }

    suspend fun switchToSuspend(staged: T, commit: suspend (T) -> Unit) {
        commit(staged)
        current = staged
    }
}
