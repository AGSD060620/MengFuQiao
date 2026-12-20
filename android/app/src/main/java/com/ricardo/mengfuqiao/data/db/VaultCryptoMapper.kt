package com.ricardo.mengfuqiao.data.db

import com.ricardo.mengfuqiao.core.crypto.AesGcmCipher
import com.ricardo.mengfuqiao.core.crypto.CryptoJson
import com.ricardo.mengfuqiao.core.crypto.PassNoteDto
import com.ricardo.mengfuqiao.data.db.entities.CategoryEntity
import com.ricardo.mengfuqiao.data.db.entities.VaultEntryEntity
import com.ricardo.mengfuqiao.data.vault.VibrantColors
import kotlinx.serialization.encodeToString

/**
 * Room 实体与 PassNoteDto 之间的字段级 AES-256-GCM 加解密映射器
 * 每列独立生成 12 字节随机 IV。
 * 密文格式版本化（阶段2）：新写入为 "v2:$ivBase64:$ciphertextBase64" 且绑 AAD
 * （记录ID|类型|schemaVersion|字段名）；存量 "iv:ct" 旧格式兼容读取，
 * 解锁后由 VaultRepository 渐进重加密为 v2（逐条原子、中断可续）。
 */
object VaultCryptoMapper {

    const val FIELD_FORMAT_V2_PREFIX = "v2:"

    /** AAD 构造：记录ID|类型|schemaVersion|字段名（任务书：记录ID/类型/版本作认证附加数据） */
    fun fieldAad(recordId: Long, itemType: String, schemaVersion: Int, fieldName: String): ByteArray =
        "$recordId|$itemType|$schemaVersion|$fieldName".toByteArray(Charsets.UTF_8)

    fun isV2Field(packed: String?): Boolean = packed?.startsWith(FIELD_FORMAT_V2_PREFIX) == true

    fun encryptField(dekBytes: ByteArray, value: String, aad: ByteArray): String {
        val payload = AesGcmCipher.encrypt(dekBytes, value, aad)
        return "$FIELD_FORMAT_V2_PREFIX${payload.iv}:${payload.ciphertext}"
    }

    /** 无 AAD 上下文的旧入口：仅供存量旧格式兼容场景，新代码应传 AAD */
    fun encryptField(dekBytes: ByteArray, value: String): String {
        val payload = AesGcmCipher.encrypt(dekBytes, value)
        return "${payload.iv}:${payload.ciphertext}"
    }

    fun decryptField(dekBytes: ByteArray, packed: String, aad: ByteArray? = null): String {
        if (packed.startsWith(FIELD_FORMAT_V2_PREFIX)) {
            require(aad != null) { "v2 密文字段缺少 AAD 上下文" }
            val body = packed.removePrefix(FIELD_FORMAT_V2_PREFIX)
            val sep = body.indexOf(':')
            require(sep > 0 && sep < body.lastIndex) { "密文字段格式损坏" }
            return AesGcmCipher.decrypt(
                dekBytes, body.substring(sep + 1), body.substring(0, sep), aad
            )
        }
        val sep = packed.indexOf(':')
        require(sep > 0 && sep < packed.lastIndex) { "密文字段格式损坏" }
        val iv = packed.substring(0, sep)
        val ciphertext = packed.substring(sep + 1)
        return AesGcmCipher.decrypt(dekBytes, ciphertext, iv)
    }

