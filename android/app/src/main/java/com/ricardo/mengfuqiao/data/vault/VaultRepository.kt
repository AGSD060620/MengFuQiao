package com.ricardo.mengfuqiao.data.vault

import com.ricardo.mengfuqiao.core.autofill.UriNormalizer
import com.ricardo.mengfuqiao.core.crypto.AesGcmCipher
import com.ricardo.mengfuqiao.core.crypto.PassNoteDto
import com.ricardo.mengfuqiao.data.db.VaultCryptoMapper
import com.ricardo.mengfuqiao.data.db.dao.VaultDao
import com.ricardo.mengfuqiao.data.db.dao.VaultEntryUriDao
import com.ricardo.mengfuqiao.data.db.entities.CategoryEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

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

    suspend fun unlockWithDek(dekBytes: ByteArray): List<PassNoteDto> = mutex.withLock {
        withContext(Dispatchers.IO) {
            AesGcmCipher.wipe(activeDek)
            val copy = dekBytes.copyOf()
            activeDek = copy

            val entities = vaultDao.getActiveEntries()
            val urisByEntryId = uriDao.getAllUris().groupBy { it.entryId }
            val decrypted = entities.map { entity ->
                val noteUris = urisByEntryId[entity.id]
                    .orEmpty()
                    .mapNotNull { row ->
                        runCatching { VaultCryptoMapper.decryptUriValue(row, copy) }.getOrNull()
                    }
                    .distinct()
                VaultCryptoMapper.toDto(entity, copy).copy(uris = noteUris)
            }
            _notes.value = decrypted
            // 阶段2：解锁后渐进重加密旧格式字段为 v2(AAD)，逐条原子 upsert，中断下次续做；
            // 同时回填分类名密文 nameEnc（v3 双写过渡）。
            runCatching { upgradeLegacyFieldsLocked(entities, decrypted, copy) }
            runCatching { backfillCategoryNameEncLocked(copy) }
            decrypted
        }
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
            val entities = vaultDao.getActiveEntries()
            val urisByEntryId = uriDao.getAllUris().groupBy { it.entryId }
            _notes.value = entities.map { entity ->
                val noteUris = urisByEntryId[entity.id]
                    .orEmpty()
                    .mapNotNull { row ->
                        runCatching { VaultCryptoMapper.decryptUriValue(row, dek) }.getOrNull()
                    }
                    .distinct()
                VaultCryptoMapper.toDto(entity, dek).copy(uris = noteUris)
            }
        }
    }

    suspend fun upsertNote(note: PassNoteDto) = mutex.withLock {
        withContext(Dispatchers.IO) {
            val dek = checkNotNull(activeDek) { "密码库处于锁定状态" }
            val now = System.currentTimeMillis()
            val catName = note.category.ifBlank { "未分类" }
            val existingCat = vaultDao.getAllCategories().find { it.name == catName }
            val catColor = note.color ?: existingCat?.colorHex ?: VibrantColors.PALETTE[0]
            val cleanUris = note.uris
                .mapNotNull { UriNormalizer.normalizeAnyUri(it)?.first }
                .distinct()
            val normalizedNote = note.copy(category = catName, color = catColor, updatedAt = now, uris = cleanUris)

            val existingEntry = vaultDao.getEntryById(normalizedNote.id)
            vaultDao.saveCategoriesAndEntries(
                categories = listOf(
                    CategoryEntity(
                        id = existingCat?.id ?: 0L,
                        name = catName,
                        colorHex = catColor,
                        sortOrder = existingCat?.sortOrder ?: 0,
                        updatedAt = now,
                        nameEnc = existingCat?.let { cat ->
                            VaultCryptoMapper.encryptField(
                                dek, catName,
                                VaultCryptoMapper.fieldAad(cat.id, "category", 1, "nameEnc")
                            )
                        }
                    )
                ),
                entries = listOf(
                    VaultCryptoMapper.toEntity(normalizedNote, dek, now, existing = existingEntry)
                        .copy(categoryId = existingCat?.id ?: existingEntry?.categoryId)
                )
            )
            syncUrisForNote(normalizedNote, dek, now)

            val updated = _notes.value.toMutableList()
            val idx = updated.indexOfFirst { it.id == normalizedNote.id }
            if (idx >= 0) updated[idx] = normalizedNote else updated.add(normalizedNote)
            _notes.value = updated
        }
    }

    suspend fun deleteNote(id: Long) = mutex.withLock {
        withContext(Dispatchers.IO) {
            checkNotNull(activeDek) { "密码库处于锁定状态" }
            vaultDao.deleteEntryById(id)
            vaultDao.pruneEmptyCategories()
            _notes.value = _notes.value.filterNot { it.id == id }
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
            }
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
                    val combinedUris = (existing.uris + item.uris)
                        .mapNotNull { UriNormalizer.normalizeAnyUri(it)?.first }
                        .distinct()
                    merged[idx] = item.copy(uris = combinedUris)
                } else {
                    val cleanUris = item.uris
                        .mapNotNull { UriNormalizer.normalizeAnyUri(it)?.first }
                        .distinct()
                    merged.add(item.copy(uris = cleanUris))
                }
            }
            return merged
        }
    }
}

