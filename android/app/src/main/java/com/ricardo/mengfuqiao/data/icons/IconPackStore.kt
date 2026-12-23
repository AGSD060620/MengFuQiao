package com.ricardo.mengfuqiao.data.icons

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipInputStream

/**
 * 图标包导入（v2.2.0）：用户经 SAF 选择 .zip 图标包，纯本地解析存入
 * 私有目录，出现在图标选择器中可搜索选用。选中图标包图标时，图片以
 * 自定义图标（Base64）写入条目，随加密备份一并保存，换机恢复不丢。
 *
 * 图标包格式：zip 内含 manifest.json 与图标图片（png/webp/jpg）。
 * manifest.json：{"name":"包名","version":"1.0","icons":[
 *   {"file":"icons/github.webp","name":"GitHub",
 *    "aliases":["github"],"category":"开发"}]}
 * 无 manifest 时按文件名生成条目（文件名即名称）。
 */
data class ImportedIcon(
    val packName: String,
    val name: String,
    val aliases: List<String>,
    val category: String,
    /** 私有目录内相对路径 */
    val relativePath: String
)

object IconPackStore {

    private const val DIR = "iconpacks"
    private const val INDEX = "index.json"
    private const val MAX_ZIP_BYTES = 20 * 1024 * 1024
    private const val MAX_ENTRIES = 2000
    private const val MAX_IMAGE_BYTES = 512 * 1024
    private const val MAX_TOTAL_BYTES = 30 * 1024 * 1024
    private const val MAX_DIMENSION = 160
    private val IMAGE_EXT = setOf("png", "webp", "jpg", "jpeg")

    @Volatile
    private var cache: List<ImportedIcon>? = null

    private fun rootDir(context: Context): File =
        File(context.filesDir, DIR).apply { mkdirs() }

    /** 已导入图标列表（进程内缓存，导入/清空后失效） */
    fun list(context: Context): List<ImportedIcon> {
        cache?.let { return it }
        val indexFile = File(rootDir(context), INDEX)
        val result = runCatching {
            if (!indexFile.exists()) emptyList()
            else {
                val arr = JSONArray(indexFile.readText(Charsets.UTF_8))
                (0 until arr.length()).mapNotNull { i ->
                    val o = arr.optJSONObject(i) ?: return@mapNotNull null
                    val rel = o.optString("path")
                    if (rel.isBlank() || !File(rootDir(context), rel).exists()) {
                        null
                    } else {
                        ImportedIcon(
                            packName = o.optString("pack", "图标包"),
                            name = o.optString("name"),
                            aliases = o.optJSONArray("aliases")?.let { a ->
                                (0 until a.length()).map { a.optString(it) }
                                    .filter { it.isNotBlank() }
                            } ?: emptyList(),
                            category = o.optString("category", "图标包"),
                            relativePath = rel
                        )
                    }
                }.filter { it.name.isNotBlank() }
            }
        }.getOrDefault(emptyList())
        cache = result
        return result
    }

    fun count(context: Context): Int = list(context).size

    /** 读取图标图片并转 Base64（选中时写入条目，随加密备份保存） */
    fun base64Of(context: Context, icon: ImportedIcon): String? = runCatching {
        val file = File(rootDir(context), icon.relativePath)
        // 防路径穿越：必须位于私有图标目录内
        val canonicalRoot = rootDir(context).canonicalPath
        if (!file.canonicalPath.startsWith(canonicalRoot)) return null
        Base64.encodeToString(file.readBytes(), Base64.NO_WRAP)
    }.getOrNull()

    data class ImportResult(val packName: String, val imported: Int, val skipped: Int)

