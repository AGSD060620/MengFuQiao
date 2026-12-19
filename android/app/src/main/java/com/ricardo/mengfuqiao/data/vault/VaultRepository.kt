package com.ricardo.mengfuqiao.data.vault

import com.ricardo.mengfuqiao.core.autofill.UriNormalizer
import com.ricardo.mengfuqiao.core.crypto.AesGcmCipher
import com.ricardo.mengfuqiao.core.crypto.PassNoteDto
import com.ricardo.mengfuqiao.data.db.VaultCryptoMapper
import com.ricardo.mengfuqiao.data.db.dao.VaultDao
import com.ricardo.mengfuqiao.data.db.dao.VaultEntryUriDao
import com.ricardo.mengfuqiao.data.db.entities.CategoryEntity
import com.ricardo.mengfuqiao.data.db.entities.EntryTagEntity
import com.ricardo.mengfuqiao.data.db.entities.TagEntity
import java.security.SecureRandom
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** 分类概览（解锁态内存）：名称来自 categories 表，含无条目的空分类 */
data class CategoryInfo(val id: Long, val name: String, val colorHex: String)

/**
 * 加密密码库仓库：Mutex 串行化 Room 加密读写，锁屏即时清零内存 DEK 与明文缓存
 */
class VaultRepository(
    private val vaultDao: VaultDao,
    private val uriDao: VaultEntryUriDao
) {

    private val mutex = Mutex()
    private var activeDek: ByteArray? = null

    private val _notes = MutableStateFlow<List<PassNoteDto>>(emptyList())
    val notes: StateFlow<List<PassNoteDto>> = _notes.asStateFlow()

    private val _categories = MutableStateFlow<List<CategoryInfo>>(emptyList())
    val categories: StateFlow<List<CategoryInfo>> = _categories.asStateFlow()

    suspend fun unlockWithDek(dekBytes: ByteArray): List<PassNoteDto> = mutex.withLock {
        withContext(Dispatchers.IO) {
            AesGcmCipher.wipe(activeDek)
            val copy = dekBytes.copyOf()
            activeDek = copy

            val entities = vaultDao.getActiveEntries()
            val decrypted = loadNotesLocked(copy, entities)
            _notes.value = decrypted
            refreshCategoriesLocked()
            // 阶段2：解锁后渐进重加密旧格式字段为 v2(AAD)，逐条原子 upsert，中断下次续做；
            // 同时回填分类名密文 nameEnc（v3 双写过渡）。
            runCatching { upgradeLegacyFieldsLocked(entities, decrypted, copy) }
            runCatching { backfillCategoryNameEncLocked(copy) }
            decrypted
        }
    }

    /** 全量解密条目并拼装 URI 绑定与标签（标签名密文仅在此解锁态内存中解密） */
    private suspend fun loadNotesLocked(
        dek: ByteArray,
        entities: List<com.ricardo.mengfuqiao.data.db.entities.VaultEntryEntity>? = null
    ): List<PassNoteDto> {
        // 默认参数不能调用 suspend 函数（Kotlin 不支持），未传时在此加载
        val rows = entities ?: vaultDao.getActiveEntries()
        val urisByEntryId = uriDao.getAllUris().groupBy { it.entryId }
        val tagNameById = vaultDao.getAllTags().mapNotNull { tag ->
            runCatching { tag.id to VaultCryptoMapper.decryptTagName(dek, tag.id, tag.nameEnc) }
                .getOrNull()
        }.toMap()
        val tagsByEntryId = vaultDao.getAllEntryTags().groupBy({ it.entryId }, { it.tagId })
        return rows.map { entity ->
            val noteUris = urisByEntryId[entity.id]
                .orEmpty()
                .mapNotNull { row ->
                    runCatching { VaultCryptoMapper.decryptUriValue(row, dek) }.getOrNull()
                }
                .distinct()
            val noteTags = tagsByEntryId[entity.id].orEmpty()
                .mapNotNull { tagNameById[it] }
                .distinctBy { it.lowercase() }
                .sortedBy { it.lowercase() }
            VaultCryptoMapper.toDto(entity, dek).copy(uris = noteUris, tags = noteTags)
        }
    }

    private suspend fun refreshCategoriesLocked() {
        // 阶段5：资产系统分类仅满足外键，不出现在密码页分类列表/管理中
        _categories.value = vaultDao.getAllCategories()
            .filter { it.name != ASSET_CATEGORY_NAME }
            .map { CategoryInfo(it.id, it.name, it.colorHex) }
    }

    private suspend fun upgradeLegacyFieldsLocked(
        entities: List<com.ricardo.mengfuqiao.data.db.entities.VaultEntryEntity>,
        decrypted: List<PassNoteDto>,
        dek: ByteArray
    ) {
        val byId = decrypted.associateBy { it.id }
        for (entity in entities) {
            if (!VaultCryptoMapper.needsAadUpgrade(entity)) continue
            val note = byId[entity.id] ?: continue
            vaultDao.upsertEntry(
                VaultCryptoMapper.toEntity(note, dek, existing = entity)
            )
        }
    }

    private suspend fun backfillCategoryNameEncLocked(dek: ByteArray) {
        for (cat in vaultDao.getAllCategories()) {
            if (cat.nameEnc == null) {
                vaultDao.upsertCategory(
                    cat.copy(
                        nameEnc = VaultCryptoMapper.encryptField(
                            dek, cat.name,
                            VaultCryptoMapper.fieldAad(cat.id, "category", 1, "nameEnc")
                        )
                    )
                )
            }
        }
    }

    suspend fun lockAndWipeMemory() = mutex.withLock {
        AesGcmCipher.wipe(activeDek)
        activeDek = null
        _notes.value = emptyList()
        _categories.value = emptyList()
    }

    /**
     * 已解锁状态下复制一份 DEK（启用指纹绑定包裹、已解锁时设置主密码用）。
     * 锁定状态返回 null——无认证不得取得 DEK。调用方用后必须清零副本。
     */
    suspend fun copyActiveDek(): ByteArray? = mutex.withLock {
        activeDek?.copyOf()
    }

    /**
     * 当 AutofillAuthActivity 写入自动记忆或自动保存条目后，仅在主库已解锁时刷新内存全量列表
     */
    suspend fun refreshAllFromDiskIfUnlocked() = mutex.withLock {
        val dek = activeDek ?: return@withLock
        withContext(Dispatchers.IO) {
            _notes.value = loadNotesLocked(dek)
            refreshCategoriesLocked()
        }
    }

    suspend fun upsertNote(note: PassNoteDto) = mutex.withLock {
        withContext(Dispatchers.IO) {
            val dek = checkNotNull(activeDek) { "密码库处于锁定状态" }
            val now = System.currentTimeMillis()
            // 阶段5：扩展资产统一归入系统分类（外键占位），不进密码页分类体系
            val isAsset = AssetType.isAssetType(note.itemType)
            val catName = if (isAsset) {
                ASSET_CATEGORY_NAME
            } else {
                note.category.trim().ifBlank { "未分类" }
            }
            val existingCat = vaultDao.getAllCategories().find { it.name == catName }
            val catColor = note.color ?: existingCat?.colorHex ?: VibrantColors.PALETTE[0]
            val cleanUris = note.uris
                .mapNotNull { UriNormalizer.normalizeAnyUri(it)?.first }
                .distinct()
            val existingEntry = vaultDao.getEntryById(note.id)
            val normalizedNote = note.copy(
                category = catName,
                color = catColor,
                updatedAt = now,
                uris = cleanUris,
                tags = VaultListLogic.parseTagsInput(
                    VaultListLogic.formatTagsInput(note.tags)
                ),
                createdAt = existingEntry?.createdAt
                    ?: note.createdAt.takeIf { it > 0L }
                    ?: now,
                lastUsedAt = maxOf(note.lastUsedAt, existingEntry?.lastUsedAt ?: 0L)
            )

            // 先确保分类行存在并取得 id，使 nameEnc 可绑 id 加密、条目 categoryId 准确
            val category = ensureCategoryLocked(catName, catColor, dek, now)
            vaultDao.upsertEntry(
                VaultCryptoMapper.toEntity(normalizedNote, dek, now, existing = existingEntry)
                    .copy(categoryId = category.id)
            )
            // 资产不参与自动填充 URI 绑定；标签与收藏与第一页一致
            if (!isAsset) syncUrisForNote(normalizedNote, dek, now)
            syncTagsForNote(normalizedNote, dek, now)
            refreshCategoriesLocked()

            val updated = _notes.value.toMutableList()
            val idx = updated.indexOfFirst { it.id == normalizedNote.id }
            if (idx >= 0) updated[idx] = normalizedNote else updated.add(normalizedNote)
            _notes.value = updated
        }
    }

    /** 确保分类存在（新建时回填 nameEnc 密文）；返回带 id 的分类行 */
    private suspend fun ensureCategoryLocked(
        name: String,
        colorHex: String,
        dek: ByteArray,
        now: Long
    ): CategoryEntity {
        val existing = vaultDao.getCategoryByName(name)
        if (existing != null) {
            if (existing.nameEnc == null || existing.colorHex != colorHex) {
                val updated = existing.copy(
                    colorHex = colorHex,
                    updatedAt = now,
                    nameEnc = VaultCryptoMapper.encryptField(
                        dek, name,
                        VaultCryptoMapper.fieldAad(existing.id, "category", 1, "nameEnc")
                    )
                )
                vaultDao.upsertCategory(updated)
                return updated
            }
            return existing
        }
        vaultDao.insertCategoriesIgnore(
            listOf(CategoryEntity(name = name, colorHex = colorHex, updatedAt = now))
        )
        val inserted = checkNotNull(vaultDao.getCategoryByName(name)) { "分类创建失败" }
        val withEnc = inserted.copy(
            nameEnc = VaultCryptoMapper.encryptField(
                dek, name,
                VaultCryptoMapper.fieldAad(inserted.id, "category", 1, "nameEnc")
            )
        )
        vaultDao.upsertCategory(withEnc)
        return withEnc
    }

    /** 同步条目标签：新标签以随机 id + nameEnc 密文单次插入，关联全量替换，孤儿标签清理 */
    private suspend fun syncTagsForNote(note: PassNoteDto, dek: ByteArray, now: Long) {
        val wanted = note.tags
            .map { VaultListLogic.normalizeTag(it) }
            .filter { it.isNotEmpty() }
            .distinctBy { it.lowercase() }
        val existingByLowerName = vaultDao.getAllTags().mapNotNull { tag ->
            runCatching {
                VaultCryptoMapper.decryptTagName(dek, tag.id, tag.nameEnc).lowercase() to tag
            }.getOrNull()
        }.toMap()
        val tagIds = mutableListOf<Long>()
        for (name in wanted) {
            val existing = existingByLowerName[name.lowercase()]
            if (existing != null) {
                tagIds += existing.id
            } else {
                var insertedId: Long? = null
                repeat(3) {
                    if (insertedId == null) {
                        val candidate = SecureRandom().nextLong() and Long.MAX_VALUE
                        if (candidate != 0L) {
                            runCatching {
                                vaultDao.insertTag(
                                    TagEntity(
                                        id = candidate,
                                        nameEnc = VaultCryptoMapper.encryptTagName(
                                            dek, candidate, name
                                        ),
                                        createdAt = now,
                                        updatedAt = now
                                    )
                                )
                            }.onSuccess { insertedId = candidate }
                        }
                    }
                }
                insertedId?.let { tagIds += it }
            }
        }
        vaultDao.deleteEntryTagsForEntry(note.id)
        if (tagIds.isNotEmpty()) {
            vaultDao.insertEntryTags(tagIds.distinct().map { EntryTagEntity(note.id, it) })
        }
        vaultDao.pruneOrphanTags()
    }

    // ---- 阶段4：收藏 / 最近使用 / 分类管理 ----

    suspend fun setFavorite(id: Long, favorite: Boolean) = mutex.withLock {
        withContext(Dispatchers.IO) {
            checkNotNull(activeDek) { "密码库处于锁定状态" }
            vaultDao.setEntryFavorite(id, favorite)
            _notes.value = _notes.value.map {
                if (it.id == id) it.copy(isFavorite = favorite) else it
            }
        }
    }

    /** 记录最近使用（复制/查看密码时调用；60 秒内重复使用不重复写库） */
    suspend fun markUsed(id: Long) = mutex.withLock {
        withContext(Dispatchers.IO) {
            checkNotNull(activeDek) { "密码库处于锁定状态" }
            val now = System.currentTimeMillis()
            val current = _notes.value.find { it.id == id } ?: return@withContext
            if (now - current.lastUsedAt < 60_000L) return@withContext
            vaultDao.setEntryLastUsedAt(id, now)
            _notes.value = _notes.value.map {
                if (it.id == id) it.copy(lastUsedAt = now) else it
            }
        }
    }

    /** 新建分类；名称为空或已存在返回 false */
    suspend fun createCategory(name: String): Boolean = mutex.withLock {
        withContext(Dispatchers.IO) {
            val dek = checkNotNull(activeDek) { "密码库处于锁定状态" }
            val clean = name.trim()
            if (clean.isEmpty() || vaultDao.getCategoryByName(clean) != null) {
                return@withContext false
            }
            val usedColors = vaultDao.getAllCategories().map { it.colorHex }.toSet()
            val color = VibrantColors.PALETTE.firstOrNull { it !in usedColors }
                ?: VibrantColors.PALETTE[0]
            ensureCategoryLocked(clean, color, dek, System.currentTimeMillis())
            refreshCategoriesLocked()
            true
        }
    }

    /** 重命名分类：先建新分类行，再批量改条目归属，最后删旧行（FK 安全顺序） */
    suspend fun renameCategory(oldName: String, newName: String): Boolean = mutex.withLock {
        withContext(Dispatchers.IO) {
            val dek = checkNotNull(activeDek) { "密码库处于锁定状态" }
            val clean = newName.trim()
            val old = vaultDao.getCategoryByName(oldName) ?: return@withContext false
            if (clean.isEmpty() || clean == oldName) return@withContext false
            if (vaultDao.getCategoryByName(clean) != null) return@withContext false
            val now = System.currentTimeMillis()
            val created = ensureCategoryLocked(clean, old.colorHex, dek, now)
            vaultDao.reassignEntriesCategory(oldName, clean, created.id)
            vaultDao.deleteCategoryById(old.id)
            _notes.value = _notes.value.map {
                if (it.category == oldName) it.copy(category = clean) else it
            }
            refreshCategoriesLocked()
            true
        }
    }

    /** 删除分类：条目归入「未分类」，不删除任何条目；「未分类」本身不可删 */
    suspend fun deleteCategory(name: String): Boolean = mutex.withLock {
        withContext(Dispatchers.IO) {
            val dek = checkNotNull(activeDek) { "密码库处于锁定状态" }
            if (name == "未分类") return@withContext false
            val target = vaultDao.getCategoryByName(name) ?: return@withContext false
            val now = System.currentTimeMillis()
            val fallback = ensureCategoryLocked(
                "未分类",
                vaultDao.getCategoryByName("未分类")?.colorHex ?: VibrantColors.PALETTE[0],
                dek, now
            )
            vaultDao.reassignEntriesCategory(name, "未分类", fallback.id)
            vaultDao.deleteCategoryById(target.id)
            _notes.value = _notes.value.map {
                if (it.category == name) it.copy(category = "未分类") else it
            }
            refreshCategoriesLocked()
            true
        }
    }

    suspend fun deleteNote(id: Long) = mutex.withLock {
        withContext(Dispatchers.IO) {
            checkNotNull(activeDek) { "密码库处于锁定状态" }
            vaultDao.deleteEntryById(id)
            // 阶段4：空分类保留（分类管理显式增删），仅清理孤儿标签
            vaultDao.pruneOrphanTags()
            _notes.value = _notes.value.filterNot { it.id == id }
            refreshCategoriesLocked()
        }
    }

    suspend fun mergeImportedNotes(imported: List<PassNoteDto>) = mutex.withLock {
        withContext(Dispatchers.IO) {
            val dek = checkNotNull(activeDek) { "密码库处于锁定状态" }
            val merged = mergeNotesPreservingUris(_notes.value, imported)
            val now = System.currentTimeMillis()
            val categories = VaultCryptoMapper.extractCategories(merged, now)
            val existingById = vaultDao.getActiveEntries().associateBy { it.id }
            val entities = merged.map {
                VaultCryptoMapper.toEntity(it, dek, now, existing = existingById[it.id])
            }
            vaultDao.saveCategoriesAndEntries(categories, entities)
            for (note in merged) {
                syncUrisForNote(note, dek, now)
                syncTagsForNote(note, dek, now)
            }
            // 回填导入分类的 nameEnc 与条目 categoryId
            for (cat in vaultDao.getAllCategories()) {
                val ensured = ensureCategoryLocked(cat.name, cat.colorHex, dek, now)
                vaultDao.reassignEntriesCategory(cat.name, cat.name, ensured.id)
            }
            refreshCategoriesLocked()
            _notes.value = merged
        }
    }

    private suspend fun syncUrisForNote(note: PassNoteDto, dekBytes: ByteArray, nowMs: Long) {
        val uriEntities = note.uris.mapNotNull { raw ->
            val (normalized, uriType) = UriNormalizer.normalizeAnyUri(raw) ?: return@mapNotNull null
            VaultCryptoMapper.toUriEntity(
                entryId = note.id,
                normalizedUri = normalized,
                uriType = uriType,
                dekBytes = dekBytes,
                isAutoLearned = false,
                nowMs = nowMs
            )
        }
        uriDao.replaceUrisForEntry(note.id, uriEntities)
    }

    companion object {
        /**
         * 合并外部/老版本备份时保留同 id 条目的本地既有 URI 绑定（绝不被老备份空列表清空）
         */
        fun mergeNotesPreservingUris(
            existingNotes: List<PassNoteDto>,
            importedNotes: List<PassNoteDto>
        ): List<PassNoteDto> {
            val merged = existingNotes.toMutableList()
            for (item in importedNotes) {
                val idx = merged.indexOfFirst { it.id == item.id }
                if (idx >= 0) {
                    val existing = merged[idx]
                    // 阶段5：同 id 类型不一致（旧备份 login 撞本地资产等）时保留本地，
                    // 绝不跨类型覆盖导致 payload 丢失
                    if (existing.itemType != item.itemType) continue
                    val combinedUris = (existing.uris + item.uris)
                        .mapNotNull { UriNormalizer.normalizeAnyUri(it)?.first }
                        .distinct()
                    merged[idx] = item.copy(
                        uris = combinedUris,
                        // 导入合并保留本地收藏/最近使用，标签取并集，创建时间取较早者
                        isFavorite = existing.isFavorite || item.isFavorite,
                        lastUsedAt = maxOf(existing.lastUsedAt, item.lastUsedAt),
                        createdAt = listOf(existing.createdAt, item.createdAt)
                            .filter { it > 0L }.minOrNull() ?: 0L,
                        tags = (existing.tags + item.tags)
                            .distinctBy { it.lowercase() }
                    )
                } else {
                    val cleanUris = item.uris
                        .mapNotNull { UriNormalizer.normalizeAnyUri(it)?.first }
                        .distinct()
                    merged.add(
                        item.copy(
                            uris = if (AssetType.isAssetType(item.itemType)) {
                                emptyList()
                            } else {
                                cleanUris
                            },
                            // 导入资产统一归入系统分类，不污染密码页分类
                            category = if (AssetType.isAssetType(item.itemType)) {
                                ASSET_CATEGORY_NAME
                            } else {
                                item.category
                            }
                        )
                    )
                }
            }
            return merged
        }
    }
}