    fun toEntity(
        note: PassNoteDto,
        dekBytes: ByteArray,
        createdAtFallback: Long = System.currentTimeMillis(),
        existing: VaultEntryEntity? = null
    ): VaultEntryEntity {
        // 阶段5：类型以 DTO 为准；但旧备份（无 itemType，默认 login）同 id 覆盖
        // 本地资产时保留本地类型与 payload，绝不把资产降级成空账号条目。
        val keepExistingAsset = existing != null &&
            existing.itemType != "login" && note.itemType == "login"
        val itemType = if (keepExistingAsset) existing!!.itemType else note.itemType
        val schemaVersion = if (keepExistingAsset) {
            existing!!.schemaVersion
        } else {
            note.schemaVersion.coerceAtLeast(1)
        }
        val isAsset = itemType != "login"
        fun aad(field: String) = fieldAad(note.id, itemType, schemaVersion, field)
        return VaultEntryEntity(
            id = note.id,
            categoryName = note.category.ifBlank { "未分类" },
            colorHex = note.color,
            titleEnc = encryptField(dekBytes, note.title, aad("titleEnc")),
            accountEnc = encryptField(
                dekBytes, if (isAsset) "" else note.account, aad("accountEnc")
            ),
            passwordEnc = if (isAsset) null else note.password?.let {
                encryptField(dekBytes, it, aad("passwordEnc"))
            },
            extraEnc = if (isAsset) null else note.extra?.let {
                encryptField(dekBytes, it, aad("extraEnc"))
            },
            // 自定义图标图片优先；无自定义时把稳定图标编号加密存入同一列，
            // 不新增明文列、不泄露品牌信息，备份 DTO 则直接带 iconId
            // 资产（totp 等）顶层图标同样落盘：此前资产 iconEnc 写 null，
            // 回读后 iconId/iconBase64 丢失，Stratum 合并导入的规范哈希
            // 校验必然不一致而回滚（v2.1.0 真机问题）。
            iconEnc = if (keepExistingAsset) {
                existing!!.iconEnc
            } else {
                (note.iconBase64
                    ?: note.iconId?.let { "mfq-icon-id:$it" })?.let {
                    encryptField(dekBytes, it, aad("iconEnc"))
                }
            },
            createdAt = existing?.createdAt
                ?: note.createdAt.takeIf { it > 0L }
                ?: createdAtFallback,
            updatedAt = note.updatedAt,
            isDeleted = false,
            itemType = itemType,
            // 资产整包 payload 加密，AAD 绑记录ID/类型/schemaVersion/字段名
            payloadEnc = when {
                !isAsset -> null
                keepExistingAsset -> existing!!.payloadEnc
                else -> encryptField(
                    dekBytes, note.payloadJson ?: "{\"fields\":[]}", aad("payloadEnc")
                )
            },
            schemaVersion = schemaVersion,
            isFavorite = note.isFavorite,
            lastUsedAt = maxOf(note.lastUsedAt, existing?.lastUsedAt ?: 0L),
            groupId = if (isAsset) null else note.groupId ?: existing?.groupId,
            categoryId = existing?.categoryId
        )
    }

    /** 该条目是否仍有旧格式（无 AAD）密文字段待渐进重加密 */
    fun needsAadUpgrade(entity: VaultEntryEntity): Boolean =
        listOf(
            entity.titleEnc, entity.accountEnc, entity.passwordEnc,
            entity.extraEnc, entity.iconEnc, entity.payloadEnc
        ).any { it != null && !isV2Field(it) }

    private fun aadOf(entity: VaultEntryEntity, field: String): ByteArray =
        fieldAad(entity.id, entity.itemType, entity.schemaVersion, field)

    fun toDto(entity: VaultEntryEntity, dekBytes: ByteArray): PassNoteDto {
        return PassNoteDto(
            id = entity.id,
            title = decryptField(dekBytes, entity.titleEnc, aadOf(entity, "titleEnc")),
            category = entity.categoryName,
            color = entity.colorHex,
            account = decryptField(dekBytes, entity.accountEnc, aadOf(entity, "accountEnc")),
            password = entity.passwordEnc?.let { decryptField(dekBytes, it, aadOf(entity, "passwordEnc")) },
            extra = entity.extraEnc?.let { decryptField(dekBytes, it, aadOf(entity, "extraEnc")) },
            iconBase64 = entity.iconEnc?.let {
                decryptField(dekBytes, it, aadOf(entity, "iconEnc"))
            }?.takeUnless { it.startsWith("mfq-icon-id:") },
            iconId = entity.iconEnc?.let {
                decryptField(dekBytes, it, aadOf(entity, "iconEnc"))
            }?.removePrefix("mfq-icon-id:")?.toIntOrNull(),
            updatedAt = entity.updatedAt,
            isFavorite = entity.isFavorite,
            lastUsedAt = entity.lastUsedAt,
            createdAt = entity.createdAt,
            groupId = entity.groupId,
            itemType = entity.itemType,
            payloadJson = entity.payloadEnc?.let {
                decryptField(dekBytes, it, aadOf(entity, "payloadEnc"))
            },
            schemaVersion = entity.schemaVersion
        )
    }

