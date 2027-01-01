package io.legado.app.ui.book.changesource

import io.legado.app.R
import io.legado.app.domain.model.ChangeSourceSortMode
import io.legado.app.domain.model.ChapterMatchMode
import io.legado.app.ui.widget.components.modalBottomSheet.SheetMenuAction
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList

internal val ChangeSourceSortMode.menuLabel: Int
    get() = when (this) {
        ChangeSourceSortMode.DEFAULT -> R.string.sort_default
        ChangeSourceSortMode.WORD_COUNT_DESC -> R.string.change_source_word_desc
        ChangeSourceSortMode.RESPOND_TIME_ASC -> R.string.change_source_delay_asc
        ChangeSourceSortMode.NAME_AZ -> R.string.sort_name_asc
    }

internal val ChapterMatchMode.menuLabel: Int
    get() = when (this) {
        ChapterMatchMode.PROGRESS -> R.string.change_source_toc_progress
        ChapterMatchMode.TITLE -> R.string.event_chapter_title
    }

/**
 * 换源面板左上角“更多”菜单的统一声明。
 *
 * 排序与章节对齐各自收进一个二级菜单，既避免一级菜单过长，也让互斥选项的当前值
 * 直接显示在父项上；排序只改变已有结果的展示顺序，不触发重新搜索。
 */
internal fun buildChangeSourceMenu(
    resolve: (Int) -> String,
    checkAuthor: Boolean,
    loadInfo: Boolean,
    loadToc: Boolean,
    loadWordCount: Boolean,
    sortMode: ChangeSourceSortMode,
    chapterMatchMode: ChapterMatchMode,
    onCheckAuthorChange: (Boolean) -> Unit,
    onLoadInfoChange: (Boolean) -> Unit,
    onLoadTocChange: (Boolean) -> Unit,
    onLoadWordCountChange: (Boolean) -> Unit,
    onSortModeChange: (ChangeSourceSortMode) -> Unit,
    onChapterMatchModeChange: (ChapterMatchMode) -> Unit,
    extraActions: List<SheetMenuAction> = emptyList(),
): ImmutableList<SheetMenuAction> = buildList {
    add(
        SheetMenuAction(
            id = "check_author",
            label = resolve(R.string.checkAuthor),
            checked = checkAuthor,
            onClick = { onCheckAuthorChange(!checkAuthor) },
        )
    )
    add(
        SheetMenuAction(
            id = "load_info",
            label = resolve(R.string.load_info),
            checked = loadInfo,
            onClick = { onLoadInfoChange(!loadInfo) },
        )
    )
    add(
        SheetMenuAction(
            id = "load_toc",
            label = resolve(R.string.load_toc),
            checked = loadToc,
            onClick = { onLoadTocChange(!loadToc) },
        )
    )
    add(
        SheetMenuAction(
            id = "load_word_count",
            label = resolve(R.string.load_word_count),
            checked = loadWordCount,
            onClick = { onLoadWordCountChange(!loadWordCount) },
        )
    )
    add(
        SheetMenuAction(
            id = "sort",
            label = resolve(R.string.change_source_sort).format(resolve(sortMode.menuLabel)),
            dividerBefore = true,
            children = ChangeSourceSortMode.entries.map { mode ->
                SheetMenuAction(
                    id = "sort_${mode.name.lowercase()}",
                    label = resolve(mode.menuLabel),
                    checked = sortMode == mode,
                    onClick = { onSortModeChange(mode) },
                )
            }.toImmutableList(),
        )
    )
    add(
        SheetMenuAction(
            id = "chapter_match",
            label = resolve(R.string.change_source_match).format(resolve(chapterMatchMode.menuLabel)),
            children = ChapterMatchMode.entries.map { mode ->
                SheetMenuAction(
                    id = "chapter_match_${mode.name.lowercase()}",
                    label = resolve(mode.menuLabel),
                    checked = chapterMatchMode == mode,
                    onClick = { onChapterMatchModeChange(mode) },
                )
            }.toImmutableList(),
        )
    )
    extraActions.forEachIndexed { index, action ->
        add(
            if (index == 0) action.copy(dividerBefore = true) else action
        )
    }
}.toImmutableList()
