package com.ricardo.mengfuqiao.core.crypto

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * 全局共享 JSON 序列化器：容错历史未知字段，并始终输出默认值以保持 V2 契约完整
 */
object CryptoJson {
    val compact: Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    val pretty: Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }
}

@Serializable
data class PassNoteDto(
    val id: Long,
    val title: String,
    val category: String,
    val color: String? = null,
    val account: String,
    val password: String? = null,
    val extra: String? = null,
    /** 用户导入的自定义图标图片（Base64），为空时按标题匹配内置图标库 */
    val iconBase64: String? = null,
    /** 稳定品牌图标编号（BrandIcons.id）；备份一并保存，导入按编号恢复图标 */
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val iconId: Int? = null,
    val updatedAt: Long? = null,
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val uris: List<String> = emptyList(),
    // ---- 阶段4 第一页核心功能（旧备份无此字段时取默认值，兼容导入）----
    /** 收藏标记（vault_entries.isFavorite 明文列，仅为使用痕迹元数据） */
    val isFavorite: Boolean = false,
    /** 最近使用时间（复制/查看密码时更新，vault_entries.lastUsedAt） */
    val lastUsedAt: Long = 0L,
    /** 创建时间（vault_entries.createdAt，排序用；0 表示未知） */
    val createdAt: Long = 0L,
    /** 标签明文仅存在于解锁态内存与加密备份内；落盘为 tags.nameEnc 密文 */
    val tags: List<String> = emptyList(),
    /** 多账号分组标识（vault_entries.groupId，可空；同标题亦可分组展示） */
    val groupId: String? = null,
    // ---- 阶段5 扩展数字资产（旧备份无此字段时取默认值，兼容导入）----
    /** 条目类型：login 或 bank_card/identity/secure_note/wifi/license/custom/totp */
    val itemType: String = "login",
    /**
     * 非 login 类型的整包字段 JSON 明文。仅存在于解锁态内存与加密备份容器内；
     * 落盘时由 VaultCryptoMapper 加密进 vault_entries.payloadEnc（AAD 绑定）。
     */
    val payloadJson: String? = null,
    /** payload 结构版本（vault_entries.schemaVersion） */
    val schemaVersion: Int = 1,
    // ---- 阶段6 密码历史（旧备份无此字段时取默认值，兼容导入）----
    /**
     * 历史密码明文仅存在于解锁态内存与加密备份容器内；落盘为
     * password_history.passwordEnc 密文（AAD 绑定）。为空时不写入备份 JSON。
     */
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val passwordHistory: List<PasswordHistoryDto> = emptyList()
)

/** 阶段6 单条密码历史（id 为本地 password_history 行 id，导入时可重新分配） */
@Serializable
data class PasswordHistoryDto(
    val id: Long = 0L,
    val password: String,
    val changedAt: Long
)

@Serializable
data class KeyWrapInfoDto(
    val type: String,
    val wrappedDek: String,
    val wrapIv: String
)

@Serializable
data class VaultCipherInfoDto(
    val algorithm: String = "AES-256-GCM",
    val iv: String,
    val tagLength: Int = 128,
    val ciphertext: String
)

@Serializable
data class VaultMetaInfoDto(
    val updatedAt: Long,
    val itemCount: Int,
    val schemaVersion: Int = 2
)

@Serializable
data class VaultV2DataDto(
    val magic: String,
    val version: Int,
    val keyWrap: KeyWrapInfoDto,
    val cipher: VaultCipherInfoDto,
    val meta: VaultMetaInfoDto
)

@Serializable
data class BackupKdfDto(
    val algorithm: String = "PBKDF2",
    val hash: String = "SHA-256",
    val iterations: Int = 600_000,
    val salt: String,
    // ---- 阶段8 备份 v3 Argon2id（旧 PBKDF2 备份无此字段，取 0 兼容读取）----
    /** Argon2id 内存参数（KiB）；PBKDF2 时为 0 且不写入 JSON */
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val memoryKiB: Int = 0,
    /** Argon2id 并行度；PBKDF2 时为 0 且不写入 JSON */
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val parallelism: Int = 0
)

@Serializable
data class BackupCryptoDto(
    val algorithm: String = "AES-256-GCM",
    val iv: String,
    val tagLength: Int = 128
)

@Serializable
data class BackupV2PackageDto(
    val format: String = "laclave_vault_backup",
    val version: Int = 2,
    val createdAt: Long,
    val kdf: BackupKdfDto,
    val crypto: BackupCryptoDto,
    val ciphertext: String,
    val checksum: String,
    // ---- 阶段8 恢复预检条目数预览（v3 写入并以 AAD 绑定包头，篡改即认证失败；
    // 旧 v2 备份无此字段为 null，预检时显示「未知，解密后确认」）----
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val itemCount: Int? = null,
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val loginCount: Int? = null,
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val assetCount: Int? = null,
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val totpCount: Int? = null
)

data class BackupImportResult(
    val notes: List<PassNoteDto>,
    val version: Int
)

data class LegacyPrefsSnapshot(
    val themeMode: String = "light",
    val fontSizeMode: String = "standard",
    val allowPasswordCopy: Boolean = false,
    val allowScreenshot: Boolean = false
)