    /** 阶段4 标签名密文（v2 格式，AAD 绑标签 id，参照 category nameEnc） */
    fun encryptTagName(dekBytes: ByteArray, tagId: Long, name: String): String =
        encryptField(dekBytes, name, fieldAad(tagId, "tag", 1, "nameEnc"))

    fun decryptTagName(dekBytes: ByteArray, tagId: Long, nameEnc: String): String =
        decryptField(dekBytes, nameEnc, fieldAad(tagId, "tag", 1, "nameEnc"))

    /**
     * 阶段6 密码历史密文（v2 格式，AAD 绑历史行ID+条目ID：
     * 历史行被挪到其他条目或互换时认证失败，拒绝解密）。
     */
    fun passwordHistoryAad(historyId: Long, itemId: Long): ByteArray =
        "$historyId|$itemId|password_history|1|passwordEnc".toByteArray(Charsets.UTF_8)

    fun encryptPasswordHistory(
        dekBytes: ByteArray,
        historyId: Long,
        itemId: Long,
        password: String
    ): String = encryptField(dekBytes, password, passwordHistoryAad(historyId, itemId))

    fun decryptPasswordHistory(
        dekBytes: ByteArray,
        historyId: Long,
        itemId: Long,
        passwordEnc: String
    ): String = decryptField(dekBytes, passwordEnc, passwordHistoryAad(historyId, itemId))

    fun extractCategories(notes: List<PassNoteDto>, nowMs: Long = System.currentTimeMillis()): List<CategoryEntity> {
        val map = linkedMapOf<String, String>()
        for (note in notes) {
            val cat = note.category.ifBlank { "未分类" }
            if (!map.containsKey(cat)) {
                map[cat] = note.color ?: VibrantColors.PALETTE[0]
            }
        }
        return map.entries.mapIndexed { idx, (name, color) ->
            CategoryEntity(name = name, colorHex = color, sortOrder = idx, updatedAt = nowMs)
        }
    }

    fun computeCanonicalNotesSha256(notes: List<PassNoteDto>): String {
        val sorted = notes
            .map {
                it.copy(
                    category = it.category.ifBlank { "未分类" },
                    // 与落盘映射对齐的归一化：资产的 account/password/extra/
                    // groupId 不落盘（内容在 payload），payload 为空时落盘
                    // 默认值，schemaVersion 至少为 1；否则导入前哈希与
                    // 回读哈希不一致，恢复校验误报回滚。
                    account = if (it.itemType == "login") it.account else "",
                    password = if (it.itemType == "login") it.password else null,
                    extra = if (it.itemType == "login") it.extra else null,
                    groupId = if (it.itemType == "login") it.groupId else null,
                    payloadJson = if (it.itemType == "login") {
                        null
                    } else {
                        it.payloadJson ?: "{\"fields\":[]}"
                    },
                    schemaVersion = it.schemaVersion.coerceAtLeast(1),
                    // 规范哈希只校验内容一致性：归一化收藏/最近使用/创建时间等易变元数据
                    isFavorite = false,
                    lastUsedAt = 0L,
                    createdAt = 0L,
                    tags = it.tags.map { t -> t.trim() }.filter { t -> t.isNotEmpty() }
                        .distinctBy { t -> t.lowercase() }.sorted(),
                    // 历史行 id 为本地分配，规范哈希只校验密码与变更时间
                    passwordHistory = (if (it.itemType == "login") {
                        it.passwordHistory
                    } else {
                        emptyList()
                    })
                        .map { h -> h.copy(id = 0L) }
                        .sortedWith(
                            compareByDescending<com.ricardo.mengfuqiao.core.crypto.PasswordHistoryDto> {
                                h -> h.changedAt
                            }.thenBy { h -> h.password }
                        )
                        .take(20)
                        .sortedWith(
                            compareByDescending<com.ricardo.mengfuqiao.core.crypto.PasswordHistoryDto> {
                                h -> h.changedAt
                            }.thenBy { h -> h.password }
                        )
                )
            }
            .sortedBy { it.id }
        return AesGcmCipher.computeSha256Hex(CryptoJson.compact.encodeToString(sorted))
    }
}
