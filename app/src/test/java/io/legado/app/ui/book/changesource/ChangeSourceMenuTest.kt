package io.legado.app.ui.book.changesource

import io.legado.app.R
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
            resolve = { id ->
                when (id) {
                    R.string.change_source_sort -> "Sort %s"
                    R.string.change_source_match -> "Match %s"
                    else -> id.toString()
                }
            },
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
        assertEquals("Sort ${R.string.change_source_word_desc}", sort.label)
        assertEquals(
            listOf(R.string.sort_default, R.string.change_source_word_desc,
                R.string.change_source_delay_asc, R.string.sort_name_asc).map { it.toString() },
            sort.children.map { it.label },
        )
        assertEquals(
            4,
            sort.children.count { it.checked != null },
        )
        assertEquals(1, sort.children.count { it.checked == true })

        val chapterMatch = menu.single { it.id == "chapter_match" }
        assertEquals("Match ${R.string.change_source_toc_progress}", chapterMatch.label)
        assertEquals(listOf(R.string.change_source_toc_progress.toString(), R.string.event_chapter_title.toString()),
            chapterMatch.children.map { it.label })
        assertEquals(1, chapterMatch.children.count { it.checked == true })

        sort.children.single { it.label == R.string.change_source_delay_asc.toString() }.onClick()
        chapterMatch.children.single { it.label == R.string.event_chapter_title.toString() }.onClick()
        assertEquals(ChangeSourceSortMode.RESPOND_TIME_ASC, chosenSort)
        assertEquals(ChapterMatchMode.TITLE, chosenMatch)

        val manage = menu.single { it.id == "open_source_manage" }
        assertTrue(manage.dividerBefore)
        assertTrue(manage.children.isEmpty())
        assertTrue(sort.dividerBefore)
    }
}
