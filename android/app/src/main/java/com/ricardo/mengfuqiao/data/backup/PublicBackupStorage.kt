package com.ricardo.mengfuqiao.data.backup

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File

data class DiscoveredBackup(
    val fileName: String,
    val uri: Uri
)

/**
 * 旧版公共 Documents/LaClave 备份的只读发现（阶段8 起导出改走 SAF
 * 由用户选择位置，不再写入公共目录；此处仅为恢复旧备份保留发现/读取）。
 */
object PublicBackupStorage {

    private const val RELATIVE_DIR = "Documents/LaClave/"
    private const val BACKUP_MIME_TYPE = "application/octet-stream"
    private const val EXT_LACLAVE = ".laclave"
    private const val EXT_TXT = ".txt"

    private fun isSupportedBackupName(name: String): Boolean =
        name.endsWith(EXT_LACLAVE, ignoreCase = true) || name.endsWith(EXT_TXT, ignoreCase = true)

    /** 比较器（旧 < 新）：先按去后缀文件名升序，同名时 .laclave 优先于 .txt */
    internal val backupRecencyComparator = Comparator<DiscoveredBackup> { a, b ->
        val baseA = a.fileName.substringBeforeLast('.', a.fileName)
        val baseB = b.fileName.substringBeforeLast('.', b.fileName)
        val baseCmp = baseA.compareTo(baseB)
        if (baseCmp != 0) return@Comparator baseCmp
        val aIsNew = a.fileName.endsWith(EXT_LACLAVE, ignoreCase = true)
        val bIsNew = b.fileName.endsWith(EXT_LACLAVE, ignoreCase = true)
        if (aIsNew != bIsNew) return@Comparator if (aIsNew) 1 else -1
        a.fileName.compareTo(b.fileName)
    }

    fun findLatestBackup(context: Context): DiscoveredBackup? {
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val resolver = context.contentResolver
                val collection = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                val projection = arrayOf(
                    MediaStore.MediaColumns._ID,
                    MediaStore.MediaColumns.DISPLAY_NAME
                )
                val selection =
                    "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ? AND " +
                        "(${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ? OR ${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?)"
                val selectionArgs = arrayOf("Documents/LaClave%", "%$EXT_LACLAVE", "%$EXT_TXT")
                val candidates = mutableListOf<DiscoveredBackup>()
                resolver.query(collection, projection, selection, selectionArgs, null)?.use { cursor ->
                    while (cursor.moveToNext()) {
                        val id = cursor.getLong(0)
                        val name = cursor.getString(1) ?: continue
                        val uri = ContentUris.withAppendedId(collection, id)
                        candidates.add(DiscoveredBackup(name, uri))
                    }
                }
                candidates.maxWithOrNull(backupRecencyComparator)
            } else {
                @Suppress("DEPRECATION")
                val docsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS)
                val targetDir = File(docsDir, "LaClave")
                targetDir.listFiles { _, name -> isSupportedBackupName(name) }
                    ?.map { DiscoveredBackup(it.name, Uri.fromFile(it)) }
                    ?.maxWithOrNull(backupRecencyComparator)
            }
        }.getOrNull()
    }

    fun readBackupText(context: Context, uri: Uri): String {
        return context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use {
            it.readText()
        } ?: error("无法读取备份文件")
    }
}

