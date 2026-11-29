package io.legado.app.help.book

import android.app.Application
import io.legado.app.data.entities.BookChapter
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import splitties.init.injectAsAppCtx

/**
 * 目录整表替换后的进度重定位。
 *
 * 阅读页的 `ReadBook.relocateDurChapter`、换源、加架共用 [BookHelp.getDurChapter]，
 * 所以这里锁的是「同一本书在不同入口得到同一个位置」这条约定，而不是某一个调用点。
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [26])
class BookHelpDurChapterTest {

    @Before
    fun setUp() {
        RuntimeEnvironment.getApplication().injectAsAppCtx()
    }

    private fun toc(vararg titles: String): List<BookChapter> =
        titles.mapIndexed { index, title ->
            BookChapter(
                url = "https://example.com/chapter/$index",
                title = title,
                index = index,
            )
        }

    /** 普通目录：第 N 章，标题带正文名。 */
    private fun numberedToc(start: Int, count: Int): List<String> =
        (start until start + count).map { "第${it}章 风起云涌$it" }

    @Test
    fun insertingThreeChaptersBeforeKeepsTheSameTitle() {
        val newTitles = buildList {
            add("第1章 前传一")
            add("第2章 前传二")
            add("第3章 前传三")
            addAll(numberedToc(1, 200))
        }
        // 原第 101 章在新的目录里挪到了 index 103。
        val relocated = BookHelp.getDurChapter(
            oldDurChapterIndex = 100,
            oldDurChapterName = "第101章 风起云涌101",
            newChapterList = toc(*newTitles.toTypedArray()),
            oldChapterListSize = 200,
        )

        assertEquals(103, relocated)
    }

    @Test
    fun insertingAVolumeBeforeCurrentChapterFollowsTheTitle() {
        val newTitles = buildList {
            addAll(numberedToc(1, 20))
            add("第一卷 风起云涌")
            addAll(numberedToc(21, 80))
        }
        val relocated = BookHelp.getDurChapter(
            oldDurChapterIndex = 20,
            oldDurChapterName = "第21章 风起云涌21",
            newChapterList = toc(*newTitles.toTypedArray()),
            oldChapterListSize = 100,
        )

        assertEquals(21, relocated)
    }

    /**
     * 标题只有「第N章」的源：去掉「第N章」之后标题为空，不能再拿相似度去匹配，
     * 必须落到章号比对上。这是自建「去前缀 + Levenshtein」方案最容易错的一类目录。
     */
    @Test
    fun titleWithoutBodyStillMatchesByChapterNumber() {
        val newTitles = (1..5).map { "第${it}章" } + (1..100).map { "第${it}章" }
        val relocated = BookHelp.getDurChapter(
            oldDurChapterIndex = 50,
            oldDurChapterName = "第51章",
            newChapterList = toc(*newTitles.toTypedArray()),
            oldChapterListSize = 100,
        )

        // 前插 5 章后，原来的第 51 章在 index 55。
        assertEquals(55, relocated)
    }

    /**
     * 同一本书正文名完全一致、只有章号不同（很常见：`第N章 风起云涌`）。
     *
     * 修复前：`JaccardSimilarity` 比的是字符集合，窗口里凡是同字符集的章相似度都是 1.0，
     * 第一个撞上的（第 88 章）直接胜出——读者被从 100 章送到 88 章。这条用例把它钉住。
     */
    @Test
    fun sameBodyTitlesDifferingOnlyByChapterNumberUseTheChapterNumber() {
        val newTitles = buildList {
            add("第1章 前传一")
            add("第2章 前传二")
            add("第3章 前传三")
            addAll((1..200).map { "第${it}章 风起云涌" })
        }
        val relocated = BookHelp.getDurChapter(
            oldDurChapterIndex = 100,
            oldDurChapterName = "第101章 风起云涌",
            newChapterList = toc(*newTitles.toTypedArray()),
            oldChapterListSize = 200,
        )

        assertEquals(103, relocated)
    }

    @Test
    fun completelyRenamedTocFallsBackToTheOldIndex() {
        val renamed = (1..200).map { "Chapter $it" }
        val relocated = BookHelp.getDurChapter(
            oldDurChapterIndex = 100,
            oldDurChapterName = "第101章 风起云涌101",
            newChapterList = toc(*renamed.toTypedArray()),
            oldChapterListSize = 200,
        )

        // 匹配不上时保持原序号，不能因为「猜」把读者送到更远的地方。
        assertEquals(100, relocated)
    }

    @Test
    fun shrinkingTocClampsToTheLastChapter() {
        val relocated = BookHelp.getDurChapter(
            oldDurChapterIndex = 100,
            oldDurChapterName = "第101章 风起云涌101",
            newChapterList = toc(*numberedToc(1, 60).toTypedArray()),
            oldChapterListSize = 200,
        )

        assertEquals(59, relocated)
    }

    @Test
    fun emptyTocKeepsTheOldIndex() {
        val relocated = BookHelp.getDurChapter(
            oldDurChapterIndex = 100,
            oldDurChapterName = "第101章 风起云涌101",
            newChapterList = emptyList(),
            oldChapterListSize = 200,
        )

        assertEquals(100, relocated)
    }
}
