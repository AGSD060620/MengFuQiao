package com.ricardo.mengfuqiao.data.vault

import com.ricardo.mengfuqiao.core.autofill.AssociationLogic
import com.ricardo.mengfuqiao.core.autofill.AssociationRecord
import com.ricardo.mengfuqiao.core.autofill.UriNormalizer
import com.ricardo.mengfuqiao.core.crypto.AesGcmCipher
import com.ricardo.mengfuqiao.core.crypto.PassNoteDto
import com.ricardo.mengfuqiao.core.crypto.PasswordHistoryDto
import com.ricardo.mengfuqiao.data.db.VaultCryptoMapper
import com.ricardo.mengfuqiao.data.db.dao.VaultDao
import com.ricardo.mengfuqiao.data.db.dao.VaultEntryUriDao
import com.ricardo.mengfuqiao.data.db.entities.CategoryEntity
import com.ricardo.mengfuqiao.data.db.entities.EntryTagEntity
import com.ricardo.mengfuqiao.data.db.entities.PasswordHistoryEntity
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

    /** 阶段7 关联列表（解锁态内存，含自动记忆/最近匹配元数据；锁定清空） */
    private val _associations = MutableStateFlow<List<AssociationRecord>>(emptyList())
    val associations: StateFlow<List<AssociationRecord>> = _associations.asStateFlow()

    suspend fun unlockWithDek(dekBytes: ByteArray): List<PassNoteDto> = mutex.withLock {
        withContext(Dispatchers.IO) {
            AesGcmCipher.wipe(activeDek)
            val copy = dekBytes.copyOf()
            activeDek = copy

            val entities = vaultDao.getActiveEntries()
            val decrypted = loadNotesLocked(copy, entities)
            _notes.value = decrypted
            refreshCategoriesLocked()
            refreshAssociationsLocked(copy)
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
        // 阶段6：密码历史密文仅在此解锁态内存中解密（认证失败的行跳过，不阻断解锁）
        val historyByEntryId = vaultDao.getAllPasswordHistory()
            .groupBy { it.itemId }
            .mapValues { (_, rows) ->
                PasswordHistoryLogic.capped(rows.mapNotNull { row ->
                    runCatching {
                        PasswordHistoryDto(
                            id = row.id,
                            password = VaultCryptoMapper.decryptPasswordHistory(
                                dek, row.id, row.itemId, row.passwordEnc
                            ),
                            changedAt = row.changedAt
                        )
                    }.getOrNull()
                })
            }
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
            VaultCryptoMapper.toDto(entity, dek).copy(
                uris = noteUris,
                tags = noteTags,
                passwordHistory = if (entity.itemType == LOGIN_ITEM_TYPE) {
                    historyByEntryId[entity.id].orEmpty()
                } else {
                    emptyList()
                }
            )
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
        _associations.value = emptyList()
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
            refreshAssociationsLocked(dek)
        }
    }

    suspend fun upsertNote(note: PassNoteDto) = mutex.withLock {
        withContext(Dispatchers.IO) { upsertNoteLocked(note) }
    }

    /** 调用方须已持 mutex 且在 IO 上下文；返回规范化后的条目 */
    private suspend fun upsertNoteLocked(note: PassNoteDto): PassNoteDto {
            val dek = checkNotNull(activeDek) { "密码库处于锁定状态" }
            val now = System.currentTimeMillis()
            // 阶段5/6：扩展资产与动态密钥统一归入系统分类（外键占位），
            // 不进密码页分类体系、不参与自动填充 URI 绑定
            val isAsset = note.itemType != LOGIN_ITEM_TYPE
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
            // 阶段6 密码历史：login 条目改密码时旧密码加密留存（见下方落盘）
            val existingNote = _notes.value.find { it.id == note.id }
            val oldPassword = when {
                note.itemType != LOGIN_ITEM_TYPE -> null
                existingNote != null -> existingNote.password
                existingEntry != null && existingEntry.itemType == LOGIN_ITEM_TYPE ->
                    existingEntry.passwordEnc?.let { enc ->
                        runCatching {
                            VaultCryptoMapper.decryptField(
                                dek, enc,
                                VaultCryptoMapper.fieldAad(
                                    existingEntry.id, existingEntry.itemType,
                                    existingEntry.schemaVersion, "passwordEnc"
                                )
                            )
                        }.getOrNull()
                    }
                else -> null
            }
            val archiveOld = PasswordHistoryLogic.shouldArchive(oldPassword, note.password)
            val priorHistory = if (note.itemType == LOGIN_ITEM_TYPE) {
                loadHistoryLocked(dek, note.id)
            } else {
                emptyList()
            }
            val normalizedNote = note.copy(
                passwordHistory = priorHistory,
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
            // 资产/动态密钥不参与自动填充 URI 绑定；标签与收藏与第一页一致
            if (!isAsset) syncUrisForNote(normalizedNote, dek, now)
            syncTagsForNote(normalizedNote, dek, now)
            // 阶段6：旧密码留存到 password_history（密文，AAD 绑定），超上限清理
            val finalNote = if (archiveOld) {
                val archived = insertHistoryLocked(
                    dek, note.id, oldPassword.orEmpty(), now
                )
                val history = PasswordHistoryLogic.capped(priorHistory + archived)
                pruneHistoryForEntryLocked(note.id, history)
                normalizedNote.copy(passwordHistory = history)
            } else {
                normalizedNote
            }
            refreshCategoriesLocked()
            if (!isAsset) refreshAssociationsLocked(dek)

            val updated = _notes.value.toMutableList()
            val idx = updated.indexOfFirst { it.id == finalNote.id }
            if (idx >= 0) updated[idx] = finalNote else updated.add(finalNote)
            _notes.value = updated
            return finalNote
    }

    // ---- 阶段6：密码历史 ----

    private suspend fun loadHistoryLocked(
        dek: ByteArray,
        itemId: Long
    ): List<PasswordHistoryDto> =
        PasswordHistoryLogic.capped(
            vaultDao.getPasswordHistoryForEntry(itemId).mapNotNull { row ->
                runCatching {
                    PasswordHistoryDto(
                        id = row.id,
                        password = VaultCryptoMapper.decryptPasswordHistory(
                            dek, row.id, row.itemId, row.passwordEnc
                        ),
                        changedAt = row.changedAt
                    )
                }.getOrNull()
            }
        )

    /** 插入一条历史（随机行 id 使 AAD 可绑定行ID+条目ID，碰撞重试） */
    private suspend fun insertHistoryLocked(
        dek: ByteArray,
        itemId: Long,
        password: String,
        changedAt: Long
    ): PasswordHistoryDto {
        repeat(3) {
            val candidate = SecureRandom().nextLong() and Long.MAX_VALUE
            if (candidate == 0L) return@repeat
            val inserted = runCatching {
                vaultDao.insertPasswordHistory(
                    PasswordHistoryEntity(
                        id = candidate,
                        itemId = itemId,
                        passwordEnc = VaultCryptoMapper.encryptPasswordHistory(
                            dek, candidate, itemId, password
                        ),
                        changedAt = changedAt
                    )
                )
            }.isSuccess
            if (inserted) {
                return PasswordHistoryDto(
                    id = candidate, password = password, changedAt = changedAt
                )
            }
        }
        error("密码历史保存失败")
    }

    private suspend fun pruneHistoryForEntryLocked(
        itemId: Long,
        kept: List<PasswordHistoryDto>
    ) {
        val keptIds = kept.map { it.id }.toSet()
        for (row in vaultDao.getPasswordHistoryForEntry(itemId)) {
            if (row.id !in keptIds) {
                vaultDao.deletePasswordHistoryById(row.id)
            }
        }
    }

    /**
     * 恢复一条历史密码为当前密码；当前密码自动留存进历史，恢复可逆。
     * @return 是否恢复成功（条目/历史不存在或已是当前密码返回 false）
     */
    suspend fun restorePasswordHistory(itemId: Long, historyId: Long): Boolean =
        mutex.withLock {
            withContext(Dispatchers.IO) {
                checkNotNull(activeDek) { "密码库处于锁定状态" }
                val note = _notes.value.find { it.id == itemId }
                    ?: return@withContext false
                if (note.itemType != LOGIN_ITEM_TYPE) return@withContext false
                val entry = note.passwordHistory.find { it.id == historyId }
                    ?: return@withContext false
                if (entry.password == note.password.orEmpty()) {
                    return@withContext false
                }
                upsertNoteLocked(note.copy(password = entry.password))
                true
            }
        }

    /** 删除单条密码历史 */
    suspend fun deletePasswordHistory(itemId: Long, historyId: Long): Boolean =
        mutex.withLock {
            withContext(Dispatchers.IO) {
                checkNotNull(activeDek) { "密码库处于锁定状态" }
                vaultDao.deletePasswordHistoryById(historyId)
                _notes.value = _notes.value.map { note ->
                    if (note.id == itemId) {
                        note.copy(
                            passwordHistory = note.passwordHistory
                                .filterNot { it.id == historyId }
                        )
                    } else {
                        note
                    }
                }
                true
            }
        }

    /** 清空某条目的全部密码历史 */
    suspend fun clearPasswordHistory(itemId: Long) = mutex.withLock {
        withContext(Dispatchers.IO) {
            checkNotNull(activeDek) { "密码库处于锁定状态" }
            vaultDao.deletePasswordHistoryForEntry(itemId)
            _notes.value = _notes.value.map { note ->
                if (note.id == itemId) note.copy(passwordHistory = emptyList()) else note
            }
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
            val dek = checkNotNull(activeDek) { "密码库处于锁定状态" }
            // 关联与密码历史行随条目 FK 级联删除
            vaultDao.deleteEntryById(id)
            // 阶段4：空分类保留（分类管理显式增删），仅清理孤儿标签
            vaultDao.pruneOrphanTags()
            _notes.value = _notes.value.filterNot { it.id == id }
            refreshCategoriesLocked()
            refreshAssociationsLocked(dek)
        }
    }

    // ---- 阶段7：自动填充关联管理 ----

    /** 解密全部关联行刷新内存列表（认证失败的行跳过） */
    private suspend fun refreshAssociationsLocked(dek: ByteArray) {
        _associations.value = uriDao.getAllUris().mapNotNull { row ->
            runCatching {
                AssociationRecord(
                    uriId = row.uriId,
                    entryId = row.entryId,
                    uri = VaultCryptoMapper.decryptUriValue(row, dek),
                    uriType = row.uriType,
                    isAutoLearned = row.isAutoLearned,
                    lastMatchedAt = row.lastMatchedAt
                )
            }.getOrNull()
        }
    }

    /** 同步 _notes 中条目的 uris 列表与关联内存列表保持一致 */
    private fun syncNoteUrisFromAssociations() {
        val byEntry = _associations.value.groupBy { it.entryId }
        _notes.value = _notes.value.map { note ->
            if (note.itemType == LOGIN_ITEM_TYPE) {
                note.copy(
                    uris = byEntry[note.id].orEmpty().map { it.uri }.distinct()
                )
            } else {
                note
            }
        }
    }

    /**
     * 新增关联（手动）。同一目标可关联多个账号（多账号选择）；
     * 同一账号重复关联同一目标拒绝。返回 null 成功，否则错误文案。
     */
    suspend fun addAssociation(
        entryId: Long,
        rawInput: String,
        forceType: Int? = null
    ): String? = mutex.withLock {
        withContext(Dispatchers.IO) {
            val dek = checkNotNull(activeDek) { "密码库处于锁定状态" }
            val note = _notes.value.find { it.id == entryId }
                ?: return@withContext "账号不存在"
            if (note.itemType != LOGIN_ITEM_TYPE) {
                return@withContext "只有账号密码条目可关联应用/网址"
            }
            when (val result = AssociationLogic.validate(
                rawInput, entryId, _associations.value, forceType = forceType
            )) {
                is AssociationLogic.ValidationResult.Invalid -> result.message
                is AssociationLogic.ValidationResult.Valid -> {
                    uriDao.upsertUriIdempotent(
                        VaultCryptoMapper.toUriEntity(
                            entryId = entryId,
                            normalizedUri = result.normalizedUri,
                            uriType = result.uriType,
                            dekBytes = dek,
                            isAutoLearned = false
                        )
                    )
                    refreshAssociationsLocked(dek)
                    syncNoteUrisFromAssociations()
                    null
                }
            }
        }
    }

    /** 编辑关联：可改目标与所属账号；编辑后转为手动关联 */
    suspend fun updateAssociation(
        uriId: Long,
        entryId: Long,
        rawInput: String,
        forceType: Int? = null
    ): String? = mutex.withLock {
        withContext(Dispatchers.IO) {
            val dek = checkNotNull(activeDek) { "密码库处于锁定状态" }
            val existing = _associations.value.find { it.uriId == uriId }
                ?: return@withContext "关联不存在"
            val note = _notes.value.find { it.id == entryId }
                ?: return@withContext "账号不存在"
            if (note.itemType != LOGIN_ITEM_TYPE) {
                return@withContext "只有账号密码条目可关联应用/网址"
            }
            when (val result = AssociationLogic.validate(
                rawInput, entryId, _associations.value,
                excludeUriId = uriId, forceType = forceType
            )) {
                is AssociationLogic.ValidationResult.Invalid -> result.message
                is AssociationLogic.ValidationResult.Valid -> {
                    if (existing.entryId != entryId ||
                        existing.uri != result.normalizedUri
                    ) {
                        uriDao.deleteByUriId(uriId)
                        uriDao.upsertUriIdempotent(
                            VaultCryptoMapper.toUriEntity(
                                entryId = entryId,
                                normalizedUri = result.normalizedUri,
                                uriType = result.uriType,
                                dekBytes = dek,
                                isAutoLearned = false,
                                nowMs = existing.lastMatchedAt
                                    .takeIf { it > 0L }
                                    ?: System.currentTimeMillis()
                            )
                        )
                    }
                    refreshAssociationsLocked(dek)
                    syncNoteUrisFromAssociations()
                    null
                }
            }
        }
    }

    /** 解除单条关联 */
    suspend fun removeAssociation(uriId: Long) = mutex.withLock {
        withContext(Dispatchers.IO) {
            val dek = checkNotNull(activeDek) { "密码库处于锁定状态" }
            uriDao.deleteByUriId(uriId)
            refreshAssociationsLocked(dek)
            syncNoteUrisFromAssociations()
        }
    }

    /** 批量解除全部自动记忆关联（手动关联不受影响）；返回解除条数 */
    suspend fun clearAutoLearnedAssociations(): Int = mutex.withLock {
        withContext(Dispatchers.IO) {
            val dek = checkNotNull(activeDek) { "密码库处于锁定状态" }
            val count = _associations.value.count { it.isAutoLearned }
            if (count > 0) {
                uriDao.deleteAutoLearnedUris()
                refreshAssociationsLocked(dek)
                syncNoteUrisFromAssociations()
            }
            count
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
                if (note.itemType == LOGIN_ITEM_TYPE) {
                    syncUrisForNote(note, dek, now)
                    syncHistoryForNoteLocked(dek, note)
                }
                syncTagsForNote(note, dek, now)
            }
            // 回填导入分类的 nameEnc 与条目 categoryId
            for (cat in vaultDao.getAllCategories()) {
                val ensured = ensureCategoryLocked(cat.name, cat.colorHex, dek, now)
                vaultDao.reassignEntriesCategory(cat.name, cat.name, ensured.id)
            }
            refreshCategoriesLocked()
            refreshAssociationsLocked(dek)
            // 历史行 id 在同步时可能重新分配，以落盘为准回读
            _notes.value = merged.map { note ->
                if (note.itemType == LOGIN_ITEM_TYPE) {
                    note.copy(passwordHistory = loadHistoryLocked(dek, note.id))
                } else {
                    note
                }
            }
        }
    }

    /**
     * 导入同步密码历史：以合并后的历史集为准全量替换该条目历史行
     * （导入条目的本地行 id 不可信，统一重新分配并重新加密）。
     */
    private suspend fun syncHistoryForNoteLocked(dek: ByteArray, note: PassNoteDto) {
        vaultDao.deletePasswordHistoryForEntry(note.id)
        for (entry in PasswordHistoryLogic.capped(note.passwordHistory)) {
            insertHistoryLocked(dek, note.id, entry.password, entry.changedAt)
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
                    // 阶段6：历史取并集；导入密码覆盖本地时本地旧密码补入历史
                    val overwriteArchive =
                        PasswordHistoryLogic.archiveOnImportOverwrite(
                            localPassword = existing.password,
                            importedPassword = item.password,
                            localUpdatedAt = existing.updatedAt,
                            nowMs = System.currentTimeMillis()
                        )
                    val mergedHistory = PasswordHistoryLogic.merge(
                        existing.passwordHistory,
                        item.passwordHistory +
                            listOfNotNull(overwriteArchive)
                    )
                    merged[idx] = item.copy(
                        uris = combinedUris,
                        passwordHistory = if (item.itemType == LOGIN_ITEM_TYPE) {
                            mergedHistory
                        } else {
                            emptyList()
                        },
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
                            uris = if (item.itemType != LOGIN_ITEM_TYPE) {
                                emptyList()
                            } else {
                                cleanUris
                            },
                            passwordHistory = if (item.itemType == LOGIN_ITEM_TYPE) {
                                PasswordHistoryLogic.capped(item.passwordHistory)
                            } else {
                                emptyList()
                            },
                            // 导入资产/动态密钥统一归入系统分类，不污染密码页分类
                            category = if (item.itemType != LOGIN_ITEM_TYPE) {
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

