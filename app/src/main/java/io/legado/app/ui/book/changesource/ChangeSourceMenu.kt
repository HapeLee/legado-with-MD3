package io.legado.app.ui.book.changesource

import io.legado.app.domain.model.ChangeSourceSortMode
import io.legado.app.domain.model.ChapterMatchMode
import io.legado.app.ui.widget.components.modalBottomSheet.SheetMenuAction
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList

internal val ChangeSourceSortMode.menuLabel: String
    get() = when (this) {
        ChangeSourceSortMode.DEFAULT -> "默认规则"
        ChangeSourceSortMode.WORD_COUNT_DESC -> "字数从多到少"
        ChangeSourceSortMode.RESPOND_TIME_ASC -> "延时从少到多"
        ChangeSourceSortMode.NAME_AZ -> "名称 A-Z"
    }

internal val ChapterMatchMode.menuLabel: String
    get() = when (this) {
        ChapterMatchMode.PROGRESS -> "目录进度"
        ChapterMatchMode.TITLE -> "章节标题"
    }

/**
 * 换源面板左上角“更多”菜单的统一声明。
 *
 * 排序与章节对齐各自收进一个二级菜单，既避免一级菜单过长，也让互斥选项的当前值
 * 直接显示在父项上；排序只改变已有结果的展示顺序，不触发重新搜索。
 */
internal fun buildChangeSourceMenu(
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
            label = "校验作者",
            checked = checkAuthor,
            onClick = { onCheckAuthorChange(!checkAuthor) },
        )
    )
    add(
        SheetMenuAction(
            id = "load_info",
            label = "加载详情",
            checked = loadInfo,
            onClick = { onLoadInfoChange(!loadInfo) },
        )
    )
    add(
        SheetMenuAction(
            id = "load_toc",
            label = "加载目录",
            checked = loadToc,
            onClick = { onLoadTocChange(!loadToc) },
        )
    )
    add(
        SheetMenuAction(
            id = "load_word_count",
            label = "显示更多信息",
            checked = loadWordCount,
            onClick = { onLoadWordCountChange(!loadWordCount) },
        )
    )
    add(
        SheetMenuAction(
            id = "sort",
            label = "排序：${sortMode.menuLabel}",
            dividerBefore = true,
            children = ChangeSourceSortMode.entries.map { mode ->
                SheetMenuAction(
                    id = "sort_${mode.name.lowercase()}",
                    label = mode.menuLabel,
                    checked = sortMode == mode,
                    onClick = { onSortModeChange(mode) },
                )
            }.toImmutableList(),
        )
    )
    add(
        SheetMenuAction(
            id = "chapter_match",
            label = "章节对齐：${chapterMatchMode.menuLabel}",
            children = ChapterMatchMode.entries.map { mode ->
                SheetMenuAction(
                    id = "chapter_match_${mode.name.lowercase()}",
                    label = mode.menuLabel,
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