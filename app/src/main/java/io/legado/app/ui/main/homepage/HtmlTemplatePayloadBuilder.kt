package io.legado.app.ui.main.homepage

import android.util.Base64
import io.legado.app.data.repository.BookmarkRepository
import io.legado.app.data.repository.ReadRecordRepository
import io.legado.app.domain.gateway.HomeDashboardGateway
import io.legado.app.help.coil.CoverFileCache
import io.legado.app.utils.GSON
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 为首页自定义 HTML 模块构建 Reeden 分享模板契约的真实 payload。
 *
 * 数据全部来自本地阅读记录、书架与书签，不访问网络。
 *
 * 关键点：用户可粘贴任意 Reeden 风格模板，不同模板类型读取的字段完全不同
 * （bookList / statistics / dailyGoal / yearlyGoal / myReading / review / note /
 * themePreview / characterChat / characterRelation / cover）。因此这里一次性生成
 * **所有类型的字段超集**，每套字段都填真实数据；模板只读取自己需要的那部分，
 * 无需依赖模板 type 解析是否准确。
 */
class HtmlTemplatePayloadBuilder(
    private val homeDashboardGateway: HomeDashboardGateway,
    private val readRecordRepository: ReadRecordRepository,
    private val bookmarkRepository: BookmarkRepository,
) {

    suspend fun build(): String = withContext(Dispatchers.IO) {
        val recentBooks = homeDashboardGateway.observeRecentBooks(RECENT_BOOK_LIMIT)
            .first()
            .filterNot { it.isPrivate }
        val totalReadMillis = readRecordRepository.getTotalReadTime().first()
        val details = readRecordRepository.getAllRecordDetails().first()
        val bookmarks = runCatching { bookmarkRepository.getAll() }.getOrDefault(emptyList())
        val generatedAt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date())
        val today = generatedAt.take(10)

        val items = recentBooks.mapIndexed { index, book ->
            val progress = book.chapterProgress
                ?.let { (it * 100).roundToInt() }
                ?.coerceIn(0, 100)
                ?: 0
            val finished = progress >= 100
            val cover = coverDataUri(book.coverPath, book.bookUrl)
            mapOf(
                "id" to (book.bookUrl ?: "recent_$index"),
                "title" to book.name,
                "name" to book.name,
                "author" to book.author,
                "cover" to cover,
                "image" to cover,
                "type" to "txt",
                "rating" to null,
                "characters" to "",
                "description" to (book.chapterTitle?.let { "读到：$it" } ?: "最近阅读"),
                "tags" to listOf(mapOf("name" to if (finished) "已读完" else "在读")),
                "createAt" to generatedAt,
                "date" to today,
                "readStatus" to if (finished) "finished" else "reading",
                "status" to if (finished) "finished" else "reading",
                "readStatusText" to if (finished) "已读完" else "在读",
                "readProgressPercentText" to "$progress%",
                "readProgressPercent" to (progress / 100f),
                "readProgressText" to "$progress%",
                "wordCountText" to "",
                "wordCount" to 0,
                "chapterTitle" to (book.chapterTitle ?: ""),
            )
        }

        val firstBook = items.firstOrNull() ?: emptyMap()
        val totalWords = details.sumOf { it.readWords }
        val totalDays = details.map { it.date }.distinct().count { it.isNotBlank() }
        val totalMinutes = (totalReadMillis / 60_000L)

        // 按月统计阅读时长（statistics.monthlyRecords）
        val monthlyRecords = details
            .groupBy { it.date.take(7) }
            .filterKeys { it.isNotBlank() }
            .toSortedMap()
            .map { (month, records) ->
                mapOf(
                    "key" to month,
                    "month" to (month.takeLast(2).toIntOrNull() ?: 0),
                    "readMinutes" to (records.sumOf { it.readTime } / 60_000L),
                )
            }
        val maxDay = details.maxByOrNull { it.readTime }
        val todayMs = details.filter { it.date == today }.sumOf { it.readTime }
        val todayWords = details.filter { it.date == today }.sumOf { it.readWords }
        val wordsPerMinute = if (totalMinutes > 0) (totalWords / totalMinutes.toFloat()).roundToInt() else 0
        val finishedCount = items.count {
            (it["readStatus"] as? String) == "finished"
        }
        val goalBooks = 20

        // 真实笔记：取最近一条书签
        val latestBookmark = bookmarks.maxByOrNull { it.time }
        val noteDescription = latestBookmark?.content
            ?.takeIf { it.isNotBlank() }
            ?: latestBookmark?.bookText?.takeIf { it.isNotBlank() }
            ?: ""
        val noteComment = ""
        val noteSections = if (noteDescription.isNotBlank()) {
            listOf(mapOf("type" to "text", "text" to noteDescription))
        } else {
            emptyList<Any>()
        }
        val noteMap = mapOf(
            "description" to noteDescription,
            "content" to noteDescription,
            "comment" to noteComment,
            "commentSegments" to noteSections,
            "sections" to noteSections,
            "sectionName" to (latestBookmark?.chapterName ?: ""),
            "createAt" to (latestBookmark?.time?.let {
                SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(it))
            } ?: generatedAt),
            "createdAt" to generatedAt,
            "author" to "Legado",
        )
        val reviewMap = mapOf(
            "content" to noteDescription,
            "text" to noteDescription,
            "createdAt" to generatedAt,
            "author" to "Legado",
            "rating" to 5.0,
        )

        GSON.toJson(
            mapOf(
                "type" to "bookList",
                "generatedAt" to generatedAt,
                "profile" to mapOf(
                    "name" to "Legado",
                    "bio" to "让阅读留下形状",
                    "avatar" to null,
                ),
                "appearance" to mapOf(
                    "colorTheme" to mapOf(
                        "backgroundColor" to PAPER_BACKGROUND,
                        "textColor" to PAPER_TEXT,
                        "mutedColor" to PAPER_ACCENT,
                    ),
                    "backgroundColor" to PAPER_BACKGROUND,
                    "textColor" to PAPER_TEXT,
                    "mutedColor" to PAPER_ACCENT,
                    "accent" to PAPER_ACCENT,
                    "fontFamily" to null,
                    "backgroundImage" to null,
                    "backgroundCssSize" to "cover",
                    "backgroundMaskOpacity" to 0.72,
                    "bgColor" to PAPER_BACKGROUND,
                    "bgOpacity" to 0.72,
                    "showCover" to true,
                    "hideComment" to false,
                ),
                // ---- bookList ----
                "bookList" to mapOf(
                    "id" to "recent_books",
                    "name" to "深夜书房私藏书单",
                    "title" to "深夜书房私藏书单",
                    "description" to "收录最近翻阅的 ${items.size} 本书，滑动感受 3D 书封质感。",
                    "theme" to "深夜书房",
                    "createAt" to generatedAt,
                    "shareText" to "最近在读，{%title%}",
                    "cover" to items.firstNotNullOfOrNull { it["cover"] as? String },
                    "items" to items,
                    "books" to items,
                ),
                "books" to items,
                "cards" to items,
                "gallery" to items,
                "list" to items,
                "book" to firstBook,
                "cover" to mapOf(
                    "title" to (firstBook["title"] ?: ""),
                    "author" to (firstBook["author"] ?: ""),
                    "cover" to firstBook["cover"],
                    "image" to firstBook["cover"],
                ),
                // ---- myReading ----
                "myReading" to mapOf(
                    "totalCount" to recentBooks.size,
                    "finishedCount" to finishedCount,
                    "displayCount" to items.size,
                    "goalBooks" to goalBooks,
                    "books" to items,
                    "items" to items,
                    "title" to "我的阅读足迹",
                    "subtitle" to "最近翻阅的 ${items.size} 本书",
                ),
                // ---- statistics ----
                "statistics" to mapOf(
                    "totalMinutes" to totalMinutes,
                    "totalWords" to totalWords,
                    "totalDays" to totalDays,
                    "noteCount" to bookmarks.size,
                    "review" to "",
                    "wordsPerMinute" to wordsPerMinute,
                    "maxDayReadMinutes" to ((maxDay?.readTime ?: 0L) / 60_000L),
                    "maxDayReadSecondsDate" to (maxDay?.date ?: ""),
                    "monthlyRecords" to monthlyRecords,
                    "readMinutes" to totalMinutes,
                    "allTimeMinutes" to totalMinutes,
                    "yearlyMinutes" to details.filter { it.date.startsWith(today.take(4)) }
                        .sumOf { it.readTime } / 60_000L,
                ),
                // ---- dailyGoal ----
                "goal" to mapOf(
                    "todayWords" to todayWords,
                    "todayMinutes" to (todayMs / 60_000L),
                    "goalWords" to 10000,
                    "goalMinutes" to 30,
                    "isPrivateMode" to false,
                    "goalBooks" to goalBooks,
                    "yearlyBooks" to items.filter { (it["readStatus"] as? String) == "finished" },
                    "yearlyMinutes" to details.filter { it.date.startsWith(today.take(4)) }
                        .sumOf { it.readTime } / 60_000L,
                    "allTimeMinutes" to totalMinutes,
                    "totalMinutes" to totalMinutes,
                    "motto" to "每天读一点，也是在和喧嚣保持距离。",
                ),
                // ---- review / note ----
                "review" to reviewMap,
                "note" to noteMap,
                // ---- themePreview ----
                "theme" to mapOf(
                    "name" to "Legado · MD3",
                    "author" to "Legado",
                    "description" to "阅读，让时间留下形状。",
                    "colors" to mapOf(
                        "background" to PAPER_BACKGROUND,
                        "card" to "#e8e0d2",
                        "primary" to PAPER_ACCENT,
                        "reader" to PAPER_BACKGROUND,
                        "readerText" to PAPER_TEXT,
                    ),
                ),
                "screens" to listOf(
                    mapOf("id" to "s1", "page" to "home", "label" to "首页", "detail" to "", "darkMode" to false,
                        "image" to null, "width" to 390, "height" to 844),
                    mapOf("id" to "s2", "page" to "reader", "label" to "阅读页", "detail" to "", "darkMode" to false,
                        "image" to null, "width" to 390, "height" to 844),
                    mapOf("id" to "s3", "page" to "bookshelf", "label" to "书架", "detail" to "", "darkMode" to false,
                        "image" to null, "width" to 390, "height" to 844),
                ),
                // ---- characterChat / characterRelation ----
                "characterChat" to mapOf(
                    "messages" to emptyList<Any>(),
                    "characters" to emptyList<Any>(),
                ),
                "relationGraph" to mapOf(
                    "nodes" to emptyList<Any>(),
                    "relations" to emptyList<Any>(),
                ),
                // ---- params：3D 画廊系列统一读取 ----
                "params" to mapOf(
                    "layout" to "coverflow",
                    "theme" to "dark",
                    "angle" to 45,
                    "depth" to 120,
                    "pitch" to -4,
                    "showCaptions" to true,
                    "showControls" to true,
                    "showCover" to true,
                    "autoplay" to true,
                    "showSwatches" to true,
                    "subtitle" to "左右滑动或点击封面切换 · 3D 书单展厅",
                    "title" to "我的阅读足迹",
                    "motto" to "每天读一点，也是在和喧嚣保持距离。",
                ),
            )
        )
    }

    /** 把本地封面文件转成 data URI，WebView 禁用网络时也能显示真实书封。 */
    private fun coverDataUri(coverPath: String?, bookUrl: String?): String? {
        val file = coverPath
            ?.takeIf { it.isNotBlank() && !it.equals("use_default_cover", ignoreCase = true) }
            ?.let { path ->
                if (path.startsWith("http://", true) || path.startsWith("https://", true)) {
                    null
                } else {
                    File(path).takeIf { it.isFile }
                }
            }
            ?: bookUrl?.let { CoverFileCache.readByBookUrl(it) }
            ?: coverPath?.takeIf { it.startsWith("http://", true) || it.startsWith("https://", true) }
                ?.let { CoverFileCache.read(it) }
            ?: return null

        return runCatching {
            if (!file.isFile || file.length() == 0L || file.length() > MAX_COVER_BYTES) {
                return@runCatching null
            }
            val mime = when (file.extension.lowercase(Locale.getDefault())) {
                "png" -> "image/png"
                "webp" -> "image/webp"
                "gif" -> "image/gif"
                else -> "image/jpeg"
            }
            val base64 = Base64.encodeToString(file.readBytes(), Base64.NO_WRAP)
            "data:$mime;base64,$base64"
        }.getOrNull()
    }

    private companion object {
        const val RECENT_BOOK_LIMIT = 12
        const val MAX_COVER_BYTES = 512L * 1024L
        const val PAPER_BACKGROUND = "#f4efe6"
        const val PAPER_TEXT = "#2f2a24"
        const val PAPER_ACCENT = "#a85d3d"
    }
}
