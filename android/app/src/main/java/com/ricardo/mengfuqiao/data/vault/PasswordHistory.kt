package com.ricardo.mengfuqiao.data.vault

import com.ricardo.mengfuqiao.core.crypto.PasswordHistoryDto

/**
 * 阶段6 密码历史纯逻辑（可单测）。
 *
 * 历史值落盘于 password_history.passwordEnc（AES-256-GCM，AAD 绑
 * 历史行ID+条目ID，见 VaultCryptoMapper），明文仅存在于解锁态内存
 * 与加密备份容器内。改密码时旧密码自动留存；恢复历史时当前密码
 * 同样留存，恢复操作本身可逆。每条目最多保留 [MAX_ENTRIES] 条。
 */
object PasswordHistoryLogic {

    const val MAX_ENTRIES = 20

    /** 是否应留存旧密码：旧密码非空且与新密码不同才留存 */
    fun shouldArchive(oldPassword: String?, newPassword: String?): Boolean {
        val old = oldPassword.orEmpty()
        if (old.isEmpty()) return false
        return old != newPassword.orEmpty()
    }

    /** 按变更时间倒序（新在前），同刻按 id 倒序保证稳定 */
    fun sortedDesc(entries: List<PasswordHistoryDto>): List<PasswordHistoryDto> =
        entries.sortedWith(
            compareByDescending<PasswordHistoryDto> { it.changedAt }
                .thenByDescending { it.id }
        )

    /** 截断到上限（保留最新 MAX_ENTRIES 条） */
    fun capped(entries: List<PasswordHistoryDto>): List<PasswordHistoryDto> =
        sortedDesc(entries).take(MAX_ENTRIES)

    /** 超出上限应删除的旧条目（供仓库清理落盘行） */
    fun overflow(entries: List<PasswordHistoryDto>): List<PasswordHistoryDto> =
        sortedDesc(entries).drop(MAX_ENTRIES)

    /**
     * 导入合并两份历史：按（密码+变更时间）去重取并集，截断到上限。
     * 本地条目优先保留其行 id，导入条目的 id 在落盘同步时重新分配。
     */
    fun merge(
        local: List<PasswordHistoryDto>,
        imported: List<PasswordHistoryDto>
    ): List<PasswordHistoryDto> {
        val seen = mutableSetOf<Pair<String, Long>>()
        val merged = mutableListOf<PasswordHistoryDto>()
        for (entry in local + imported) {
            if (entry.password.isEmpty()) continue
            if (seen.add(entry.password to entry.changedAt)) {
                merged += entry
            }
        }
        return capped(merged)
    }

    /**
     * 导入时当前密码被覆盖的留存判定：导入密码与本地不同且本地非空，
     * 返回应补入历史的本地旧密码条目（changedAt 取本地条目更新时间，
     * 未知时取导入时刻），否则 null。
     */
    fun archiveOnImportOverwrite(
        localPassword: String?,
        importedPassword: String?,
        localUpdatedAt: Long?,
        nowMs: Long
    ): PasswordHistoryDto? {
        if (!shouldArchive(localPassword, importedPassword)) return null
        return PasswordHistoryDto(
            id = 0L,
            password = localPassword.orEmpty(),
            changedAt = localUpdatedAt?.takeIf { it > 0L } ?: nowMs
        )
    }
}
