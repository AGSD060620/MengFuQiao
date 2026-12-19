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
    val updatedAt: Long? = null,
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val uris: List<String> = emptyList()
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
    val salt: String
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
    val checksum: String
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

