package com.ricardo.mengfuqiao

import android.database.sqlite.SQLiteDatabase
import androidx.sqlite.db.framework.FrameworkSQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ricardo.mengfuqiao.data.db.LaClaveDatabase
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
}
