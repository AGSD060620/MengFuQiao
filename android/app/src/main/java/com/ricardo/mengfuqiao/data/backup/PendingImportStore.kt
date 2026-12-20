package com.ricardo.mengfuqiao.data.backup

import android.content.Context
import android.util.Base64
import java.io.File
import org.json.JSONObject

/**
 * 待导入备份的进程回收恢复存储（v2.1.4）。
 *
 * 场景：选完备份文件、切出去找密码，期间应用进程被系统回收，
 * 回来后不用重新选文件。这里只在应用私有目录暂存**加密载荷本身**
 * （梦浮桥 v1/v2/v3 备份文本、Stratum 加密备份字节——都是密文，
 * 没有备份密码解不开），绝不落盘明文密码/明文条目：
 * - 用户已填的备份密码只活在内存（ViewModel 状态），进程被杀后需重填；
 * - Stratum 明文 JSON（含明文密钥）不进本存储，仅内存暂存。
 *
 * 24 小时过期；导入完成/用户取消时立即删除。
 */
object PendingImportStore {

    private const val DIR_NAME = "pending_import"
    private const val META_FILE = "meta.json"
    private const val PAYLOAD_FILE = "payload.bin"
    private const val MAX_AGE_MS = 24L * 60 * 60 * 1000

    enum class Kind { MENGFUQIAO_BACKUP, STRATUM_ENCRYPTED }

    data class Pending(
        val kind: Kind,
        val fileName: String,
        val restoreMode: RestoreMode,
        val payload: ByteArray,
        val savedAtMs: Long
    )

    private fun dir(context: Context): File =
        File(context.filesDir, DIR_NAME)

    /** 保存梦浮桥加密备份文本（密文） */
    fun saveBackup(
        context: Context,
        rawPayload: String,
        fileName: String,
        restoreMode: RestoreMode
    ) {
        save(
            context, Kind.MENGFUQIAO_BACKUP,
            rawPayload.toByteArray(Charsets.UTF_8), fileName, restoreMode
        )
    }

    /** 保存 Stratum 加密备份字节（密文；明文 JSON 调用方不得传入） */
    fun saveStratum(context: Context, bytes: ByteArray, fileName: String) {
        save(context, Kind.STRATUM_ENCRYPTED, bytes, fileName, RestoreMode.MERGE)
    }

    private fun save(
        context: Context,
        kind: Kind,
        payload: ByteArray,
        fileName: String,
        restoreMode: RestoreMode
    ) {
        runCatching {
            val d = dir(context)
            if (!d.exists()) d.mkdirs()
            // 先写载荷再写元数据：进程中途被杀时元数据缺失即视为无暂存，不读半截
            File(d, PAYLOAD_FILE).writeBytes(payload)
            val meta = JSONObject()
                .put("kind", kind.name)
                .put("fileName", fileName)
                .put("restoreMode", restoreMode.name)
                .put("savedAtMs", System.currentTimeMillis())
                .put(
                    "payloadSha256",
                    Base64.encodeToString(
                        java.security.MessageDigest.getInstance("SHA-256")
                            .digest(payload),
                        Base64.NO_WRAP
                    )
                )
            File(d, META_FILE).writeText(meta.toString(), Charsets.UTF_8)
        }
    }

    /** 更新恢复模式（用户在预检页切换合并/替换时同步，进程回收后仍保留选择） */
    fun updateRestoreMode(context: Context, restoreMode: RestoreMode) {
        runCatching {
            val metaFile = File(dir(context), META_FILE)
            if (!metaFile.exists()) return
            val meta = JSONObject(metaFile.readText(Charsets.UTF_8))
            meta.put("restoreMode", restoreMode.name)
            metaFile.writeText(meta.toString(), Charsets.UTF_8)
        }
    }

    /** 读取未过期且校验和匹配的暂存；过期/损坏自动清除并返回 null */
    fun load(context: Context): Pending? {
        return runCatching {
            val d = dir(context)
            val metaFile = File(d, META_FILE)
            val payloadFile = File(d, PAYLOAD_FILE)
            if (!metaFile.exists() || !payloadFile.exists()) return null
            val meta = JSONObject(metaFile.readText(Charsets.UTF_8))
            val savedAt = meta.optLong("savedAtMs", 0L)
            if (savedAt <= 0L ||
                System.currentTimeMillis() - savedAt > MAX_AGE_MS
            ) {
                clear(context)
                return null
            }
            val payload = payloadFile.readBytes()
            val expected = meta.optString("payloadSha256", "")
            val actual = Base64.encodeToString(
                java.security.MessageDigest.getInstance("SHA-256").digest(payload),
                Base64.NO_WRAP
            )
            if (expected.isNotEmpty() && expected != actual) {
                clear(context)
                return null
            }
            Pending(
                kind = runCatching {
                    Kind.valueOf(meta.optString("kind"))
                }.getOrDefault(Kind.MENGFUQIAO_BACKUP),
                fileName = meta.optString("fileName", ""),
                restoreMode = runCatching {
                    RestoreMode.valueOf(meta.optString("restoreMode"))
                }.getOrDefault(RestoreMode.MERGE),
                payload = payload,
                savedAtMs = savedAt
            )
        }.getOrNull()
    }

    fun clear(context: Context) {
        runCatching {
            val d = dir(context)
            File(d, META_FILE).delete()
            File(d, PAYLOAD_FILE).delete()
            d.delete()
        }
    }
}
