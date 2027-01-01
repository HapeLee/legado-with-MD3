package io.legado.app.model.localBook

import android.net.Uri
import android.provider.DocumentsContract
import io.legado.app.data.entities.Book
import io.legado.app.help.book.BookHelp
import io.legado.app.lib.mobi.KF6Book
import io.legado.app.lib.mobi.KF8Book
import io.legado.app.lib.mobi.MobiBook
import io.legado.app.lib.mobi.MobiReader
import splitties.init.appCtx
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * 本地 MOBI/AZW3 漫画：从资源记录里按阅读顺序取出内嵌图片。
 * 正文 `img` / `svg image` 的 `recindex`（KF6/KF8）或 `kindle:embed`（KF8）给出页序，
 * 抓不到引用时退回资源记录顺序，并过滤掉字体等非图片资源。
 */
internal object LocalMobiManga {
    private val imageTagRegex = Regex("<(?:img|image)\\b[^>]*>", RegexOption.IGNORE_CASE)
    private val recindexRegex = Regex("recindex\\s*=\\s*[\"']?(\\d+)", RegexOption.IGNORE_CASE)
    private val kindleEmbedRegex = Regex("kindle:embed:([0-9A-Za-z]+)", RegexOption.IGNORE_CASE)

    private data class CachedIndices(val stamp: String, val indices: List<Int>)

    // 同一本书的目录重建与阅读器提取共用一次扫描结果，避免打开/更新目录时重复解析整个 MOBI。
    private val indexCache = ConcurrentHashMap<String, CachedIndices>()

    /** 按阅读顺序返回图片资源下标（0-based），没有图片时返回空列表。 */
    fun imageIndices(book: Book): List<Int> {
        val stamp = fileStamp(book)
        indexCache[book.bookUrl]?.takeIf { it.stamp == stamp }?.let { return it.indices }
        val mobi = openBook(book)
        try {
            val indices = imageIndices(mobi)
            indexCache[book.bookUrl] = CachedIndices(stamp, indices)
            return indices
        } finally {
            runCatching { mobi.close() }
        }
    }

    /** 把图片资源按页序写入 [targetDir]，返回按页序排列的文件列表。 */
    fun extractPages(book: Book, targetDir: File): List<File> {
        val stamp = fileStamp(book)
        val mobi = openBook(book)
        try {
            val indices = indexCache[book.bookUrl]?.takeIf { it.stamp == stamp }?.indices
                ?: imageIndices(mobi).also { indexCache[book.bookUrl] = CachedIndices(stamp, it) }
            if (indices.isEmpty()) return emptyList()
            if (!targetDir.isDirectory && !targetDir.mkdirs()) {
                throw IOException("无法创建 Mobi 漫画缓存目录: ${targetDir.path}")
            }
            return indices.mapIndexed { page, resourceIndex ->
                val bytes = mobi.getResource(resourceIndex).array()
                val extension = imageExtension(bytes) ?: "jpg"
                File(targetDir, "%04d.%s".format(Locale.ROOT, page + 1, extension))
                    .apply { writeBytes(bytes) }
            }
        } finally {
            runCatching { mobi.close() }
        }
    }

    private fun fileStamp(book: Book): String {
        val url = book.bookUrl
        if (url.startsWith("content://")) {
            val uri = Uri.parse(url)
            val projection = arrayOf(
                DocumentsContract.Document.COLUMN_SIZE,
                DocumentsContract.Document.COLUMN_LAST_MODIFIED,
            )
            val stamp = runCatching {
                appCtx.contentResolver.query(uri, projection, null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val size = if (cursor.isNull(0)) -1L else cursor.getLong(0)
                        val modified = if (cursor.isNull(1)) -1L else cursor.getLong(1)
                        "$size:$modified"
                    } else null
                }
            }.getOrNull()
            return stamp ?: url
        }
        val file = if (url.startsWith("file://")) File(Uri.parse(url).path ?: url) else File(url)
        return "${file.length()}:${file.lastModified()}"
    }

    private fun openBook(book: Book): MobiBook {
        val pfd = BookHelp.getBookPFD(book)
            ?: throw FileNotFoundException("无法打开 Mobi 文件: ${book.bookUrl}")
        return try {
            MobiReader().readMobi(pfd)
        } catch (error: Exception) {
            runCatching { pfd.close() }
            throw error
        }
    }

    private fun imageIndices(mobi: MobiBook): List<Int> {
        val imageResources = LinkedHashSet<Int>()
        val count = mobi.resourceCount()
        for (index in 0 until count) {
            val bytes = runCatching { mobi.getResource(index).array() }.getOrNull() ?: continue
            if (imageExtension(bytes) != null) imageResources.add(index)
        }
        if (imageResources.isEmpty()) return emptyList()
        val ordered = readingOrderIndices(mobi).filter { it in imageResources }
        return mergeImageIndices(ordered, imageResources)
    }

    /** 正文引用按出现顺序（保留重复页）在前，未被引用的图片（封面/EXTH/CSS）追加在后。 */
    internal fun mergeImageIndices(ordered: List<Int>, imageResources: Collection<Int>): List<Int> {
        if (ordered.isEmpty()) return imageResources.toList()
        val referenced = ordered.toSet()
        return ordered + imageResources.filter { it !in referenced }
    }

    private fun readingOrderIndices(mobi: MobiBook): List<Int> {
        val html = StringBuilder()
        runCatching {
            when (mobi) {
                is KF8Book -> mobi.sections.forEach { html.append(mobi.getSectionText(it)) }
                is KF6Book -> mobi.sections.forEach { html.append(mobi.getSectionText(it)) }
            }
        }.onFailure {
            return emptyList()
        }
        return parseImageRefs(html.toString())
    }

    /** 从正文 HTML 的图片标签里按出现顺序提取图片资源下标；重复引用按出现次数保留。 */
    internal fun parseImageRefs(html: String): List<Int> {
        val indices = ArrayList<Int>()
        for (tag in imageTagRegex.findAll(html)) {
            val recindex = recindexRegex.find(tag.value)?.groupValues?.get(1)?.toIntOrNull()
            if (recindex != null) {
                if (recindex > 0) indices.add(recindex - 1)
                continue
            }
            val embed = kindleEmbedRegex.find(tag.value)?.groupValues?.get(1)?.toIntOrNull(32)
            if (embed != null && embed > 0) indices.add(embed - 1)
        }
        return indices
    }

    /** 根据文件头识别常见图片扩展名，非图片返回 null。 */
    internal fun imageExtension(bytes: ByteArray): String? {
        fun startsWith(vararg prefix: Int): Boolean =
            bytes.size >= prefix.size &&
                prefix.indices.all { (bytes[it].toInt() and 0xFF) == prefix[it] }

        return when {
            startsWith(0xFF, 0xD8, 0xFF) -> "jpg"
            startsWith(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) -> "png"
            startsWith(0x47, 0x49, 0x46, 0x38) -> "gif"
            startsWith(0x52, 0x49, 0x46, 0x46) && bytes.size >= 12 &&
                bytes[8].toInt() == 0x57 && bytes[9].toInt() == 0x45 &&
                bytes[10].toInt() == 0x42 && bytes[11].toInt() == 0x50 -> "webp"
            startsWith(0x42, 0x4D) -> "bmp"
            else -> null
        }
    }
}