    /**
     * 导入图标包 zip 字节。校验：大小上限、条目数、单图/总大小、
     * 扩展名、图片可解码；路径只取文件名防穿越；图片统一缩到 160px
     * 以内转 WebP 存储。失败抛 IllegalArgumentException（中文原因）。
     */
    fun importZip(context: Context, bytes: ByteArray): ImportResult {
        require(bytes.isNotEmpty()) { "文件为空" }
        require(bytes.size <= MAX_ZIP_BYTES) { "图标包超过 20MB 上限" }

        val images = LinkedHashMap<String, ByteArray>() // zip内路径 -> 字节
        var manifestText: String? = null
        var total = 0L
        var entryCount = 0
        ZipInputStream(bytes.inputStream()).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                entryCount++
                require(entryCount <= MAX_ENTRIES) { "图标包条目超过 $MAX_ENTRIES 个" }
                val name = entry.name.replace('\\', '/')
                if (!entry.isDirectory && !name.contains("..")) {
                    val base = name.substringAfterLast('/')
                    val ext = base.substringAfterLast('.', "").lowercase()
                    when {
                        base.equals("manifest.json", ignoreCase = true) -> {
                            val data = zip.readBytesLimited(1024 * 1024)
                            manifestText = data.toString(Charsets.UTF_8)
                            total += data.size
                        }
                        ext in IMAGE_EXT -> {
                            val data = zip.readBytesLimited(MAX_IMAGE_BYTES + 1)
                            if (data.size <= MAX_IMAGE_BYTES) {
                                images[name] = data
                                total += data.size
                            }
                        }
                        else -> zip.skipEntry()
                    }
                    require(total <= MAX_TOTAL_BYTES) { "图标包解压后超过 30MB 上限" }
                } else {
                    zip.skipEntry()
                }
                entry = zip.nextEntry
            }
        }
        require(images.isNotEmpty()) { "图标包里没有可用的图标图片（png/webp/jpg）" }

        // 解析 manifest（可选）：file -> (name, aliases, category)
        var packName = "图标包"
        val meta = HashMap<String, Triple<String, List<String>, String>>()
        manifestText?.let { text ->
            runCatching {
                val root = JSONObject(text)
                packName = root.optString("name").ifBlank { packName }
                val arr = root.optJSONArray("icons") ?: JSONArray()
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val file = o.optString("file").replace('\\', '/')
                    val display = o.optString("name")
                    if (file.isBlank() || display.isBlank()) continue
                    val aliases = o.optJSONArray("aliases")?.let { a ->
                        (0 until a.length()).map { a.optString(it) }
                            .filter { it.isNotBlank() }
                    } ?: emptyList()
                    meta[file] = Triple(
                        display, aliases,
                        o.optString("category").ifBlank { "图标包" }
                    )
                }
            }
        }

        val packId = "pack-" + System.currentTimeMillis().toString(36)
        val packDir = File(rootDir(context), packId).apply { mkdirs() }
        val existing = list(context).toMutableList()
        var imported = 0
        var skipped = 0
        var seq = 0
        for ((path, data) in images) {
            val webp = runCatching { toWebp160(data) }.getOrNull()
            if (webp == null) {
                skipped++
                continue
            }
            seq++
            val fileName = "icon-$seq.webp"
            File(packDir, fileName).writeBytes(webp)
            val m = meta[path] ?: meta[path.substringAfterLast('/')]
            val displayName = m?.first ?: path.substringAfterLast('/')
                .substringBeforeLast('.').replace('_', ' ').replace('-', ' ')
                .trim().ifBlank { "图标$seq" }
            existing.add(
                ImportedIcon(
                    packName = packName,
                    name = displayName,
                    aliases = m?.second ?: emptyList(),
                    category = m?.third ?: "图标包",
                    relativePath = "$packId/$fileName"
                )
            )
            imported++
        }
        require(imported > 0) { "图标包里的图片都无法解码" }
        saveIndex(context, existing)
        cache = existing
        return ImportResult(packName, imported, skipped)
    }

    /** 清空全部已导入图标包 */
    fun clearAll(context: Context) {
        rootDir(context).deleteRecursively()
        cache = emptyList()
    }

    private fun saveIndex(context: Context, icons: List<ImportedIcon>) {
        val arr = JSONArray()
        for (icon in icons) {
            arr.put(JSONObject().apply {
                put("pack", icon.packName)
                put("name", icon.name)
                put("aliases", JSONArray(icon.aliases))
                put("category", icon.category)
                put("path", icon.relativePath)
            })
        }
        File(rootDir(context), INDEX).writeText(arr.toString(), Charsets.UTF_8)
    }

    private fun toWebp160(data: ByteArray): ByteArray? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(data, 0, data.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        require(bounds.outWidth <= 4096 && bounds.outHeight <= 4096) {
            "图片尺寸过大"
        }
        val bitmap = BitmapFactory.decodeByteArray(data, 0, data.size)
            ?: return null
        val scale = MAX_DIMENSION.toFloat() /
            maxOf(bitmap.width, bitmap.height).coerceAtLeast(1)
        val scaled = if (scale < 1f) {
            Bitmap.createScaledBitmap(
                bitmap,
                (bitmap.width * scale).toInt().coerceAtLeast(1),
                (bitmap.height * scale).toInt().coerceAtLeast(1),
                true
            )
        } else bitmap
        val out = ByteArrayOutputStream()
        val format = if (android.os.Build.VERSION.SDK_INT >= 30) {
            Bitmap.CompressFormat.WEBP_LOSSY
        } else {
            @Suppress("DEPRECATION") Bitmap.CompressFormat.WEBP
        }
        if (!scaled.compress(format, 85, out)) return null
        return out.toByteArray()
    }

    private fun ZipInputStream.readBytesLimited(limit: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var read: Int
        while (read(buffer).also { read = it } > 0) {
            out.write(buffer, 0, read)
            if (out.size() > limit) break
        }
        return out.toByteArray()
    }

    private fun ZipInputStream.skipEntry() {
        val buffer = ByteArray(8192)
        while (read(buffer) > 0) { /* drain */ }
    }
}
