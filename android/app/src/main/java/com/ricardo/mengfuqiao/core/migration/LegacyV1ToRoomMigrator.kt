package com.ricardo.mengfuqiao.core.migration

import android.content.Context
import com.ricardo.mengfuqiao.core.crypto.AesGcmCipher
import com.ricardo.mengfuqiao.core.crypto.CryptoJson
import com.ricardo.mengfuqiao.core.crypto.KeyWrapInfoDto
import com.ricardo.mengfuqiao.core.crypto.KeystoreEnvelopeManager
import com.ricardo.mengfuqiao.core.crypto.PassNoteDto
import com.ricardo.mengfuqiao.data.db.LaClaveDatabase
import com.ricardo.mengfuqiao.data.db.VaultCryptoMapper
import com.ricardo.mengfuqiao.data.prefs.AppPreferencesRepo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

sealed interface MigrationOutcome {
    data object AlreadyMigrated : MigrationOutcome
    data class Migrated(val itemCount: Int, val fromVersion: String) : MigrationOutcome
    data object FreshInitialized : MigrationOutcome
}

/**
 * 纯原生三段式原子迁移引擎 (兼容 v1.1.1 / v1.1.1.2 / v1.1.5):
 * 1. 直读 CapacitorStorage + 解密源数据并计算规范 SHA-256
 * 2. 写入 Room 加密表与 DataStore 后，重新解包 DEK 回读解密全库并核对 SHA-256
 * 3. 100% 吻合后才标定完成并擦除旧键；任何失败绝不清理原存储
 *
 * 阶段3 说明：此处旧 KEK 解封/首次生成路径保留——迁移与全新安装时主密码尚不存在，
 * DEK 只能暂存于 DataStore key_wrap。迁移/生成完成后由主应用走 bootstrap：
 * 指纹/锁屏认证 → 强制设置主密码 → 清除 key_wrap 并删除旧 KEK。
 * 主密码就绪后本引擎不再运行（migration done 标记），旧路径随之彻底消除。
 */
object LegacyV1ToRoomMigrator {

    private val migrationMutex = Mutex()

    suspend fun migrateIfNeeded(
        context: Context,
        db: LaClaveDatabase,
        prefsRepo: AppPreferencesRepo
    ): MigrationOutcome = migrationMutex.withLock {
        withContext(Dispatchers.IO) {
            if (prefsRepo.isNativeMigrationDone()) {
                return@withContext MigrationOutcome.AlreadyMigrated
            }

            val source = LegacyCapacitorStorageReader.readVaultSource(context)
            val legacyPrefs = LegacyCapacitorStorageReader.readLegacyPrefs(context)

            var dekBytes: ByteArray? = null
            var verifiedDekBytes: ByteArray? = null

            try {
                val sourceNotes: List<PassNoteDto>
                val keyWrap: KeyWrapInfoDto
                val originLabel: String

                when (source) {
                    is LegacyVaultSource.V2Encrypted -> {
                        val kw = source.vaultData.keyWrap
                        dekBytes = KeystoreEnvelopeManager.unwrapDek(kw.wrappedDek, kw.wrapIv)
                        val plaintext = AesGcmCipher.decrypt(
                            dekBytes,
                            source.vaultData.cipher.ciphertext,
                            source.vaultData.cipher.iv
                        )
                        sourceNotes = CryptoJson.compact.decodeFromString(plaintext)
                        keyWrap = kw
                        originLabel = "v1.1.5_v2"
                    }
                    is LegacyVaultSource.V1Plaintext -> {
                        sourceNotes = source.notes
                        val wrapped = KeystoreEnvelopeManager.generateAndWrapDek()
                        dekBytes = wrapped.dekBytes
                        keyWrap = KeyWrapInfoDto(wrapped.type, wrapped.wrappedDekBase64, wrapped.wrapIvBase64)
                        originLabel = "v1.1.1_v1"
                    }
                    LegacyVaultSource.None -> {
                        sourceNotes = emptyList()
                        val existingWrap = prefsRepo.getKeyWrap()
                        if (existingWrap != null) {
                            prefsRepo.markNativeMigrationDone()
                            return@withContext MigrationOutcome.AlreadyMigrated
                        }
                        val wrapped = KeystoreEnvelopeManager.generateAndWrapDek()
                        dekBytes = wrapped.dekBytes
                        keyWrap = KeyWrapInfoDto(wrapped.type, wrapped.wrappedDekBase64, wrapped.wrapIvBase64)
                        originLabel = "fresh"
                    }
                }

                val activeDek = checkNotNull(dekBytes)
                val sourceHash = VaultCryptoMapper.computeCanonicalNotesSha256(sourceNotes)
                val categories = VaultCryptoMapper.extractCategories(sourceNotes)
                val entities = sourceNotes.map { VaultCryptoMapper.toEntity(it, activeDek) }

                db.vaultDao().replaceAllData(categories, entities)
                prefsRepo.saveKeyWrap(keyWrap)
                prefsRepo.importLegacyPrefs(legacyPrefs)

                // 第二阶段：端到端回读解密校验
                val savedWrap = checkNotNull(prefsRepo.getKeyWrap()) { "迁移回读失败：KeyWrap 丢失" }
                verifiedDekBytes = KeystoreEnvelopeManager.unwrapDek(savedWrap.wrappedDek, savedWrap.wrapIv)
                val persistedEntities = db.vaultDao().getActiveEntries()
                val decryptedNotes = persistedEntities.map { VaultCryptoMapper.toDto(it, verifiedDekBytes) }
                val verifiedHash = VaultCryptoMapper.computeCanonicalNotesSha256(decryptedNotes)

                check(sourceHash == verifiedHash) {
                    "迁移端到端 SHA-256 校验失败！source=$sourceHash verified=$verifiedHash"
                }


                // 第三阶段：100% 校验通过后标定完成并擦除旧明文/CapacitorStorage 键
                prefsRepo.markNativeMigrationDone()
                when (source) {
                    is LegacyVaultSource.V2Encrypted -> prefsRepo.markFirstSetupCompleted()
                    is LegacyVaultSource.V1Plaintext -> prefsRepo.markFirstSetupCompleted()
                    LegacyVaultSource.None -> Unit
                }
                if (source !is LegacyVaultSource.None) {
                    LegacyCapacitorStorageReader.clearMigratedLegacyKeys(context)
                    MigrationOutcome.Migrated(sourceNotes.size, originLabel)
                } else {
                    MigrationOutcome.FreshInitialized
                }
            } finally {
                AesGcmCipher.wipe(dekBytes)
                AesGcmCipher.wipe(verifiedDekBytes)
            }
        }
    }
}

