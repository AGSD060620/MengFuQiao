package com.ricardo.mengfuqiao.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import com.ricardo.mengfuqiao.data.db.entities.CategoryEntity
import com.ricardo.mengfuqiao.data.db.entities.PasswordHistoryEntity
import com.ricardo.mengfuqiao.data.db.entities.SecurityEventEntity
import com.ricardo.mengfuqiao.data.db.entities.EntryTagEntity
import com.ricardo.mengfuqiao.data.db.entities.TagEntity
import com.ricardo.mengfuqiao.data.db.entities.VaultEntryEntity
import com.ricardo.mengfuqiao.data.db.entities.VaultMetaEntity

@Dao
interface VaultDao {

    @Query("SELECT * FROM categories ORDER BY sortOrder ASC, name ASC")
    suspend fun getAllCategories(): List<CategoryEntity>

    @Query("SELECT * FROM vault_entries WHERE isDeleted = 0 ORDER BY id ASC")
    suspend fun getActiveEntries(): List<VaultEntryEntity>

    @Query("SELECT EXISTS(SELECT 1 FROM vault_entries WHERE isDeleted = 0)")
    suspend fun hasActiveEntries(): Boolean

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertCategoriesIgnore(categories: List<CategoryEntity>)

    @Query("SELECT * FROM categories WHERE name = :name LIMIT 1")
    suspend fun getCategoryByName(name: String): CategoryEntity?

    /** v3 分类以自增 id 为主键：按 name 归并，避免唯一索引冲突，保留既有 id/nameEnc */
    @Transaction
    suspend fun upsertCategories(categories: List<CategoryEntity>) {
        for (cat in categories) {
            val existing = if (cat.id != 0L) null else getCategoryByName(cat.name)
            when {
                cat.id != 0L -> upsertCategory(cat)
                existing != null -> upsertCategory(
                    cat.copy(
                        id = existing.id,
                        nameEnc = cat.nameEnc ?: existing.nameEnc
                    )
                )
                else -> insertCategoriesIgnore(listOf(cat))
            }
        }
    }

    @Upsert
    suspend fun upsertEntries(entries: List<VaultEntryEntity>)

    @Upsert
    suspend fun upsertCategory(category: CategoryEntity)

    @Upsert
    suspend fun upsertEntry(entry: VaultEntryEntity)

    @Query("SELECT * FROM vault_meta WHERE id = 1")
    suspend fun getVaultMeta(): VaultMetaEntity?

    @Upsert
    suspend fun upsertVaultMeta(meta: VaultMetaEntity)

    @Query("SELECT * FROM vault_entries WHERE id = :id")
    suspend fun getEntryById(id: Long): VaultEntryEntity?

    @Query("DELETE FROM vault_entries WHERE id = :id")
    suspend fun deleteEntryById(id: Long)

    @Query("DELETE FROM categories WHERE name NOT IN (SELECT DISTINCT categoryName FROM vault_entries WHERE isDeleted = 0)")
    suspend fun pruneEmptyCategories()

    @Query("DELETE FROM vault_entries")
    suspend fun clearAllEntries()

    @Query("DELETE FROM categories")
    suspend fun clearAllCategories()

    @Query("DELETE FROM tags")
    suspend fun clearAllTags()

    // ---- 阶段4：收藏 / 最近使用 / 分类管理 / 标签 ----

    @Query("UPDATE vault_entries SET isFavorite = :favorite WHERE id = :id")
    suspend fun setEntryFavorite(id: Long, favorite: Boolean)

    @Query("UPDATE vault_entries SET lastUsedAt = :usedAt WHERE id = :id")
    suspend fun setEntryLastUsedAt(id: Long, usedAt: Long)

    @Query("SELECT * FROM categories WHERE id = :id LIMIT 1")
    suspend fun getCategoryById(id: Long): CategoryEntity?

    @Query("DELETE FROM categories WHERE id = :id")
    suspend fun deleteCategoryById(id: Long)

