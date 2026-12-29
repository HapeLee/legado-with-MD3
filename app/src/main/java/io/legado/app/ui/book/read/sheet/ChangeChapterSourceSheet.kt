package io.legado.app.ui.book.read.sheet

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PauseCircleOutline
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.legado.app.R
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.SearchBook
import io.legado.app.ui.book.changesource.ChangeChapterSourceIntent
import io.legado.app.ui.book.changesource.ChangeChapterSourceUiState
import io.legado.app.ui.book.changesource.buildChangeSourceMenu
import io.legado.app.ui.book.search.ScopeSelectSheet
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.widget.components.AppTextField
import io.legado.app.ui.widget.components.card.SelectionItemCard
import io.legado.app.ui.widget.components.changeSource.ChangeSourceProgress
import io.legado.app.ui.widget.components.changeSource.ChangeSourceResultList
import io.legado.app.ui.widget.components.changeSource.isCurrentBookSource
import io.legado.app.ui.widget.components.icon.AppIcons
import io.legado.app.ui.widget.components.modalBottomSheet.AppModalBottomSheet
import io.legado.app.ui.widget.components.modalBottomSheet.SheetAction
import io.legado.app.ui.widget.components.progressIndicator.AppCircularProgressIndicator
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

@Composable
fun ChangeChapterSourceSheet(
    uiState: StateFlow<ChangeChapterSourceUiState>,
    onIntent: (ChangeChapterSourceIntent) -> Unit,
    show: Boolean = true,
    onDismissRequest: () -> Unit,
    bookScoreFlow: (SearchBook) -> kotlinx.coroutines.flow.StateFlow<Int>,
    onBookScoreClick: (SearchBook) -> Unit,
    onEditSource: (String) -> Unit,
) {
    // 退场时定格原内容，避免同一个 ViewModel 重新绑定后旧层跟着新章节刷新。
    val state = if (show) uiState.collectAsStateWithLifecycle().value else remember(uiState) { uiState.value }
    var showFilterSheet by remember(show) { mutableStateOf(false) }
    val resultListState = rememberLazyListState()

    AppModalBottomSheet(
        show = show,
        retainExpansion = true,
        compactMotion = true,
        onDismissRequest = onDismissRequest,
        title = if (state.showToc) state.selectedSourceName else stringResource(R.string.chapter_change_source),
        startSheetAction = if (!state.showToc) SheetAction(
            icon = Icons.Default.MoreVert,
            contentDescription = stringResource(R.string.more_menu),
            menu = buildChangeSourceMenu(
                resolve = androidx.compose.ui.platform.LocalContext.current::getString,
                checkAuthor = state.checkAuthor,
                loadInfo = state.loadInfo,
                loadToc = state.loadToc,
                loadWordCount = state.loadWordCount,
                sortMode = state.sortMode,
                chapterMatchMode = state.chapterMatchMode,
                onCheckAuthorChange = {
                    onIntent(ChangeChapterSourceIntent.SetCheckAuthor(it))
                },
                onLoadInfoChange = {
                    onIntent(ChangeChapterSourceIntent.SetLoadInfo(it))
                },
                onLoadTocChange = {
                    onIntent(ChangeChapterSourceIntent.SetLoadToc(it))
                },
                onLoadWordCountChange = {
                    onIntent(ChangeChapterSourceIntent.SetLoadWordCount(it))
                },
                onSortModeChange = {
                    onIntent(ChangeChapterSourceIntent.SetSortMode(it))
                },
                onChapterMatchModeChange = {
                    onIntent(ChangeChapterSourceIntent.SetChapterMatchMode(it))
                },
            ),
        ) else SheetAction(
            icon = AppIcons.Back,
            contentDescription = stringResource(R.string.back),
            onClick = { onIntent(ChangeChapterSourceIntent.BackFromToc) },
        ),
        endSheetActions = if (!state.showToc) buildList<SheetAction> {
            if (state.isSearching || state.isPaused) {
                add(
                    SheetAction(
                        onClick = {
                            onIntent(
                                if (state.isPaused) ChangeChapterSourceIntent.ResumeSearch
                                else ChangeChapterSourceIntent.PauseSearch
                            )
                        },
                        icon = if (state.isPaused) Icons.Default.PlayArrow
                        else Icons.Default.PauseCircleOutline,
                        contentDescription = stringResource(
                            if (state.isPaused) R.string.resume else R.string.pause
                        ),
                    )
                )
                add(
                    SheetAction(
                        onClick = { onIntent(ChangeChapterSourceIntent.CancelSearch) },
                        icon = Icons.Default.Stop,
                        contentDescription = stringResource(R.string.stop),
                    )
                )
            } else {
                add(
                    SheetAction(
                        onClick = { onIntent(ChangeChapterSourceIntent.StartStopSearch) },
                        icon = Icons.Default.Refresh,
                        contentDescription = stringResource(R.string.refresh),
                    )
                )
            }
            add(
                SheetAction(
                    onClick = { showFilterSheet = true },
                    icon = Icons.Default.FilterList,
                    contentDescription = stringResource(R.string.screen),
                )
            )
        }.toImmutableList() else persistentListOf<SheetAction>()
    ) {
        if (state.showToc) {
            TocContent(
                loading = state.isLoadingToc,
                chapters = state.tocItems,
                currentIndex = state.currentTocIndex,
                onIntent = onIntent,
            )
        } else {
            SearchContent(
                state = state,
                listState = resultListState,
                onIntent = onIntent,
                bookScoreFlow = bookScoreFlow,
                onBookScoreClick = onBookScoreClick,
                onEditSource = onEditSource,
            )
        }
        Spacer(modifier = Modifier.height(16.dp))
    }

    ScopeSelectSheet(
        show = show && showFilterSheet,
        onDismissRequest = { showFilterSheet = false },
        isAll = state.scopeState.isAll,
        onSelectAll = { onIntent(ChangeChapterSourceIntent.SelectAllScope) },
        groups = state.enabledGroups,
        selectedGroups = state.scopeState.displayNames,
        onToggleGroup = { onIntent(ChangeChapterSourceIntent.ToggleScopeGroup(it)) },
        sources = state.enabledSources,
        selectedSources = state.scopeState.sourceUrls,
        onToggleSource = { onIntent(ChangeChapterSourceIntent.ToggleScopeSource(it)) },
        isSourceScope = state.scopeState.isSource,
        onApplyScope = { selection ->
            onIntent(ChangeChapterSourceIntent.ApplyScope(selection))
            showFilterSheet = false
        }
    )
}

