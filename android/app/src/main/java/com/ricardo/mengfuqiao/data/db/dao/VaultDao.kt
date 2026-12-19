package com.ricardo.mengfuqiao.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import com.ricardo.mengfuqiao.data.db.entities.CategoryEntity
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

    @Transaction
    suspend fun replaceAllData(categories: List<CategoryEntity>, entries: List<VaultEntryEntity>) {
        clearAllEntries()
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
