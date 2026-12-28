package io.legado.app.data.entities

import android.content.Context
import android.os.Parcelable
import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Ignore
import androidx.room.Index
import androidx.room.PrimaryKey
import io.legado.app.R
import io.legado.app.constant.BookType
import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonObject
import kotlinx.parcelize.IgnoredOnParcel
import kotlinx.parcelize.Parcelize

private val legacyWordCount = Regex("字数：\\s*(\\d+)")
private val inlineWordCount = Regex("\\s*·\\s*字数：(\\d+)\\s*$")

@Parcelize
@Entity(
    tableName = "searchBooks",
    indices = [(Index(value = ["bookUrl"], unique = true)),
        (Index(value = ["origin"], unique = false))],
    foreignKeys = [(ForeignKey(
        entity = BookSource::class,
        parentColumns = ["bookSourceUrl"],
        childColumns = ["origin"],
        onDelete = ForeignKey.CASCADE
    ))]
)
data class SearchBook(
    @PrimaryKey
    override var bookUrl: String = "",
    /** 书源 */
    var origin: String = "",
    var originName: String = "",
    /** BookType */
    var type: Int = BookType.text,
    override var name: String = "",
    override var author: String = "",
    override var kind: String? = null,
    var coverUrl: String? = null,
    var intro: String? = null,
    override var wordCount: String? = null,
    var latestChapterTitle: String? = null,
    /** 目录页Url (toc=table of Contents) */
    var tocUrl: String = "",
    var time: Long = System.currentTimeMillis(),
    override var variable: String? = null,
    var originOrder: Int = 0,
    var chapterWordCountText: String? = null,
    @ColumnInfo(defaultValue = "-1")
    var chapterWordCount: Int = -1,
    @ColumnInfo(defaultValue = "-1")
    var respondTime: Int = -1
) : Parcelable, BaseBook, Comparable<SearchBook> {

    init {
        kind = kind?.take(1000)
        intro = intro?.take(5000)
        latestChapterTitle = latestChapterTitle?.take(200)
    }

    @Ignore
    @IgnoredOnParcel
    override var infoHtml: String? = null

    @Ignore
    @IgnoredOnParcel
    override var tocHtml: String? = null

    /** 换源搜索时目标书源目录总章节数（不持久化，仅本次会话展示）。 */
    @Ignore
    @IgnoredOnParcel
    var tocChapterCount: Int = -1

    /** 换源搜索时按当前章节对齐到的目标章节下标（不持久化）。 */
    @Ignore
    @IgnoredOnParcel
    var matchedChapterIndex: Int = -1

    @Ignore
    @IgnoredOnParcel
    var matchedChapterTitle: String? = null

    @Ignore
    @IgnoredOnParcel
    var chapterMatchByTitle: Boolean = false

    fun needsChapterWordCountRefresh(): Boolean {
        normalizeLegacyChapterText()
        return chapterWordCountText.isNullOrBlank() || chapterWordCount < 0
    }

    override fun equals(other: Any?) = other is SearchBook && other.bookUrl == bookUrl

    override fun hashCode() = bookUrl.hashCode()

    override fun compareTo(other: SearchBook): Int {
        return other.originOrder - this.originOrder
    }

    @delegate:Transient
    @delegate:Ignore
    @IgnoredOnParcel
    override val variableMap: HashMap<String, String> by lazy {
        GSON.fromJsonObject<HashMap<String, String>>(variable).getOrNull() ?: HashMap()
    }

    @delegate:Transient
    @delegate:Ignore
    @IgnoredOnParcel
    val origins: LinkedHashSet<String> by lazy { linkedSetOf(origin) }

    fun addOrigin(origin: String) {
        origins.add(origin)
    }

    fun getDisplayLastChapterTitle(): String {
        latestChapterTitle?.let {
            if (it.isNotEmpty()) {
                return it
            }
        }
        return "无最新章节"
    }

    fun trimIntro(context: Context): String {
        val trimIntro = intro?.trim()
        return if (trimIntro.isNullOrEmpty()) {
            context.getString(R.string.intro_show_null)
        } else {
            context.getString(R.string.intro_show, trimIntro)
        }
    }

    fun releaseHtmlData() {
        infoHtml = null
        tocHtml = null
    }

    /**
     * 兼容第一阶段持久化的「匹配：章节标题 / 目录进度」文本：
     * 去掉每本书源下的匹配模式说明，只保留章节定位与字数信息。
     */
    fun normalizeLegacyChapterText() {
        val raw = chapterWordCountText ?: return
        val normalized = when {
            raw.contains("\n匹配：") -> {
                val firstLine = raw.substringBefore('\n').trimEnd()
                val matchLine = raw.substringAfter('\n')
                val wordCountValue = legacyWordCount
                    .find(matchLine)?.groupValues?.getOrNull(1)?.toIntOrNull()
                val failed = matchLine.contains("获取字数失败") || matchLine.contains("字数获取失败")
                buildString {
                    append(firstLine)
                    when {
                        wordCountValue != null -> append("\n字数：").append(wordCountValue)
                        failed -> append("\n字数获取失败")
                    }
                }
            }

            raw.contains('\n') -> raw

            else -> {
                val wordCountMatch = inlineWordCount.find(raw)
                val failedSuffix = " · 字数获取失败"
                when {
                    wordCountMatch != null -> {
                        val value = wordCountMatch.groupValues[1]
                        raw.substring(0, wordCountMatch.range.first).trimEnd() + "\n字数：" + value
                    }

                    raw.endsWith(failedSuffix) -> {
                        raw.removeSuffix(failedSuffix).trimEnd() + "\n字数获取失败"
                    }

                    else -> raw
                }
            }
        }
        if (normalized != raw) chapterWordCountText = normalized
    }

    fun primaryStr(): String {
        return origin + bookUrl
    }

    fun sameBookTypeLocal(bookType: Int): Boolean {
        return type and BookType.allBookTypeLocal == bookType and BookType.allBookTypeLocal
    }

    fun toBook() = Book(
        name = name,
        author = author,
        kind = kind,
        bookUrl = bookUrl,
        origin = origin,
        originName = originName,
        type = type,
        wordCount = wordCount,
        latestChapterTitle = latestChapterTitle,
        coverUrl = coverUrl,
        intro = intro,
        listIntro = intro,
        tocUrl = tocUrl,
        originOrder = originOrder,
        variable = variable
    ).apply {
        this.infoHtml = this@SearchBook.infoHtml
        this.tocHtml = this@SearchBook.tocHtml
    }
}
