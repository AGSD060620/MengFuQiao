package com.ricardo.mengfuqiao.data.db

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import java.io.File
import java.security.MessageDigest

/**
 * v2→v3 迁移守卫（阶段1方案 3.1/3.3）：
 * - 迁移前（数据库被 Room 打开前）复制旧库文件为 .v2.bak，并记录迁移前条目数与密文列哈希；
 * - 解锁后校验条目数 + 密文哈希一致才删除 .bak；不一致保留 .bak 并报告失败（可回滚）；
 * - 进程中断后下次启动仍能续做校验（状态存 SharedPreferences 同步键）。
 * 哈希只覆盖密文列，不涉及明文。
 */
object MigrationGuard {

    private const val PREFS = "migration_guard"
    private const val KEY_PENDING = "v3_pending_verify"
    private const val KEY_PRE_COUNT = "v3_pre_count"
    private const val KEY_PRE_HASH = "v3_pre_cipher_hash"
    private const val KEY_PROMPT_ACK = "v3_backup_prompt_ack"

    fun dbFile(context: Context): File = context.getDatabasePath(LaClaveDatabase.DB_NAME)

    fun backupFile(context: Context): File =
        File(dbFile(context).parentFile, LaClaveDatabase.DB_NAME + ".v2.bak")

    /** 当前库文件版本；文件不存在（全新安装）返回 0 */
    fun currentDbVersion(context: Context): Int {
        val f = dbFile(context)
        if (!f.exists()) return 0
        return runCatching {
            SQLiteDatabase.openDatabase(f.path, null, SQLiteDatabase.OPEN_READONLY).use { it.version }
        }.getOrDefault(-1)
    }

    /** 是否需要在打开数据库前弹迁移备份提示（旧库为 v2 且用户尚未确认） */
    fun needsBackupPrompt(context: Context): Boolean {
        if (currentDbVersion(context) != 2) return false
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return !prefs.getBoolean(KEY_PROMPT_ACK, false)
    }

    fun acknowledgeBackupPrompt(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_PROMPT_ACK, true).apply()
    }

    /**
     * 打开数据库前调用：若为 v2，复制 .v2.bak 并记录迁移前计数/密文哈希。
     * 已有 .bak 且待校验时不覆盖（中断续校验）。
     */
    fun prepareBackupIfNeeded(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEY_PENDING, false)) return
        if (currentDbVersion(context) != 2) return
        val src = dbFile(context)
        val bak = backupFile(context)
        runCatching {
            // 先 checkpoint WAL，避免复制到不一致状态
            SQLiteDatabase.openDatabase(src.path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
                runCatching { db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() } }
            }
            src.copyTo(bak, overwrite = true)
            val (count, hash) = countAndCipherHash(bak)
            prefs.edit()
                .putBoolean(KEY_PENDING, true)
                .putInt(KEY_PRE_COUNT, count)
                .putString(KEY_PRE_HASH, hash)
                .apply()
        }
    }

    fun isPendingVerify(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_PENDING, false)

    /**
     * 解锁后校验：条目数与密文哈希须与迁移前一致。
     * 通过则删除 .bak 与状态；失败保留 .bak（回滚素材）并返回 false。
     * 无待校验状态时返回 true。
     */
    fun verifyAfterUnlock(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(KEY_PENDING, false)) return true
        val (count, hash) = runCatching { countAndCipherHash(dbFile(context)) }
            .getOrElse { return false }
        val ok = count == prefs.getInt(KEY_PRE_COUNT, -1) &&
            hash == prefs.getString(KEY_PRE_HASH, null)
        if (ok) {
            backupFile(context).delete()
            prefs.edit().clear().apply()
        }
        return ok
    }

    /** 校验失败时回滚：以 .v2.bak 覆盖当前库（调用方须先关闭 Room 并提示重启/版本回退） */
    fun rollbackFromBackup(context: Context): Boolean {
        val bak = backupFile(context)
        if (!bak.exists()) return false
        return runCatching {
            bak.copyTo(dbFile(context), overwrite = true)
            File(dbFile(context).path + "-wal").delete()
            File(dbFile(context).path + "-shm").delete()
            true
        }.getOrDefault(false)
    }

    private fun countAndCipherHash(file: File): Pair<Int, String> {
        val digest = MessageDigest.getInstance("SHA-256")
        var count = 0
        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            db.rawQuery(
                "SELECT id, titleEnc, accountEnc, passwordEnc, extraEnc, iconEnc " +
                    "FROM vault_entries ORDER BY id ASC",
                null
            ).use { c ->
                while (c.moveToNext()) {
                    count++
                    for (i in 0 until c.columnCount) {
                        digest.update((c.getString(i) ?: "<null>").toByteArray(Charsets.UTF_8))
                        digest.update(0)
                    }
                }
            }
            runCatching {
                db.rawQuery(
                    "SELECT entryId, uriValue, uriHash FROM vault_entry_uris ORDER BY uriId ASC",
                    null
                ).use { c ->
                    while (c.moveToNext()) {
                        for (i in 0 until c.columnCount) {
                            digest.update((c.getString(i) ?: "<null>").toByteArray(Charsets.UTF_8))
                            digest.update(0)
                        }
                    }
                }
            }
        }
        val hex = digest.digest().joinToString("") { "%02x".format(it) }
        return count to hex
    }
}
