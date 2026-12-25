package io.legado.app.ui.book.changesource

import io.legado.app.data.entities.SearchBook
import io.legado.app.domain.model.ChangeSourceSortMode
import kotlinx.collections.immutable.toImmutableList
import org.junit.Assert.assertEquals
import org.junit.Test

class ChangeSourceSortTest {

    private fun row(
        name: String,
        wordCount: Int = -1,
        respondTime: Int = -1,
        originOrder: Int = 0,
        bookUrl: String = "https://example.com/$name",
    ) = ChangeSourceRow(
        SearchBook(
            bookUrl = bookUrl,
            origin = "origin-$name",
            originName = name,
            name = "测试书",
            author = "测试作者",
            chapterWordCount = wordCount,
            respondTime = respondTime,
            originOrder = originOrder,
        )
    )

    private fun sort(
        rows: List<ChangeSourceRow>,
        mode: ChangeSourceSortMode,
        loadWordCount: Boolean = true,
    ): List<String> = sortChangeSourceRows(
        rows = rows.toImmutableList(),
        loadWordCount = loadWordCount,
        sortMode = mode,
        chapter = true,
        bookScore = { 0 },
        sourceScore = { 0 },
    ).map { it.book.originName }

    @Test
    fun `默认规则保持原有字数优先和书源顺序`() {
        val rows = listOf(
            row("B", wordCount = 1000, originOrder = 2),
            row("A", wordCount = 5000, originOrder = 1),
            row("C", wordCount = -1, originOrder = 0),
        )
        assertEquals(listOf("A", "B", "C"), sort(rows, ChangeSourceSortMode.DEFAULT))
        assertEquals(listOf("C", "A", "B"), sort(rows, ChangeSourceSortMode.DEFAULT, loadWordCount = false))
    }

    @Test
    fun `字数从多到少把未知字数排到最后`() {
        val rows = listOf(
            row("未知", wordCount = -1, originOrder = 0),
            row("少", wordCount = 100, originOrder = 1),
            row("多", wordCount = 9000, originOrder = 2),
        )
        assertEquals(listOf("多", "少", "未知"), sort(rows, ChangeSourceSortMode.WORD_COUNT_DESC))
    }

    @Test
    fun `延时从少到多把未知延时排到最后`() {
        val rows = listOf(
            row("未知", respondTime = -1, originOrder = 0),
            row("慢", respondTime = 900, originOrder = 1),
            row("快", respondTime = 120, originOrder = 2),
        )
        assertEquals(listOf("快", "慢", "未知"), sort(rows, ChangeSourceSortMode.RESPOND_TIME_ASC))
    }

    @Test
    fun `名称按 A-Z 忽略大小写且空名称排最后`() {
        val rows = listOf(
            row("beta", originOrder = 1),
            row("", originOrder = 0),
            row("Alpha", originOrder = 2),
            row("中文源", originOrder = 3),
        )
        assertEquals(listOf("Alpha", "beta", "中文源", ""), sort(rows, ChangeSourceSortMode.NAME_AZ))
    }
}