@Composable
private fun TocContent(
    loading: Boolean,
    chapters: ImmutableList<BookChapter>,
    currentIndex: Int,
    onIntent: (ChangeChapterSourceIntent) -> Unit,
) {
    if (loading) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 40.dp),
            contentAlignment = Alignment.Center
        ) {
            AppCircularProgressIndicator()
        }
    } else {
        val listState = rememberLazyListState()
        LaunchedEffect(currentIndex, chapters) {
            if (currentIndex >= 0) {
                listState.scrollToItem(currentIndex)
            }
        }
        LazyColumn(
            modifier = Modifier.fillMaxWidth(),
            state = listState,
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            itemsIndexed(chapters) { index, chapter ->
                SelectionItemCard(
                    title = chapter.title,
                    containerColor = LegadoTheme.colorScheme.surfaceContainerLow,
                    selectedContainerColor = LegadoTheme.colorScheme.primaryContainer.copy(alpha = 0.32f),
                    isSelected = index == currentIndex,
                    onToggleSelection = {
                        onIntent(ChangeChapterSourceIntent.SelectChapter(chapter))
                    },
                )
            }
        }
    }
}

@Composable
private fun SearchContent(
    state: ChangeChapterSourceUiState,
    listState: LazyListState,
    onIntent: (ChangeChapterSourceIntent) -> Unit,
    bookScoreFlow: (SearchBook) -> kotlinx.coroutines.flow.StateFlow<Int>,
    onBookScoreClick: (SearchBook) -> Unit,
    onEditSource: (String) -> Unit,
) {
    AppTextField(
        value = state.searchQuery,
        backgroundColor = LegadoTheme.colorScheme.surface,
        onValueChange = { onIntent(ChangeChapterSourceIntent.UpdateQuery(it)) },
        label = stringResource(R.string.screen),
        modifier = Modifier.fillMaxWidth()
    )
    val coroutineScope = rememberCoroutineScope()
    var selectedJumpOrigin by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var selectedJumpKey by remember { mutableStateOf<String?>(null) }
    var showingSelected by remember { mutableStateOf(false) }
    val selectedIndex = state.searchResults.indexOfFirst {
        isCurrentBookSource(it.book, state.selectedBookKey)
    }
    LaunchedEffect(state.sortMode) {
        showingSelected = false
        selectedJumpOrigin = null
        selectedJumpKey = null
    }
    LaunchedEffect(state.isSearching) {
        if (state.isSearching) {
            showingSelected = false
            selectedJumpOrigin = null
            selectedJumpKey = null
        }
    }
    val toggleSelectedPosition: (() -> Unit)? = if (selectedIndex >= 0 || showingSelected) {
        {
            if (!showingSelected) {
                selectedJumpOrigin = listState.firstVisibleItemIndex to
                    listState.firstVisibleItemScrollOffset
                selectedJumpKey = state.searchResults
                    .getOrNull(listState.firstVisibleItemIndex)
                    ?.book?.primaryStr()
                showingSelected = true
                if (selectedIndex >= 0) {
                    coroutineScope.launch {
                        listState.animateScrollToItem(selectedIndex)
                    }
                }
            } else {
                showingSelected = false
                val origin = selectedJumpOrigin
                val anchorKey = selectedJumpKey
                val rows = state.searchResults
                coroutineScope.launch {
                    if (origin != null) {
                        val anchorIndex = if (anchorKey != null) {
                            rows.indexOfFirst { it.book.primaryStr() == anchorKey }
                        } else -1
                        if (anchorIndex >= 0) {
                            listState.animateScrollToItem(anchorIndex, origin.second)
                        } else {
                            val safeIndex = origin.first.coerceIn(
                                0, (rows.size - 1).coerceAtLeast(0)
                            )
                            listState.animateScrollToItem(safeIndex, origin.second)
                        }
                    } else {
                        listState.animateScrollToItem(0)
                    }
                }
            }
        }
    } else null
    ChangeSourceProgress(
        searching = state.isSearching,
        paused = state.isPaused,
        processed = state.searchProgress.first,
        total = state.totalSourceCount,
        count = state.searchResults.size,
        onToggleSelected = toggleSelectedPosition,
        showingSelected = showingSelected,
    )
    ChangeSourceResultList(
        rows = state.searchResults,
        listState = listState,
        loading = state.isSearching || state.isPaused,
        showWordCount = state.loadWordCount,
        showChapterMatch = state.loadToc,
        selectedBookKey = state.selectedBookKey,
        bookScoreFlow = bookScoreFlow,
        onBookScoreClick = onBookScoreClick,
        onSelect = { onIntent(ChangeChapterSourceIntent.SelectSource(it)) },
        onTop = { onIntent(ChangeChapterSourceIntent.TopSource(it)) },
        onBottom = { onIntent(ChangeChapterSourceIntent.BottomSource(it)) },
        onEdit = onEditSource,
        onDisable = { onIntent(ChangeChapterSourceIntent.DisableSource(it)) },
        onDelete = { onIntent(ChangeChapterSourceIntent.DeleteSource(it)) },
    )
}
