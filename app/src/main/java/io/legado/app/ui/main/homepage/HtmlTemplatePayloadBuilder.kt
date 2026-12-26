package io.legado.app.ui.main.homepage

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import com.google.gson.JsonNull
import com.google.gson.JsonParser
import io.legado.app.data.repository.BookmarkRepository
import io.legado.app.data.repository.ReadRecordRepository
import io.legado.app.domain.gateway.HomeDashboardGateway
import io.legado.app.domain.model.DEFAULT_DAILY_READING_GOAL_MINUTES
import io.legado.app.domain.model.MAX_DAILY_READING_GOAL_MINUTES
import io.legado.app.help.coil.CoverFileCache
import io.legado.app.utils.GSON
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

internal const val HTML_READING_DATA_KEY = "allowReadingData"

internal fun htmlReadingDataAllowed(layoutConfig: String?): Boolean {
    if (layoutConfig.isNullOrBlank()) return false
    return runCatching {
        val value = JsonParser.parseString(layoutConfig).asJsonObject
            .getAsJsonPrimitive(HTML_READING_DATA_KEY)
        value != null && value.isBoolean && value.asBoolean
    }.getOrDefault(false)
}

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
            .filter { !it.isPrivate && !it.bookUrl.isNullOrBlank() }
        val totalReadMillis = readRecordRepository.getTotalReadTime().first()
        val details = readRecordRepository.getAllRecordDetails().first()
        val latestBookmark = bookmarkRepository.getLatestForHomepageTemplate()
        val noteCount = bookmarkRepository.countForHomepageTemplate()
        val dailyGoal = homeDashboardGateway.observeDailyGoal(DEFAULT_DAILY_READING_GOAL_MINUTES)
            .first().coerceIn(1, MAX_DAILY_READING_GOAL_MINUTES)
        val now = LocalDateTime.now()
        val generatedAt = now.format(TIMESTAMP_FORMAT)
        val today = now.toLocalDate().toString()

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
                "cover" to (cover ?: JsonNull.INSTANCE),
                "image" to (cover ?: JsonNull.INSTANCE),
                "type" to "txt",
                "rating" to JsonNull.INSTANCE,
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
        val readTimeByDay = details.filter { it.date.isNotBlank() }
            .groupingBy { it.date }
            .fold(0L) { total, detail -> total + detail.readTime }
        val totalDays = readTimeByDay.size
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
        val maxDay = readTimeByDay.maxByOrNull { it.value }
        val todayMs = readTimeByDay[today] ?: 0L
        val todayWords = details.filter { it.date == today }.sumOf { it.readWords }
        val wordsPerMinute = if (totalMinutes > 0) (totalWords / totalMinutes.toFloat()).roundToInt() else 0
        val finishedCount = items.count {
            (it["readStatus"] as? String) == "finished"
        }
        // 「年度目标本数」目前没有对应的用户设置，这里给的是占位默认值。
        val goalBooks = DEFAULT_GOAL_BOOKS

        // 真实笔记：取最近一条公开书籍的书签
        val noteDescription = latestBookmark?.content
            ?.takeIf { it.isNotBlank() }
            ?: latestBookmark?.bookText?.takeIf { it.isNotBlank() }
        val noteText = noteDescription.orEmpty().take(MAX_NOTE_LENGTH)
        val noteComment = ""
        val noteSections = if (noteText.isNotBlank()) {
            listOf(mapOf("type" to "text", "text" to noteText))
        } else {
            emptyList<Any>()
        }
        val noteMap = mapOf(
            "description" to noteText,
            "content" to noteText,
            "comment" to noteComment,
            "commentSegments" to noteSections,
            "sections" to noteSections,
            "sectionName" to (latestBookmark?.chapterName ?: ""),
            "createAt" to (latestBookmark?.time?.let {
                Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).format(NOTE_TIMESTAMP_FORMAT)
            } ?: generatedAt),
            "createdAt" to generatedAt,
            "author" to "Legado",
        )
        val reviewMap = mapOf(
            "content" to noteText,
            "text" to noteText,
            "createdAt" to generatedAt,
            "author" to "Legado",
            // 本地没有书评评分数据，输出 null 由模板自行兜底，而不是编一个 5 分。
            "rating" to JsonNull.INSTANCE,
        )

        GSON.toJson(
            mapOf(
                "type" to "bookList",
                "generatedAt" to generatedAt,
                "profile" to mapOf(
                    "name" to "Legado",
                    "bio" to "让阅读留下形状",
                    "avatar" to JsonNull.INSTANCE,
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
                    "fontFamily" to JsonNull.INSTANCE,
                    "backgroundImage" to JsonNull.INSTANCE,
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
                    "cover" to (items.firstNotNullOfOrNull { it["cover"] as? String } ?: JsonNull.INSTANCE),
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
                    "cover" to (firstBook["cover"] ?: JsonNull.INSTANCE),
                    "image" to (firstBook["cover"] ?: JsonNull.INSTANCE),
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
                    "noteCount" to noteCount,
                    "review" to "",
                    "wordsPerMinute" to wordsPerMinute,
                    "maxDayReadMinutes" to ((maxDay?.value ?: 0L) / 60_000L),
                    "maxDayReadSecondsDate" to (maxDay?.key ?: ""),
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
                    "goalWords" to DEFAULT_GOAL_WORDS,
                    "goalMinutes" to dailyGoal,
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
                        "image" to JsonNull.INSTANCE, "width" to 390, "height" to 844),
                    mapOf("id" to "s2", "page" to "reader", "label" to "阅读页", "detail" to "", "darkMode" to false,
                        "image" to JsonNull.INSTANCE, "width" to 390, "height" to 844),
                    mapOf("id" to "s3", "page" to "bookshelf", "label" to "书架", "detail" to "", "darkMode" to false,
                        "image" to JsonNull.INSTANCE, "width" to 390, "height" to 844),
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
            val bitmap = decodeCoverThumbnail(file) ?: return@runCatching null
            try {
                val output = ByteArrayOutputStream()
                for (quality in listOf(78, 58, 38)) {
                    output.reset()
                    if (bitmap.compress(Bitmap.CompressFormat.JPEG, quality, output) &&
                        output.size() <= MAX_THUMBNAIL_BYTES
                    ) {
                        val base64 = Base64.encodeToString(output.toByteArray(), Base64.NO_WRAP)
                        return@runCatching "data:image/jpeg;base64,$base64"
                    }
                }
                null
            } finally {
                bitmap.recycle()
            }
        }.getOrNull()
    }

    private fun decodeCoverThumbnail(file: File): Bitmap? {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, options)
        if (options.outWidth <= 0 || options.outHeight <= 0) return null
        val longestSide = maxOf(options.outWidth, options.outHeight)
        options.inSampleSize = Integer.highestOneBit((longestSide / THUMBNAIL_SIZE).coerceAtLeast(1))
        options.inJustDecodeBounds = false
        return BitmapFactory.decodeFile(file.path, options)?.let { bitmap ->
            val size = maxOf(bitmap.width, bitmap.height)
            if (size <= THUMBNAIL_SIZE) return@let bitmap
            try {
                val scale = THUMBNAIL_SIZE.toFloat() / size
                Bitmap.createScaledBitmap(
                    bitmap,
                    (bitmap.width * scale).roundToInt().coerceAtLeast(1),
                    (bitmap.height * scale).roundToInt().coerceAtLeast(1),
                    true,
                )
            } finally {
                bitmap.recycle()
            }
        }
    }

    private companion object {
        val TIMESTAMP_FORMAT = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss", Locale.ROOT)
        val NOTE_TIMESTAMP_FORMAT = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm", Locale.ROOT)
        const val RECENT_BOOK_LIMIT = 12
        const val MAX_COVER_BYTES = 512L * 1024L
        const val THUMBNAIL_SIZE = 256
        const val MAX_THUMBNAIL_BYTES = 12 * 1024
        const val MAX_NOTE_LENGTH = 4096

        /** 每日目标字数的占位默认值；本地暂无该设置项。 */
        const val DEFAULT_GOAL_WORDS = 10000

        /** 年度目标本数的占位默认值；本地暂无该设置项。 */
        const val DEFAULT_GOAL_BOOKS = 20
        const val PAPER_BACKGROUND = "#f4efe6"
        const val PAPER_TEXT = "#2f2a24"
        const val PAPER_ACCENT = "#a85d3d"
    }
}
