package com.ricardo.mengfuqiao.data.db.entities

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "categories",
    indices = [Index(value = ["name"], unique = true)]
)
data class CategoryEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val name: String,
    val colorHex: String,
    val sortOrder: Int = 0,
    val updatedAt: Long = 0L,
    /** 分类名密文（v3 双写过渡，v4 去明文 name 列；AAD 绑分类 id） */
    val nameEnc: String? = null
)

@Entity(
    tableName = "vault_entries",
    foreignKeys = [
        ForeignKey(
            entity = CategoryEntity::class,
            parentColumns = ["name"],
            childColumns = ["categoryName"],
            onUpdate = ForeignKey.CASCADE,
            onDelete = ForeignKey.RESTRICT
        )
    ],
    indices = [Index(value = ["categoryName"])]
)
data class VaultEntryEntity(
    @PrimaryKey
    val id: Long,
    val categoryName: String,
    val colorHex: String? = null,
    val titleEnc: String,
    val accountEnc: String,
    val passwordEnc: String? = null,
    val extraEnc: String? = null,
    val iconEnc: String? = null,
    val createdAt: Long = 0L,
    val updatedAt: Long? = null,
    val isDeleted: Boolean = false,
    // ---- v3 统一资产扩展列（阶段1路线B）----
    @ColumnInfo(defaultValue = "'login'")
    val itemType: String = "login",
    /** 非 login 类型的整包加密 JSON 负载（阶段5/6 启用） */
    val payloadEnc: String? = null,
    @ColumnInfo(defaultValue = "1")
    val schemaVersion: Int = 1,
    @ColumnInfo(defaultValue = "0")
    val isFavorite: Boolean = false,
    @ColumnInfo(defaultValue = "0")
    val lastUsedAt: Long = 0L,
    val groupId: String? = null,
    val categoryId: Long? = null
)

/**
 * 阶段4 标签（v4 新增）：标签名只存密文 nameEnc（v2 格式，AAD 绑标签 id，
 * 参照 categories.nameEnc 做法），明文仅在解锁态内存中出现。
 * 因密文带随机 IV 无法建明文唯一索引，去重在解锁态内存按解密名完成。
 */
@Entity(tableName = "tags")
data class TagEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    /** 标签名密文；新建行先以空串占位取得自增 id 后立即回填（同一事务内） */
    val nameEnc: String,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L
)

/** 阶段4 条目-标签多对多关联（v4 新增）；条目/标签删除时级联清理 */
@Entity(
    tableName = "entry_tags",
    primaryKeys = ["entryId", "tagId"],
    foreignKeys = [
        ForeignKey(
            entity = VaultEntryEntity::class,
            parentColumns = ["id"],
            childColumns = ["entryId"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = TagEntity::class,
            parentColumns = ["id"],
            childColumns = ["tagId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["entryId"]), Index(value = ["tagId"])]
)
data class EntryTagEntity(
    val entryId: Long,
    val tagId: Long
)

/**
 * 保险库元数据（单行，id 固定 1）：被包裹的 DEK，不含任何明文秘密。
 * wrappedDekByDevice 为 v2 设备密钥包裹（值带 "v2:" 前缀，指纹/锁屏密码
 * CryptoObject 解封）；kdf 相关字段、masterSalt、wrappedDekByMaster 等为旧主密码包裹
 * 遗留字段，仅存量过渡期存在，过渡成功后置空（保留列避免数据库迁移）。
 */
@Entity(tableName = "vault_meta")
data class VaultMetaEntity(
    @PrimaryKey
    val id: Int = 1,
    val vaultVersion: Int = 3,
    val kdfAlgorithm: String? = null,
    val kdfParamsJson: String? = null,
    val masterSalt: String? = null,
    val wrappedDekByMaster: String? = null,
    val wrappedDekByMasterIv: String? = null,
    val wrappedDekByDevice: String? = null,
    val wrappedDekByDeviceIv: String? = null,
    val dekVersion: Int = 1,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L
)

/**
 * 阶段6 密码历史（v5 新增，阶段1预留设计）：改密码时旧密码加密留存。
 * passwordEnc 为 AES-256-GCM 密文（v2 格式，AAD 绑历史行ID+条目ID）；
 * 条目删除时级联清理。changedAt 为该密码被替换的时间。
 */
@Entity(
    tableName = "password_history",
    foreignKeys = [
        ForeignKey(
            entity = VaultEntryEntity::class,
            parentColumns = ["id"],
            childColumns = ["itemId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["itemId"])]
)
data class PasswordHistoryEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val itemId: Long,
    val passwordEnc: String,
    val changedAt: Long
)

/**
 * 阶段9 安全事件（v6 新增）：只记录事件类型、非敏感计数 detail 与时间，
 * 绝不记录密码/TOTP 密钥/验证码/卡号/证件号/密钥材料/解密记录内容。
 * detail 写入前经 SecurityEventSanitizer 过滤；仅保留最近 500 条。
 */
@Entity(
    tableName = "security_events",
    indices = [Index(value = ["createdAt"])]
)
data class SecurityEventEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val type: String,
    val detail: String = "",
    val createdAt: Long
)
