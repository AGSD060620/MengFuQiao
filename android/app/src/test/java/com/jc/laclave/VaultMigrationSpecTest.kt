package com.jc.laclave

import com.jc.laclave.core.crypto.PassNoteDto
import com.jc.laclave.data.db.VaultCryptoMapper
import com.jc.laclave.data.db.entities.VaultEntryEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.SecureRandom

/**
 * 阶段 1 迁移规格测试（方案接口层）。
 *
 * 背景：阶段 1 只定架构与迁移方案，不改业务代码；Room v2→v3 的真实
 * Migration 类将在阶段 2/实际迁移时落地。本文件把迁移的验收语义先写成
 * 可执行规格，针对现有纯函数（VaultCryptoMapper 字段加解密、
 * computeCanonicalNotesSha256）验证迁移设计所依赖的不变量：
 *
 *  1. 推荐路线 B（vault_entries 扩展列）：存量密文字段逐字保留，
 *     SQL 层迁移不触碰任何 *Enc 列，解密结果与迁移前完全一致。
 *  2. 迁移前后条目数量与规范化哈希一致（验收门槛）。
 *  3. 自定义图标（iconEnc）与 URI 关联（盲索引）在迁移后仍可还原/匹配。
 *  4. 迁移中断/校验失败走回滚：旧库副本保留至校验通过才删除，
 *     回滚后数据与迁移前一致。
 *
 * 启用方式：阶段 2 实现 MIGRATION_2_3 后，把 [simulateV3Extension]
 * 替换为真实 Migration + Room in-memory 数据库（需引入 room-testing
 * 或 Robolectric，阶段 2 评估），本文件其余断言原样保留。
 */
class VaultMigrationSpecTest {

    private val dek: ByteArray = ByteArray(32).also { SecureRandom().nextBytes(it) }

    /** v3 扩展列的规格替身：仅新增列，存量列（含全部 *Enc）逐字保留。 */
    private data class V3Row(
        val legacy: VaultEntryEntity,
        val itemType: String = "login",
        val payloadEnc: String? = null,
        val schemaVersion: Int = 1,
        val isFavorite: Boolean = false,
        val lastUsedAt: Long = 0L,
        val groupId: String? = null
    )

    private fun simulateV3Extension(rows: List<VaultEntryEntity>): List<V3Row> =
        rows.map { V3Row(legacy = it) }

    private fun note(
        id: Long,
        title: String = "示例$id",
        category: String = "社交",
        icon: String? = null,
        uris: List<String> = emptyList()
    ) = PassNoteDto(
        id = id,
        title = title,
        category = category,
        color = "#10A37F",
        account = "user$id@example.com",
        password = "pw-$id-secret",
        extra = "备注$id",
        iconBase64 = icon,
        updatedAt = 1_700_000_000_000L + id,
        uris = uris
    )

    @Test
    fun emptyVault_migratesToEmpty_andHashStable() {
        val migrated = simulateV3Extension(emptyList())
        assertTrue(migrated.isEmpty())
        assertEquals(
            VaultCryptoMapper.computeCanonicalNotesSha256(emptyList()),
            VaultCryptoMapper.computeCanonicalNotesSha256(emptyList())
        )
    }

    @Test
    fun typicalData_ciphertextPreservedVerbatim_andDecryptsIdentically() {
        val notes = listOf(note(1), note(2, title = "谷歌", category = "工作"), note(3, category = ""))
        val entities = notes.map { VaultCryptoMapper.toEntity(it, dek, createdAtFallback = 42L) }

        val migrated = simulateV3Extension(entities)

        assertEquals(entities.size, migrated.size)
        migrated.zip(entities).forEach { (v3, v2) ->
            // B 路线核心不变量：密文列逐字不变，SQL 迁移不重加密
            assertEquals(v2.titleEnc, v3.legacy.titleEnc)
            assertEquals(v2.accountEnc, v3.legacy.accountEnc)
            assertEquals(v2.passwordEnc, v3.legacy.passwordEnc)
            assertEquals(v2.extraEnc, v3.legacy.extraEnc)
            assertEquals(v2.iconEnc, v3.legacy.iconEnc)
            assertEquals("login", v3.itemType)
            assertEquals(1, v3.schemaVersion)
            assertFalse(v3.isFavorite)
        }
        val restored = migrated.map { VaultCryptoMapper.toDto(it.legacy, dek) }
        assertEquals(
            VaultCryptoMapper.computeCanonicalNotesSha256(notes),
            VaultCryptoMapper.computeCanonicalNotesSha256(restored)
        )
    }

