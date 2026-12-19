package com.ricardo.mengfuqiao.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.ricardo.mengfuqiao.data.db.dao.PasskeyCredentialDao
import com.ricardo.mengfuqiao.data.db.dao.VaultDao
import com.ricardo.mengfuqiao.data.db.dao.VaultEntryUriDao
import com.ricardo.mengfuqiao.data.db.entities.CategoryEntity
import com.ricardo.mengfuqiao.data.db.entities.PasskeyCredentialEntity
import com.ricardo.mengfuqiao.data.db.entities.VaultEntryEntity
import com.ricardo.mengfuqiao.data.db.entities.VaultEntryUriEntity
import com.ricardo.mengfuqiao.data.db.entities.VaultMetaEntity

@Database(
    entities = [
        CategoryEntity::class,
        VaultEntryEntity::class,
        VaultEntryUriEntity::class,
        PasskeyCredentialEntity::class,
        VaultMetaEntity::class
    ],
    version = 3,
    exportSchema = true
)
abstract class LaClaveDatabase : RoomDatabase() {

    abstract fun vaultDao(): VaultDao
    abstract fun vaultEntryUriDao(): VaultEntryUriDao
    abstract fun passkeyCredentialDao(): PasskeyCredentialDao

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
         * - 新建 vault_meta（主密码 KDF 参数/Salt/被包裹 DEK）；
         * - vault_entries 扩展统一资产列；
         * - categories 重建加自增 id + nameEnc，回填 vault_entries.categoryId；
         * - passkey_credentials 死表保留不动（阶段10再删，用户已确认）。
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
                    ).addMigrations(MIGRATION_1_2, MIGRATION_2_3).build()
                }.also { instance = it }
            }
        }
    }
}
