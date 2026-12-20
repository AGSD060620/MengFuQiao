package com.ricardo.mengfuqiao.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.ricardo.mengfuqiao.data.db.dao.VaultDao
import com.ricardo.mengfuqiao.data.db.entities.CategoryEntity
import com.ricardo.mengfuqiao.data.db.entities.EntryTagEntity
import com.ricardo.mengfuqiao.data.db.entities.TagEntity
import com.ricardo.mengfuqiao.data.db.entities.VaultEntryEntity
import com.ricardo.mengfuqiao.data.db.entities.PasswordHistoryEntity
import com.ricardo.mengfuqiao.data.db.entities.SecurityEventEntity
import com.ricardo.mengfuqiao.data.db.entities.VaultMetaEntity

@Database(
    entities = [
        CategoryEntity::class,
        VaultEntryEntity::class,
        VaultMetaEntity::class,
        TagEntity::class,
        EntryTagEntity::class,
        PasswordHistoryEntity::class,
        SecurityEventEntity::class
    ],
    version = 8,
    exportSchema = true
)
abstract class LaClaveDatabase : RoomDatabase() {

    abstract fun vaultDao(): VaultDao

    companion object {
        const val DB_NAME = "laclave_vault.db"

        /** v2：新增自定义图标列（加密存储） */
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE vault_entries ADD COLUMN iconEnc TEXT")
            }
        }

        /**
         * v3（阶段1路线B / 阶段2实施）：纯 SQL 加表加列，不解密、不触碰任何 *Enc 列。
         * - 新建 vault_meta（被包裹 DEK；含旧主密码遗留列，过渡后置空）；
         * - vault_entries 扩展统一资产列；
         * - categories 重建加自增 id + nameEnc，回填 vault_entries.categoryId；
         * - passkey_credentials 死表当时保留，阶段10 v7 迁移删除。
         */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `vault_meta` (" +
                        "`id` INTEGER NOT NULL, `vaultVersion` INTEGER NOT NULL, " +
                        "`kdfAlgorithm` TEXT, `kdfParamsJson` TEXT, `masterSalt` TEXT, " +
                        "`wrappedDekByMaster` TEXT, `wrappedDekByMasterIv` TEXT, " +
                        "`wrappedDekByDevice` TEXT, `wrappedDekByDeviceIv` TEXT, " +
                        "`dekVersion` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, " +
                        "`updatedAt` INTEGER NOT NULL, PRIMARY KEY(`id`))"
                )
                db.execSQL("ALTER TABLE vault_entries ADD COLUMN itemType TEXT NOT NULL DEFAULT 'login'")
                db.execSQL("ALTER TABLE vault_entries ADD COLUMN payloadEnc TEXT")
                db.execSQL("ALTER TABLE vault_entries ADD COLUMN schemaVersion INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE vault_entries ADD COLUMN isFavorite INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE vault_entries ADD COLUMN lastUsedAt INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE vault_entries ADD COLUMN groupId TEXT")
                db.execSQL("ALTER TABLE vault_entries ADD COLUMN categoryId INTEGER")

                // categories 重建：加自增 id 主键与 nameEnc，name 降为唯一索引（过渡期保留明文）
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `categories_new` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, " +
                        "`colorHex` TEXT NOT NULL, `sortOrder` INTEGER NOT NULL, " +
                        "`updatedAt` INTEGER NOT NULL, `nameEnc` TEXT)"
                )
                db.execSQL(
                    "INSERT INTO categories_new (name, colorHex, sortOrder, updatedAt, nameEnc) " +
                        "SELECT name, colorHex, sortOrder, updatedAt, NULL FROM categories"
                )
                db.execSQL("DROP TABLE categories")
                db.execSQL("ALTER TABLE categories_new RENAME TO categories")
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_categories_name` ON `categories` (`name`)"
                )
                db.execSQL(
                    "UPDATE vault_entries SET categoryId = " +
                        "(SELECT id FROM categories WHERE categories.name = vault_entries.categoryName)"
                )
            }
        }

        /**
         * v4（阶段4）：纯 SQL 新增标签两表，不解密、不触碰任何既有表与 *Enc 列。
         * tags.nameEnc 为标签名密文（AAD 绑标签 id）；entry_tags 多对多关联，
         * 条目/标签删除级联清理。收藏/最近使用/分组复用 v3 扩展列，无需改表。
         */
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `tags` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`nameEnc` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, " +
                        "`updatedAt` INTEGER NOT NULL)"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `entry_tags` (" +
                        "`entryId` INTEGER NOT NULL, `tagId` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`entryId`, `tagId`), " +
                        "FOREIGN KEY(`entryId`) REFERENCES `vault_entries`(`id`) " +
                        "ON UPDATE NO ACTION ON DELETE CASCADE , " +
                        "FOREIGN KEY(`tagId`) REFERENCES `tags`(`id`) " +
                        "ON UPDATE NO ACTION ON DELETE CASCADE )"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_entry_tags_entryId` " +
                        "ON `entry_tags` (`entryId`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_entry_tags_tagId` " +
                        "ON `entry_tags` (`tagId`)"
                )
            }
        }

        /**
         * v5（阶段6）：纯 SQL 新增 password_history 表（密码历史加密留存，
         * 阶段1预留设计），不解密、不触碰任何既有表与 *Enc 列。
         * TOTP 复用 vault_entries.payloadEnc，无需改表。
         */
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `password_history` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`itemId` INTEGER NOT NULL, " +
                        "`passwordEnc` TEXT NOT NULL, " +
                        "`changedAt` INTEGER NOT NULL, " +
                        "FOREIGN KEY(`itemId`) REFERENCES `vault_entries`(`id`) " +
                        "ON UPDATE NO ACTION ON DELETE CASCADE )"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_password_history_itemId` " +
                        "ON `password_history` (`itemId`)"
                )
            }
        }

        /**
         * v6（阶段9）：纯 SQL 新增 security_events 表（安全事件，只记事件
         * 不记秘密），不解密、不触碰任何既有表与 *Enc 列。
         */
        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `security_events` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`type` TEXT NOT NULL, " +
                        "`detail` TEXT NOT NULL, " +
                        "`createdAt` INTEGER NOT NULL)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_security_events_createdAt` " +
                        "ON `security_events` (`createdAt`)"
                )
            }
        }

        /**
         * v7（阶段10收尾）：删除上游预留的 passkey_credentials 死表
         * （从未有业务代码读写）。纯 SQL 删表，不解密、不触碰任何
         * 既有表与 *Enc 列，旧数据不受影响。
         */
        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("DROP TABLE IF EXISTS `passkey_credentials`")
            }
        }

        /**
         * v8：自动填充功能整体删除，删 vault_entry_uris 关联表
         * （应用/网址关联数据随功能一并清除）。纯 SQL 删表，不解密、
         * 不触碰任何既有表与 *Enc 列，条目等其他数据不受影响。
         * 旧版本经 1→2→…→7→8 迁移链逐级到达，任意旧版可达。
         */
        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("DROP TABLE IF EXISTS `vault_entry_uris`")
            }
        }

        @Volatile
        private var instance: LaClaveDatabase? = null

        fun getInstance(context: Context): LaClaveDatabase {
            return instance ?: synchronized(this) {
                instance ?: run {
                    // 迁移前备份守卫：复制 .v2.bak 并记录计数/密文哈希（仅 v2 时动作）
                    MigrationGuard.prepareBackupIfNeeded(context.applicationContext)
                    Room.databaseBuilder(
                        context.applicationContext,
                        LaClaveDatabase::class.java,
                        DB_NAME
                    ).addMigrations(
                        MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4,
                        MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7,
                        MIGRATION_7_8
                    ).build()
                }.also { instance = it }
            }
        }
    }
}
