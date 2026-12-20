package com.ricardo.mengfuqiao

import android.database.sqlite.SQLiteDatabase
import androidx.sqlite.db.framework.FrameworkSQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.room.Room
import com.ricardo.mengfuqiao.core.crypto.PassNoteDto
import com.ricardo.mengfuqiao.data.backup.RestoreMode
import com.ricardo.mengfuqiao.data.db.LaClaveDatabase
import com.ricardo.mengfuqiao.data.vault.VaultRepository
import kotlinx.coroutines.runBlocking
import java.security.SecureRandom
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * 真机/模拟器迁移测试：构造 v2 库（含存量密文行）→ 执行 MIGRATION_2_3 →
 * 断言密文逐字保留、vault_meta 建表、categoryId 回填。
 * 运行：./gradlew connectedDebugAndroidTest（CI 当前仅 assembleDebug，未自动运行）
 */
@RunWith(AndroidJUnit4::class)
class VaultMigrationInstrumentedTest {

    @Test
    fun migrate2to3_preservesCiphertextAndBackfillsCategoryId() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File(context.cacheDir, "migration-test.db")
        file.delete()
        val raw = SQLiteDatabase.openOrCreateDatabase(file, null)
        raw.execSQL(
            "CREATE TABLE categories (name TEXT NOT NULL, colorHex TEXT NOT NULL, " +
                "sortOrder INTEGER NOT NULL, updatedAt INTEGER NOT NULL, PRIMARY KEY(name))"
        )
        raw.execSQL(
            "CREATE TABLE vault_entries (id INTEGER NOT NULL, categoryName TEXT NOT NULL, " +
                "colorHex TEXT, titleEnc TEXT NOT NULL, accountEnc TEXT NOT NULL, " +
                "passwordEnc TEXT, extraEnc TEXT, createdAt INTEGER NOT NULL, " +
                "updatedAt INTEGER, isDeleted INTEGER NOT NULL, iconEnc TEXT, PRIMARY KEY(id))"
        )
        raw.execSQL(
            "CREATE TABLE vault_entry_uris (uriId INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "entryId INTEGER NOT NULL, uriValue TEXT NOT NULL, uriType INTEGER NOT NULL, " +
                "uriHash TEXT NOT NULL, isAutoLearned INTEGER NOT NULL, lastMatchedAt INTEGER NOT NULL)"
        )
        raw.execSQL("INSERT INTO categories VALUES ('社交', '#10A37F', 0, 1)")
        raw.execSQL(
            "INSERT INTO vault_entries VALUES (1, '社交', '#10A37F', 'iv1:ct1', 'iv2:ct2', " +
                "'iv3:ct3', NULL, 1, 1, 0, NULL)"
        )
        raw.version = 2

        LaClaveDatabase.MIGRATION_2_3.migrate(FrameworkSQLiteDatabase(raw))

