package io.legado.app.ui.book.changesource

import io.legado.app.domain.model.ChapterMatchMode
import io.legado.app.domain.model.ChangeSourceSortMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChangeSourceMenuTest {

    @Test
    fun `排序和章节对齐各自收进二级菜单并标记当前项`() {
        var chosenSort: ChangeSourceSortMode? = null
        var chosenMatch: ChapterMatchMode? = null
        val menu = buildChangeSourceMenu(
            checkAuthor = false,
            loadInfo = false,
            loadToc = false,
            loadWordCount = true,
            sortMode = ChangeSourceSortMode.WORD_COUNT_DESC,
            chapterMatchMode = ChapterMatchMode.PROGRESS,
            onCheckAuthorChange = {},
            onLoadInfoChange = {},
            onLoadTocChange = {},
            onLoadWordCountChange = {},
            onSortModeChange = { chosenSort = it },
            onChapterMatchModeChange = { chosenMatch = it },
            extraActions = listOf(
                io.legado.app.ui.widget.components.modalBottomSheet.SheetMenuAction(
                    id = "open_source_manage",
                    label = "书源管理",
                    onClick = {},
                )
            ),
        )

        val sort = menu.single { it.id == "sort" }
        assertEquals("排序：字数从多到少", sort.label)
        assertEquals(
            listOf("默认规则", "字数从多到少", "延时从少到多", "名称 A-Z"),
            sort.children.map { it.label },
        )
        assertEquals(
            4,
            sort.children.count { it.checked != null },
        )
        assertEquals(1, sort.children.count { it.checked == true })

        val chapterMatch = menu.single { it.id == "chapter_match" }
        assertEquals("章节对齐：目录进度", chapterMatch.label)
        assertEquals(listOf("目录进度", "章节标题"), chapterMatch.children.map { it.label })
        assertEquals(1, chapterMatch.children.count { it.checked == true })

        sort.children.single { it.label == "延时从少到多" }.onClick()
        chapterMatch.children.single { it.label == "章节标题" }.onClick()
        assertEquals(ChangeSourceSortMode.RESPOND_TIME_ASC, chosenSort)
        assertEquals(ChapterMatchMode.TITLE, chosenMatch)

        val manage = menu.single { it.id == "open_source_manage" }
        assertTrue(manage.dividerBefore)
        assertTrue(manage.children.isEmpty())
        assertTrue(sort.dividerBefore)
    }
}