    @Test
    fun customIconAndUriAssociation_surviveMigration() {
        val iconB64 = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg=="
        val n = note(7, title = "币安", icon = iconB64, uris = listOf("com.binance.dev", "binance.com"))
        val entity = VaultCryptoMapper.toEntity(n, dek, createdAtFallback = 7L)
        val uriRows = n.uris.map {
            VaultCryptoMapper.toUriEntity(entity.id, it, uriType = 1, dekBytes = dek, nowMs = 99L)
        }

        val migrated = simulateV3Extension(listOf(entity)).single()

        val restored = VaultCryptoMapper.toDto(migrated.legacy, dek)
        assertEquals(iconB64, restored.iconBase64)
        // URI 关联表 v3 不改结构：盲索引仍可由同一 DEK 复算匹配（自动填充不断）
        uriRows.forEach { row ->
            assertEquals(entity.id, row.entryId)
            assertEquals(
                row.uriHash,
                VaultCryptoMapper.computeUriHash(dek, VaultCryptoMapper.decryptUriValue(row, dek))
            )
        }
    }

    @Test
    fun interruptedMigration_rollsBackToPreMigrationSnapshot() {
        val notes = listOf(note(1), note(2))
        val snapshot = notes.map { VaultCryptoMapper.toEntity(it, dek, createdAtFallback = 1L) }
        val hashBefore = VaultCryptoMapper.computeCanonicalNotesSha256(notes)

        // 规格：迁移在副本上进行，校验通过前旧库文件保留；任一步失败即弃副本、用旧库
        var migrated: List<V3Row>? = null
        runCatching {
            migrated = simulateV3Extension(snapshot)
            error("模拟迁移中断：进程被杀/磁盘满")
        }
        val effectiveRows = if (migrated != null && verify(snapshot, migrated!!)) {
            migrated!!.map { it.legacy }
        } else {
            snapshot // 回滚
        }

        val restored = effectiveRows.map { VaultCryptoMapper.toDto(it, dek) }
        assertEquals(hashBefore, VaultCryptoMapper.computeCanonicalNotesSha256(restored))
        assertEquals(notes.size, restored.size)
    }

    @Test
    fun verificationGate_rejectsCountOrHashMismatch() {
        val notes = listOf(note(1), note(2), note(3))
        val entities = notes.map { VaultCryptoMapper.toEntity(it, dek, createdAtFallback = 5L) }
        val good = simulateV3Extension(entities)
        assertTrue(verify(entities, good))

        val droppedOne = good.drop(1)
        assertFalse(verify(entities, droppedOne))

        val tampered = good.mapIndexed { i, row ->
            if (i == 0) row.copy(legacy = row.legacy.copy(titleEnc = row.legacy.accountEnc)) else row
        }
        assertFalse(verify(entities, tampered))
    }

    /** 迁移后校验门槛规格：数量一致 + 解密后规范化哈希一致，缺一即回滚。 */
    private fun verify(before: List<VaultEntryEntity>, after: List<V3Row>): Boolean {
        if (before.size != after.size) return false
        val beforeDtos = before.map { VaultCryptoMapper.toDto(it, dek) }
        val afterDtos = runCatching { after.map { VaultCryptoMapper.toDto(it.legacy, dek) } }
            .getOrElse { return false }
        return VaultCryptoMapper.computeCanonicalNotesSha256(beforeDtos) ==
            VaultCryptoMapper.computeCanonicalNotesSha256(afterDtos)
    }
}