        raw.rawQuery("SELECT titleEnc, passwordEnc, itemType, categoryId FROM vault_entries WHERE id=1", null)
            .use { c ->
                assertTrue(c.moveToFirst())
                assertEquals("iv1:ct1", c.getString(0))
                assertEquals("iv3:ct3", c.getString(1))
                assertEquals("login", c.getString(2))
                assertTrue(!c.isNull(3))
            }
        raw.rawQuery(
            "SELECT name FROM sqlite_master WHERE type='table' AND name='vault_meta'", null
        ).use { c -> assertTrue(c.moveToFirst()) }
        raw.close()
        file.delete()
    }

    @Test
    fun migrate3to4_createsTagTablesAndPreservesEntries() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File(context.cacheDir, "migration-test-v4.db")
        file.delete()
        val raw = SQLiteDatabase.openOrCreateDatabase(file, null)
        raw.execSQL(
            "CREATE TABLE vault_entries (id INTEGER NOT NULL, categoryName TEXT NOT NULL, " +
                "titleEnc TEXT NOT NULL, PRIMARY KEY(id))"
        )
        raw.execSQL("INSERT INTO vault_entries VALUES (1, '社交', 'v2:iv:ct')")
        raw.version = 3

        LaClaveDatabase.MIGRATION_3_4.migrate(FrameworkSQLiteDatabase(raw))

        raw.rawQuery("SELECT titleEnc FROM vault_entries WHERE id=1", null).use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("v2:iv:ct", c.getString(0))
        }
        for (table in listOf("tags", "entry_tags")) {
            raw.rawQuery(
                "SELECT name FROM sqlite_master WHERE type='table' AND name=?",
                arrayOf(table)
            ).use { c -> assertTrue("missing table $table", c.moveToFirst()) }
        }
        // 标签关联可写且外键级联结构存在
        raw.execSQL("INSERT INTO tags (nameEnc, createdAt, updatedAt) VALUES ('v2:a:b', 1, 1)")
        raw.execSQL("INSERT INTO entry_tags (entryId, tagId) VALUES (1, 1)")
        raw.rawQuery("SELECT COUNT(*) FROM entry_tags", null).use { c ->
            assertTrue(c.moveToFirst())
            assertEquals(1, c.getInt(0))
        }
        raw.close()
        file.delete()
    }

    @Test
    fun migrate4to5_createsPasswordHistoryAndPreservesEntries() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File(context.cacheDir, "migration-test-v5.db")
        file.delete()
        val raw = SQLiteDatabase.openOrCreateDatabase(file, null)
        raw.execSQL(
            "CREATE TABLE vault_entries (id INTEGER NOT NULL, categoryName TEXT NOT NULL, " +
                "titleEnc TEXT NOT NULL, PRIMARY KEY(id))"
        )
        raw.execSQL("INSERT INTO vault_entries VALUES (1, '社交', 'v2:iv:ct')")
        raw.version = 4

        LaClaveDatabase.MIGRATION_4_5.migrate(FrameworkSQLiteDatabase(raw))

        raw.rawQuery("SELECT titleEnc FROM vault_entries WHERE id=1", null).use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("v2:iv:ct", c.getString(0))
        }
        raw.rawQuery(
            "SELECT name FROM sqlite_master WHERE type='table' AND name='password_history'",
            null
        ).use { c -> assertTrue(c.moveToFirst()) }
        // 历史可写且外键级联结构存在
        raw.execSQL("PRAGMA foreign_keys=ON")
        raw.execSQL(
            "INSERT INTO password_history (itemId, passwordEnc, changedAt) " +
                "VALUES (1, 'v2:a:b', 1000)"
        )
        raw.rawQuery("SELECT COUNT(*) FROM password_history", null).use { c ->
            assertTrue(c.moveToFirst())
            assertEquals(1, c.getInt(0))
        }
        raw.execSQL("DELETE FROM vault_entries WHERE id=1")
        raw.rawQuery("SELECT COUNT(*) FROM password_history", null).use { c ->
            assertTrue(c.moveToFirst())
            assertEquals(0, c.getInt(0))
        }
        raw.close()
        file.delete()
    }

    @Test
    fun migrate5to6_createsSecurityEventsAndPreservesEntries() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File(context.cacheDir, "migration-test-v6.db")
        file.delete()
        val raw = SQLiteDatabase.openOrCreateDatabase(file, null)
        raw.execSQL(
            "CREATE TABLE vault_entries (id INTEGER NOT NULL, categoryName TEXT NOT NULL, " +
                "titleEnc TEXT NOT NULL, PRIMARY KEY(id))"
        )
        raw.execSQL("INSERT INTO vault_entries VALUES (1, '社交', 'v2:iv:ct')")
        raw.version = 5

        LaClaveDatabase.MIGRATION_5_6.migrate(FrameworkSQLiteDatabase(raw))

        raw.rawQuery("SELECT titleEnc FROM vault_entries WHERE id=1", null).use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("v2:iv:ct", c.getString(0))
        }
        raw.rawQuery(
            "SELECT name FROM sqlite_master WHERE type='table' AND name='security_events'",
            null
        ).use { c -> assertTrue(c.moveToFirst()) }
        raw.execSQL(
            "INSERT INTO security_events (type, detail, createdAt) " +
                "VALUES ('BACKUP_EXPORTED', 'items=3,version=3', 1000)"
        )
        raw.rawQuery("SELECT COUNT(*) FROM security_events", null).use { c ->
            assertTrue(c.moveToFirst())
            assertEquals(1, c.getInt(0))
        }
        raw.close()
        file.delete()
    }

    @Test
    fun migrate6to7_dropsPasskeyDeadTableAndPreservesEntries() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File(context.cacheDir, "migration-test-v7.db")
        file.delete()
        val raw = SQLiteDatabase.openOrCreateDatabase(file, null)
        raw.execSQL(
            "CREATE TABLE vault_entries (id INTEGER NOT NULL, categoryName TEXT NOT NULL, " +
                "titleEnc TEXT NOT NULL, PRIMARY KEY(id))"
        )
        raw.execSQL(
            "CREATE TABLE passkey_credentials (credentialId TEXT NOT NULL, " +
                "entryId INTEGER, rpId TEXT NOT NULL, PRIMARY KEY(credentialId))"
        )
        raw.execSQL("INSERT INTO vault_entries VALUES (1, '社交', 'v2:iv:ct')")
        raw.version = 6

        LaClaveDatabase.MIGRATION_6_7.migrate(FrameworkSQLiteDatabase(raw))

        raw.rawQuery("SELECT titleEnc FROM vault_entries WHERE id=1", null).use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("v2:iv:ct", c.getString(0))
        }
        raw.rawQuery(
            "SELECT name FROM sqlite_master WHERE type='table' AND name='passkey_credentials'",
            null
        ).use { c -> assertTrue(!c.moveToFirst()) }
        raw.close()
        file.delete()
    }

    @Test
    fun migrate7to8_dropsAssociationTableAndPreservesEntries() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File(context.cacheDir, "migration-test-v8.db")
        file.delete()
        val raw = SQLiteDatabase.openOrCreateDatabase(file, null)
        raw.execSQL(
            "CREATE TABLE vault_entries (id INTEGER NOT NULL, categoryName TEXT NOT NULL, " +
                "titleEnc TEXT NOT NULL, PRIMARY KEY(id))"
        )
        // v7 及更早版本存在的自动填充关联表（v8 删除）
        raw.execSQL(
            "CREATE TABLE vault_entry_uris (uriId INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "entryId INTEGER NOT NULL, uriValue TEXT NOT NULL, uriType INTEGER NOT NULL, " +
                "uriHash TEXT NOT NULL, isAutoLearned INTEGER NOT NULL, lastMatchedAt INTEGER NOT NULL)"
        )
        raw.execSQL("INSERT INTO vault_entries VALUES (1, '社交', 'v2:iv:ct')")
        raw.execSQL(
            "INSERT INTO vault_entry_uris (entryId, uriValue, uriType, uriHash, " +
                "isAutoLearned, lastMatchedAt) VALUES (1, 'v2:a:b', 2, 'hash', 0, 1)"
        )
        raw.version = 7

        LaClaveDatabase.MIGRATION_7_8.migrate(FrameworkSQLiteDatabase(raw))

        raw.rawQuery("SELECT titleEnc FROM vault_entries WHERE id=1", null).use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("v2:iv:ct", c.getString(0))
        }
        raw.rawQuery(
            "SELECT name FROM sqlite_master WHERE type='table' AND name='vault_entry_uris'",
            null
        ).use { c -> assertTrue(!c.moveToFirst()) }
        raw.close()
        file.delete()
    }

    /**
     * 阶段8 原子恢复真机验证：完全替换成功切换；结构非法的恢复被拒绝
     * 且现有保险库原样保留（事务回滚/写前校验）。
     */
    @Test
    fun restoreReplace_atomicAndFailureKeepsExistingVault() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, LaClaveDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val repo = VaultRepository(db.vaultDao(), db)
            val dek = ByteArray(32).also { SecureRandom().nextBytes(it) }
            repo.unlockWithDek(dek)
            repo.upsertNote(
                PassNoteDto(
                    id = 1L, title = "本地条目", category = "社交",
                    account = "local@example.com", password = "Local!Pass#2026"
                )
            )
            assertEquals(1, repo.notes.value.size)

            // 结构非法（id 重复）的完全替换必须失败且不覆盖现有库
            val bad = listOf(
                PassNoteDto(
                    id = 2L, title = "a", category = "社交",
                    account = "a@example.com", password = "A!Pass#2026"
                ),
                PassNoteDto(
                    id = 2L, title = "b", category = "社交",
                    account = "b@example.com", password = "B!Pass#2026"
                )
            )
            var failed = false
            try {
                repo.restoreImportedNotes(bad, RestoreMode.REPLACE)
            } catch (_: Exception) {
                failed = true
            }
            assertTrue("非法恢复应失败", failed)
            assertEquals(1, repo.notes.value.size)
            assertEquals("本地条目", repo.notes.value[0].title)
            assertEquals(1, db.vaultDao().getActiveEntries().size)

            // 合法完全替换原子切换
            val summary = repo.restoreImportedNotes(
                listOf(
                    PassNoteDto(
                        id = 7L, title = "备份条目", category = "社交",
                        account = "backup@example.com",
                        password = "Backup!Pass#2026"
                    )
                ),
                RestoreMode.REPLACE
            )
            assertEquals(1, summary.finalCount)
            assertEquals(1, summary.removedCount)
            assertEquals("备份条目", repo.notes.value[0].title)
            assertEquals(1, db.vaultDao().getActiveEntries().size)
        } finally {
            db.close()
        }
    }
}