    /** 分类删除/重命名时批量改条目归属（categoryName 与 categoryId 双写保持一致） */
    @Query(
        "UPDATE vault_entries SET categoryName = :newName, categoryId = :newCategoryId " +
            "WHERE categoryName = :oldName"
    )
    suspend fun reassignEntriesCategory(oldName: String, newName: String, newCategoryId: Long?)

    /** 浮生页多选批量改分类：只动未删除的 login 条目，分类名/id/颜色/更新时间一次写齐 */
    @Query(
        "UPDATE vault_entries SET categoryName = :newName, categoryId = :newCategoryId, " +
            "colorHex = :colorHex, updatedAt = :updatedAt " +
            "WHERE id IN (:ids) AND itemType = 'login' AND isDeleted = 0"
    )
    suspend fun batchUpdateEntriesCategory(
        ids: List<Long>,
        newName: String,
        newCategoryId: Long,
        colorHex: String,
        updatedAt: Long
    ): Int

    @Query("SELECT * FROM tags ORDER BY id ASC")
    suspend fun getAllTags(): List<TagEntity>

    @Query("SELECT * FROM entry_tags")
    suspend fun getAllEntryTags(): List<EntryTagEntity>

    @Insert
    suspend fun insertTag(tag: TagEntity): Long

    @Upsert
    suspend fun upsertTag(tag: TagEntity)

    @Query("DELETE FROM entry_tags WHERE entryId = :entryId")
    suspend fun deleteEntryTagsForEntry(entryId: Long)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertEntryTags(links: List<EntryTagEntity>)

    /** 清理无任何条目引用的孤儿标签（其密文名随之消失） */
    @Query("DELETE FROM tags WHERE id NOT IN (SELECT DISTINCT tagId FROM entry_tags)")
    suspend fun pruneOrphanTags()

    // ---- 阶段6：密码历史（password_history，密文列） ----

    @Query("SELECT * FROM password_history ORDER BY changedAt DESC, id DESC")
    suspend fun getAllPasswordHistory(): List<PasswordHistoryEntity>

    @Query(
        "SELECT * FROM password_history WHERE itemId = :itemId " +
            "ORDER BY changedAt DESC, id DESC"
    )
    suspend fun getPasswordHistoryForEntry(itemId: Long): List<PasswordHistoryEntity>

    @Insert
    suspend fun insertPasswordHistory(entry: PasswordHistoryEntity): Long

    @Query("DELETE FROM password_history WHERE id = :id")
    suspend fun deletePasswordHistoryById(id: Long)

    @Query("DELETE FROM password_history WHERE itemId = :itemId")
    suspend fun deletePasswordHistoryForEntry(itemId: Long)

    @Query("DELETE FROM password_history")
    suspend fun clearAllPasswordHistory()

    // ---- 阶段9：安全事件（security_events，只记事件不记秘密）----

    @Insert
    suspend fun insertSecurityEvent(event: SecurityEventEntity): Long

    @Query("SELECT * FROM security_events ORDER BY createdAt DESC, id DESC LIMIT :limit")
    suspend fun getRecentSecurityEvents(limit: Int = 100): List<SecurityEventEntity>

    /** 仅保留最近 keep 条，超出自动清理最旧事件 */
    @Query(
        "DELETE FROM security_events WHERE id NOT IN " +
            "(SELECT id FROM security_events ORDER BY createdAt DESC, id DESC LIMIT :keep)"
    )
    suspend fun pruneSecurityEvents(keep: Int = 500)

    @Query("DELETE FROM entry_tags")
    suspend fun clearAllEntryTags()

    @Transaction
    suspend fun replaceAllData(categories: List<CategoryEntity>, entries: List<VaultEntryEntity>) {
        clearAllPasswordHistory()
        clearAllEntries()
        clearAllTags()
        clearAllCategories()
        if (categories.isNotEmpty()) upsertCategories(categories)
        if (entries.isNotEmpty()) upsertEntries(entries)
    }

    @Transaction
    suspend fun saveCategoriesAndEntries(categories: List<CategoryEntity>, entries: List<VaultEntryEntity>) {
        if (categories.isNotEmpty()) upsertCategories(categories)
        if (entries.isNotEmpty()) upsertEntries(entries)
    }
}
