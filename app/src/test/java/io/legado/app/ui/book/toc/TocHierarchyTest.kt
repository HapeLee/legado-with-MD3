package io.legado.app.ui.book.toc

import io.legado.app.data.entities.BookChapter
import org.junit.Assert.assertEquals
import org.junit.Test

class TocHierarchyTest {

    @Test
    fun collapse_hidesOnlyDescendantsOfTheCollapsedNode() {
        val items = chapters().map {
            TocDomainItem(it, it.title, DownloadState.LOCAL)
        }

        val visible = filterCollapsedToc(items, setOf(1))

        assertEquals(listOf(0, 1, 5, 6), visible.map { it.chapter.index })
    }

    @Test
    fun nestedCollapse_keepsParentAndHidesNestedDescendants() {
        val items = chapters().map {
            TocDomainItem(it, it.title, DownloadState.LOCAL)
        }

        val visible = filterCollapsedToc(items, setOf(2))

        assertEquals(listOf(0, 1, 2, 4, 5, 6), visible.map { it.chapter.index })
    }

    @Test
    fun flatTxtVolumes_collapseUntilNextVolume() {
        val items = listOf(
            chapter(0, "第一卷", level = 0, isVolume = true),
            chapter(1, "第一章", level = 0),
            chapter(2, "第二章", level = 0),
            chapter(3, "第二卷", level = 0, isVolume = true),
            chapter(4, "第三章", level = 0),
        ).map { TocDomainItem(it, it.title, DownloadState.LOCAL) }

        assertEquals(listOf(0, 3, 4), filterCollapsedToc(items, setOf(0)).map { it.chapter.index })
    }

    @Test
    fun txtVolumesWithProperLevels_collapseUntilNextVolume() {
        val items = listOf(
            chapter(0, "第一卷", level = 0, isVolume = true),
            chapter(1, "第一章", level = 1),
            chapter(2, "第二章", level = 1),
            chapter(3, "第二卷", level = 0, isVolume = true),
            chapter(4, "第三章", level = 1),
        ).map { TocDomainItem(it, it.title, DownloadState.LOCAL) }

        assertEquals(listOf(0, 3, 4), filterCollapsedToc(items, setOf(0)).map { it.chapter.index })
    }

    @Test
    fun reverse_reversesSiblingsAtEveryLevelAndPreservesPreorder() {
        val reversed = chapters().reverseTocHierarchy()

        assertEquals(listOf(6, 5, 1, 4, 2, 3, 0), reversed.map { it.index })
        assertEquals(listOf(0, 0, 0, 1, 1, 2, 0), reversed.map { it.tocLevel })
    }

    @Test
    fun search_multilevelHitKeepsAncestorsDescendantsAndPrunesOtherBranches() {
        val items = chapters().map {
            TocDomainItem(it, it.title, DownloadState.LOCAL)
        }

        assertEquals(
            listOf(1, 2, 3),
            filterSearchedToc(items, "第一节").map { it.chapter.index },
        )
        assertEquals(
            listOf(1, 4),
            filterSearchedToc(items, "第二章").map { it.chapter.index },
        )
        assertEquals(
            listOf(1, 2, 3),
            filterSearchedToc(items, "第一章").map { it.chapter.index },
        )
        assertEquals(
            listOf(1, 2, 3, 4),
            filterSearchedToc(items, "第一卷").map { it.chapter.index },
        )
        assertEquals(emptyList<Int>(), filterSearchedToc(items, "不存在").map { it.chapter.index })
    }

    @Test
    fun flatTxtSearch_normalizesLevelsBeforeReverseAndKeepsOwningVolume() {
        val normalized = flatTxtChapters().normalizeFlatTocLevels()
        assertEquals(listOf(0, 0, 1, 1, 0, 1), normalized.map { it.tocLevel })
        val items = normalized.map {
            TocDomainItem(it, it.title, DownloadState.LOCAL)
        }

        assertEquals(
            listOf(1, 2),
            filterSearchedToc(items, "第一章").map { it.chapter.index },
        )
        assertEquals(
            listOf(4, 5),
            filterSearchedToc(items, "第三章").map { it.chapter.index },
        )
        assertEquals(
            listOf(4, 5),
            filterSearchedToc(items, "第二卷").map { it.chapter.index },
        )
        assertEquals(
            listOf(0),
            filterSearchedToc(items, "序章").map { it.chapter.index },
        )
    }

    @Test
    fun flatTxtSearch_afterReverseKeepsOwningVolumeAndPrefaceRoot() {
        val reversed = flatTxtChapters().normalizeFlatTocLevels().reverseTocHierarchy()
        assertEquals(listOf(4, 5, 1, 3, 2, 0), reversed.map { it.index })
        val items = reversed.map {
            TocDomainItem(it, it.title, DownloadState.LOCAL)
        }

        assertEquals(
            listOf(1, 2),
            filterSearchedToc(items, "第一章").map { it.chapter.index },
        )
        assertEquals(
            listOf(4, 5),
            filterSearchedToc(items, "第三章").map { it.chapter.index },
        )
        assertEquals(
            listOf(4, 5),
            filterSearchedToc(items, "第二卷").map { it.chapter.index },
        )
        assertEquals(
            listOf(0),
            filterSearchedToc(items, "序章").map { it.chapter.index },
        )
    }

    @Test
    fun search_blankQueryReturnsAllItems() {
        val items = chapters().map {
            TocDomainItem(it, it.title, DownloadState.LOCAL)
        }

        assertEquals(items, filterSearchedToc(items, " "))
    }

    private fun flatTxtChapters() = listOf(
        chapter(0, "序章", level = 0),
        chapter(1, "第一卷", level = 0, isVolume = true),
        chapter(2, "第一章", level = 0),
        chapter(3, "第二章", level = 0),
        chapter(4, "第二卷", level = 0, isVolume = true),
        chapter(5, "第三章", level = 0),
    )

    private fun chapters() = listOf(
        chapter(0, "序章", level = 0),
        chapter(1, "第一卷", level = 0, isVolume = true),
        chapter(2, "第一章", level = 1, isVolume = true),
        chapter(3, "第一节", level = 2),
        chapter(4, "第二章", level = 1),
        chapter(5, "番外", level = 0),
        chapter(6, "后记", level = 0),
    )

    private fun chapter(
        index: Int,
        title: String,
        level: Int,
        isVolume: Boolean = false,
    ) = BookChapter(
        url = index.toString(),
        title = title,
        index = index,
        isVolume = isVolume,
        tocLevel = level,
    )
}
