package com.ricardo.mengfuqiao

import androidx.sqlite.db.SupportSQLiteDatabase
import com.ricardo.mengfuqiao.core.crypto.CryptoJson
import com.ricardo.mengfuqiao.core.crypto.PassNoteDto
import com.ricardo.mengfuqiao.data.db.LaClaveDatabase
import com.ricardo.mengfuqiao.data.db.VaultCryptoMapper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy
import java.security.SecureRandom

/**
 * 阶段2真实迁移测试：直接执行 MIGRATION_2_3 并断言其 SQL 语义
 * （纯加表加列、不触碰 *Enc 列、categories 重建回填 categoryId），
 * 并保留阶段1规格的不变量断言（密文逐字保留、数量+哈希校验、图标存活）。
 * 真机 SQLite 执行由 androidTest 覆盖（见 VaultMigrationInstrumentedTest）。
 */
class VaultMigrationTest {

    private val dek: ByteArray = ByteArray(32).also { SecureRandom().nextBytes(it) }

    private fun note(id: Long, title: String = "示例$id", category: String = "社交") = PassNoteDto(
        id = id,
        title = title,
        category = category,
        color = "#10A37F",
        account = "user$id@example.com",
        password = "secret-$id",
        extra = "备注$id",
        updatedAt = 1_700_000_000_000L + id
    )

    @Test
    fun migration2to3_sqlIsAdditiveAndNeverTouchesCiphertextColumns() {
        val statements = mutableListOf<String>()
        val fakeDb = Proxy.newProxyInstance(
            javaClass.classLoader,
            arrayOf(SupportSQLiteDatabase::class.java)
        ) { _, method, args ->
            if (method.name == "execSQL" && args?.firstOrNull() is String) {
                statements += args[0] as String
            }
            when (method.returnType) {
                java.lang.Boolean.TYPE -> false
                Integer.TYPE -> 0
                java.lang.Long.TYPE -> 0L
                else -> null
            }
        } as SupportSQLiteDatabase

        LaClaveDatabase.MIGRATION_2_3.migrate(fakeDb)

        val all = statements.joinToString("\n")
        assertTrue(all.contains("CREATE TABLE IF NOT EXISTS `vault_meta`"))
        assertTrue(all.contains("ADD COLUMN itemType"))
        assertTrue(all.contains("ADD COLUMN payloadEnc"))
        assertTrue(all.contains("ADD COLUMN categoryId"))
        assertTrue(all.contains("categories_new"))
        assertTrue(all.contains("UPDATE vault_entries SET categoryId"))
        // 2→3 迁移绝不改写任何密文列、不删条目/passkey 表（关联表 v8 才删）
        assertFalse(all.contains("titleEnc"))
        assertFalse(all.contains("passwordEnc"))
        assertFalse(all.contains("DROP TABLE vault_entries"))
        assertFalse(all.contains("vault_entry_uris"))
        assertFalse(all.contains("passkey"))
    }

    @Test
    fun oldDataReadable_afterMigrationDefaultsAndAadUpgrade() {
        val notes = listOf(note(1), note(2, title = "谷歌", category = "工作"))
        // 存量旧格式实体（无 AAD 前缀）模拟 v2 数据
        val legacyEntities = notes.map { n ->
            val e = VaultCryptoMapper.toEntity(n, dek, createdAtFallback = 42L)
            e.copy(
                titleEnc = VaultCryptoMapper.encryptField(dek, n.title),
                accountEnc = VaultCryptoMapper.encryptField(dek, n.account),
                passwordEnc = VaultCryptoMapper.encryptField(dek, n.password!!),
                extraEnc = VaultCryptoMapper.encryptField(dek, n.extra!!),
                iconEnc = null
            )
        }
        // 旧数据可读
        val restored = legacyEntities.map { VaultCryptoMapper.toDto(it, dek) }
        assertEquals(
            VaultCryptoMapper.computeCanonicalNotesSha256(notes),
            VaultCryptoMapper.computeCanonicalNotesSha256(restored)
        )
        // 渐进重加密为 v2 后仍可读且明文一致
        val upgraded = legacyEntities.map { e ->
            assertTrue(VaultCryptoMapper.needsAadUpgrade(e))
            VaultCryptoMapper.toEntity(
                VaultCryptoMapper.toDto(e, dek), dek, existing = e
            )
        }
        upgraded.forEach { assertFalse(VaultCryptoMapper.needsAadUpgrade(it)) }
        assertEquals(
            VaultCryptoMapper.computeCanonicalNotesSha256(notes),
            VaultCryptoMapper.computeCanonicalNotesSha256(
                upgraded.map { VaultCryptoMapper.toDto(it, dek) }
            )
        )
    }

    @Test
    fun customIcon_survives() {
        val iconB64 = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg=="
        val n = note(7, title = "币安").copy(iconBase64 = iconB64)
        val entity = VaultCryptoMapper.toEntity(n, dek, createdAtFallback = 7L)
        assertEquals(iconB64, VaultCryptoMapper.toDto(entity, dek).iconBase64)
    }

    @Test
    fun migration7to8_onlyDropsAssociationTable() {
        val statements = mutableListOf<String>()
        val fakeDb = Proxy.newProxyInstance(
            javaClass.classLoader,
            arrayOf(SupportSQLiteDatabase::class.java)
        ) { _, method, args ->
            if (method.name == "execSQL" && args?.firstOrNull() is String) {
                statements += args[0] as String
            }
            when (method.returnType) {
                java.lang.Boolean.TYPE -> false
                Integer.TYPE -> 0
                java.lang.Long.TYPE -> 0L
                else -> null
            }
        } as SupportSQLiteDatabase

        LaClaveDatabase.MIGRATION_7_8.migrate(fakeDb)

        // v8 只删自动填充关联表，不触碰条目等其他表与任何密文列
        assertEquals(
            listOf("DROP TABLE IF EXISTS `vault_entry_uris`"),
            statements
        )
    }

    @Test
    fun oldBackupJsonWithUris_decodesWithoutCrash() {
        // 旧备份条目含 uris（已删除的自动填充关联）：解析忽略该字段，
        // 其余字段照常恢复（CryptoJson ignoreUnknownKeys）
        val json = """[{"id":1,"title":"旧站","category":"社交","account":"u@example.com","password":"Old!Pass#2026","uris":["https://example.com","androidapp://com.example.app"]}]"""
        val notes = CryptoJson.compact.decodeFromString<List<PassNoteDto>>(json)
        assertEquals(1, notes.size)
        assertEquals("旧站", notes[0].title)
        assertEquals("u@example.com", notes[0].account)
    }
}
