package io.legado.app.ui.book.search

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.FormatListBulleted
import androidx.compose.material.icons.filled.Book
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.legado.app.R
import io.legado.app.data.entities.SearchBook
import io.legado.app.data.entities.SearchKeyword
import io.legado.app.domain.model.BookShelfState
import io.legado.app.domain.model.ContentQualityStage
import io.legado.app.domain.model.MatchMode
import io.legado.app.ui.main.bookCoverSharedElementKey
import io.legado.app.ui.main.bookshelf.BookShelfItem
import io.legado.app.ui.theme.ComposeEngine
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.theme.adaptiveContentPadding
import io.legado.app.ui.theme.adaptiveContentPaddingOnlyVertical
import io.legado.app.ui.theme.adaptiveHorizontalPadding
import io.legado.app.ui.widget.components.AppFloatingActionButton
import io.legado.app.ui.widget.components.coui.rememberAppVerticalOverscrollEffect
import io.legado.app.ui.widget.components.AppScaffold
import io.legado.app.ui.widget.components.LoadMoreFooter
import io.legado.app.ui.widget.components.SearchBar
import io.legado.app.ui.widget.components.alert.AppAlertDialog
import io.legado.app.ui.widget.components.book.SearchBookListItem
import io.legado.app.ui.widget.components.book.SearchBookPreviewSheet
import io.legado.app.ui.widget.components.button.series.SmallPlainButton
import io.legado.app.ui.widget.components.card.NormalCard
import io.legado.app.ui.widget.components.card.SelectionItemCard
import io.legado.app.ui.widget.components.conflict.BookshelfConflictSheet
import io.legado.app.ui.widget.components.icon.AppIcon
import io.legado.app.ui.widget.components.icon.AppIcons
import io.legado.app.ui.widget.components.list.TopFloatingStickyItem
import io.legado.app.ui.widget.components.modalBottomSheet.AppModalBottomSheet
import io.legado.app.ui.widget.components.modalBottomSheet.SheetAction
import io.legado.app.ui.widget.components.privacy.rememberPrivateLockedBookUrls
import io.legado.app.ui.widget.components.progressIndicator.AppCircularProgressIndicator
import io.legado.app.ui.widget.components.settingItem.CompactClickableSettingItem
import io.legado.app.ui.widget.components.settingItem.CompactDropdownSettingItem
import io.legado.app.ui.widget.components.text.AppText
import io.legado.app.ui.widget.components.topbar.GlassMediumFlexibleTopAppBar
import io.legado.app.ui.widget.components.topbar.GlassTopAppBarDefaults
import io.legado.app.ui.widget.components.topbar.M3GlassScrollBehavior
import io.legado.app.ui.widget.components.topbar.TopBarAnimatedActionButton
import io.legado.app.ui.widget.components.topbar.TopBarNavigationButton
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged

@OptIn(FlowPreview::class, ExperimentalMaterial3Api::class, ExperimentalSharedTransitionApi::class)
@Composable
fun SearchRouteScreen(
    viewModel: SearchViewModel,
    onBack: () -> Unit,
    onOpenBookInfo: (name: String, author: String, bookUrl: String, origin: String?, coverPath: String?, sharedCoverKey: String?) -> Unit,
    onOpenSourceManage: () -> Unit,
    sharedTransitionScope: SharedTransitionScope? = null,
    animatedVisibilityScope: AnimatedVisibilityScope? = null,
    /** 仅当该搜索页仍是当前顶层页面时才允许取焦，防止退出动画中重新弹出键盘。 */
    autoFocusEnabled: Boolean = true,
    /** 平板作为右栏展开时延迟取焦/弹键盘，避免与分栏动画抢帧。 */
    autoFocusDelayMillis: Long = 0L,
) {
    val context = LocalContext.current
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var allowAutoFocus by remember {
        mutableStateOf(autoFocusEnabled && autoFocusDelayMillis <= 0L)
    }
    LaunchedEffect(autoFocusEnabled, autoFocusDelayMillis) {
        if (!autoFocusEnabled) {
            allowAutoFocus = false
            return@LaunchedEffect
        }
        if (autoFocusDelayMillis > 0L) {
            delay(autoFocusDelayMillis)
        }
        allowAutoFocus = true
    }
    LaunchedEffect(viewModel) {
        viewModel.effects.collect { effect ->
            when (effect) {
                is SearchEffect.OpenBookInfo -> {
                    onOpenBookInfo(
                        effect.name,
                        effect.author,
                        effect.bookUrl,
                        effect.origin,
                        effect.coverPath,
                        effect.sharedCoverKey
                    )
                }

                SearchEffect.OpenSourceManage -> onOpenSourceManage()
                is SearchEffect.ShowMessage -> context.toastOnUi(effect.message)
            }
        }
    }

    SearchScreen(
        state = state,
        onIntent = viewModel::onIntent,
        onBack = onBack,
        sharedTransitionScope = sharedTransitionScope,
        animatedVisibilityScope = animatedVisibilityScope,
        autoFocus = allowAutoFocus,
    )
}

@OptIn(FlowPreview::class, ExperimentalMaterial3Api::class, ExperimentalSharedTransitionApi::class)
@Composable
fun SearchScreen(
    state: SearchUiState,
    onIntent: (SearchIntent) -> Unit,
    onBack: () -> Unit,
    sharedTransitionScope: SharedTransitionScope? = null,
    animatedVisibilityScope: AnimatedVisibilityScope? = null,
    autoFocus: Boolean = true,
) {
    val searchLayoutMode = state.layoutMode
    val isSourceGroupedMode = searchLayoutMode == 1
    var previewBook by remember { mutableStateOf<SearchBook?>(null) }
    var previewSharedCoverKey by remember { mutableStateOf<String?>(null) }
    val listState = rememberLazyListState()
    val groupedListState = rememberLazyListState()
    val suggestionsListState = rememberLazyListState()
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    var queryInput by rememberSaveable { mutableStateOf(state.query) }
    var ignoreNextDebouncedQuery by rememberSaveable { mutableStateOf<String?>(null) }
    var keepResultsPinnedToTop by rememberSaveable { mutableStateOf(true) }
    val showSuggestionPanel = state.showSuggestions
    val latestQuery by rememberUpdatedState(state.query)
    val scrollBehavior = when (LegadoTheme.composeEngine) {
        ComposeEngine.Oxygen, ComposeEngine.Miuix, ComposeEngine.Coui -> {
            GlassTopAppBarDefaults.defaultScrollBehavior()
        }
        ComposeEngine.Material, ComposeEngine.Mochi -> {
            M3GlassScrollBehavior(TopAppBarDefaults.enterAlwaysScrollBehavior())
        }
    }
    val activeList = if (isSourceGroupedMode) groupedListState else listState
    // 本页接到过搜索进度才自动补齐短列表；仅返回已完成的会话不触发新请求。
    var autoFill by remember(state.committedQuery) { mutableStateOf(state.isSearching) }
    val shouldLoadMore by remember(activeList, autoFill) {
        derivedStateOf {
            val totalCount = activeList.layoutInfo.totalItemsCount
            val lastVisible = activeList.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
            totalCount > 0 && lastVisible >= totalCount - 3 &&
                (activeList.canScrollBackward || autoFill && !activeList.canScrollForward)
        }
    }
    LaunchedEffect(state.query) {
        if (state.query != queryInput) queryInput = state.query
    }
    LaunchedEffect(Unit) {
        snapshotFlow { queryInput }
            .distinctUntilChanged()
            .debounce(200)
            .collect { newQuery ->
                if (ignoreNextDebouncedQuery == newQuery) {
                    ignoreNextDebouncedQuery = null
                    return@collect
                }
                if (newQuery != latestQuery) onIntent(SearchIntent.UpdateQuery(newQuery))
            }
    }
    LaunchedEffect(
        shouldLoadMore,
        state.isSearching,
        state.hasMore,
        state.isManualStop,
        state.searchFailed,
        state.showSuggestions,
        isSourceGroupedMode,
    ) {
        if (state.isSearching) autoFill = true
        val readyToLoad = !state.isSearching && state.hasMore &&
            !state.isManualStop && !state.searchFailed && !state.showSuggestions
        if (readyToLoad && shouldLoadMore) onIntent(SearchIntent.LoadMore)
    }

    // Save scroll position before composable leaves composition (e.g., navigating to BookInfo)
    DisposableEffect(Unit) {
        onDispose {
            val first = listState.firstVisibleItemIndex
            val offset = listState.firstVisibleItemScrollOffset
            if (first > 0 || offset > 0) {
                onIntent(SearchIntent.SaveScrollState(first, offset))
            }
        }
    }

    // Restore scroll position when composable re-enters with saved state
    LaunchedEffect(state.savedScrollIndex, state.savedScrollOffset) {
        val idx = state.savedScrollIndex
        val off = state.savedScrollOffset
        if (idx > 0 || off > 0) {
            listState.scrollToItem(idx, off)
            onIntent(SearchIntent.SaveScrollState(0, 0))
        }
    }

    LaunchedEffect(state.committedQuery) {
        keepResultsPinnedToTop = true
    }

    LaunchedEffect(isSourceGroupedMode, listState, groupedListState) {
        val activeState = if (isSourceGroupedMode) groupedListState else listState
        snapshotFlow {
            when {
                !activeState.canScrollBackward -> true
                activeState.isScrollInProgress -> false
                else -> null
            }
        }.collect { pinned ->
            if (pinned != null) keepResultsPinnedToTop = pinned
        }
    }

    val firstResultKey = state.results.firstOrNull()?.book?.let {
        if (isSourceGroupedMode) it.origin else it.bookUrl
    }
    LaunchedEffect(firstResultKey, isSourceGroupedMode, state.isSearching) {
        if (state.isSearching && keepResultsPinnedToTop && firstResultKey != null) {
            val activeState = if (isSourceGroupedMode) groupedListState else listState
            activeState.scrollToItem(0)
        }
    }

    val submitSearch: (String) -> Unit = { rawQuery ->
        val normalized = rawQuery.trim()
        if (normalized.isNotBlank()) {
            ignoreNextDebouncedQuery = normalized
            queryInput = normalized
            if (normalized != state.query) {
                onIntent(SearchIntent.UpdateQuery(normalized))
            }
            onIntent(SearchIntent.SubmitSearch)
        }
    }

    BackHandler {
        onBack()
    }

    val searchLabel = stringResource(R.string.search_book_key)
    val showResultCountCard = state.committedQuery.isNotBlank() || state.isSearching
    val showSourceProgressCard = state.totalSources > 0
    val searchStatus = when {
        state.isPaused -> stringResource(R.string.search_paused)
        state.isManualStop -> stringResource(R.string.search_stopped)
        state.searchFailed -> stringResource(R.string.search_failed)
        else -> null
    }

    AppScaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            Column {
                GlassMediumFlexibleTopAppBar(
                    title = stringResource(R.string.search),
                    isContentScrolled = when {
                        showSuggestionPanel -> suggestionsListState.canScrollBackward
                        state.results.isEmpty() -> false
                        isSourceGroupedMode -> groupedListState.canScrollBackward
                        else -> listState.canScrollBackward
                    },
                    navigationIcon = {
                        TopBarNavigationButton(
                            onClick = onBack,
                            imageVector = AppIcons.Back
                        )
                    },
                    actions = {
                        TopBarAnimatedActionButton(
                            checked = isSourceGroupedMode || state.selectedSourceTypes.isNotEmpty(),
                            onCheckedChange = {
                                focusManager.clearFocus(force = true)
                                keyboardController?.hide()
                                onIntent(SearchIntent.SetSettingsSheetVisible(true))
                            },
                            iconChecked = AppIcons.Settings,
                            iconUnchecked = AppIcons.Settings,
                            activeText = stringResource(R.string.setting),
                            inactiveText = stringResource(R.string.setting),
                        )
                        TopBarAnimatedActionButton(
                            checked = state.matchMode == MatchMode.EXACT,
                            onCheckedChange = {
                                val newMode = if (state.matchMode == MatchMode.EXACT) MatchMode.DEFAULT else MatchMode.EXACT
                                onIntent(SearchIntent.SetMatchMode(newMode))
                            },
                            iconChecked = AppIcons.PrecisionSearch,
                            iconUnchecked = AppIcons.UnPrecisionSearch,
                            activeText = stringResource(R.string.precision_search),
                            inactiveText = stringResource(R.string.precision_search),
                        )
                        TopBarAnimatedActionButton(
                            checked = !state.isAllScope,
                            onCheckedChange = {
                                focusManager.clearFocus(force = true)
                                keyboardController?.hide()
                                onIntent(SearchIntent.SetScopeSheetVisible(true))
                            },
                            iconChecked = AppIcons.Filter,
                            iconUnchecked = AppIcons.Filter,
                            activeText = stringResource(R.string.screen),
                            inactiveText = stringResource(R.string.screen)
                        )
                    },
                    scrollBehavior = scrollBehavior
                )

                Spacer(modifier = Modifier.height(8.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .adaptiveHorizontalPadding()
                ) {
                    SearchBar(
                        query = queryInput,
                        onQueryChange = { queryInput = it },
                        onSearch = submitSearch,
                        placeholder = searchLabel,
                        autoFocus = autoFocus,
                        onClear = {
                            queryInput = ""
                            onIntent(SearchIntent.UpdateQuery(""))
                        },
                    )
                }
            }
        },
        floatingActionButton = {
            val showFab = state.isSearching || (state.committedQuery.isNotBlank() && state.hasMore)
            if (showFab) {
                val stop = stringResource(R.string.stop)
                val holdLabel = stringResource(if (state.isPaused) R.string.resume else R.string.pause)
                val togglePause by rememberUpdatedState {
                    onIntent(if (state.isPaused) SearchIntent.ResumeEngine else SearchIntent.PauseEngine)
                }
                AppFloatingActionButton(
                    modifier = if (!state.isSearching) Modifier else Modifier
                        .semantics {
                            contentDescription = stop
                            if (searchStatus != null) stateDescription = searchStatus
                            onLongClick(holdLabel) { togglePause(); true }
                        }
                        .pointerInput(Unit) {
                            // 保留原 FAB 的短按停止。长按后先消费抬起，避免同时触发停止。
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                if (awaitLongPressOrCancellation(down.id) != null) {
                                    togglePause()
                                    do {
                                        val event = awaitPointerEvent(PointerEventPass.Initial)
                                        event.changes.forEach { it.consume() }
                                    } while (event.changes.any { it.pressed })
                                }
                            }
                        },
                    onClick = {
                        if (state.isSearching) {
                            onIntent(SearchIntent.StopSearch)
                        } else {
                            onIntent(SearchIntent.LoadMore)
                        }
                    },
                    icon = if (state.isSearching) Icons.Default.Stop else Icons.Default.PlayArrow,
                    // 搜索时长按用于暂停/继续，不与提示气泡抢手势。
                    tooltipText = if (state.isSearching) null else
                        stringResource(if (state.searchFailed) R.string.retry else R.string.start),
                )
            }
        }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
        ) {
            AnimatedContent(
                targetState = showSuggestionPanel,
                label = "SearchBodyTransition",
                modifier = Modifier.fillMaxSize()
            ) { isSuggestionVisible ->
                if (isSuggestionVisible) {
                    SearchSuggestionPanel(
                        state = state,
                        listState = suggestionsListState,
                        onUseHistory = { keyword ->
                            focusManager.clearFocus(force = true)
                            keyboardController?.hide()
                            queryInput = keyword
                            onIntent(SearchIntent.UseHistoryKeyword(keyword))
                        },
                        onDeleteHistory = { onIntent(SearchIntent.DeleteHistory(it)) },
                        onOpenBook = {
                            onIntent(SearchIntent.OpenBookshelfBook(it))
                        },
                        onClearHistory = {
                            onIntent(SearchIntent.SetClearHistoryDialogVisible(true))
                        },
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Box(modifier = Modifier.fillMaxSize()) {
                        Column(modifier = Modifier.fillMaxSize()) {
                            Spacer(modifier = Modifier.height(8.dp))

                            if (state.results.isEmpty()) {
                                Box(
                                    modifier = Modifier.fillMaxSize(),
                                    contentAlignment = Alignment.Center
                                ) {
                                    SearchResultFooter(
                                        isSearching = state.isSearching,
                                        hasMore = state.hasMore,
                                        hasResult = false,
                                        committedQuery = state.committedQuery,
                                        status = searchStatus,
                                    )
                                }
                            }
                        }

                        if (state.results.isNotEmpty()) {
                            val results = state.results
                            val qualityResults = state.contentQuality.results
                            val searching = state.isSearching
                            val hasMore = state.hasMore
                            val committedQuery = state.committedQuery
                            AnimatedContent(
                                targetState = isSourceGroupedMode,
                                label = "SearchLayoutTransition",
                                modifier = Modifier.fillMaxSize(),
                            ) { isSourceGrouped ->
                                if (isSourceGrouped) {
                                    val sourceGroupedResults = remember(results) {
                                        results.groupBy { it.book.origin }.map { (origin, books) ->
                                            SourceGroup(
                                                origin = origin,
                                                sourceName = books.first().book.originName.ifBlank { origin },
                                                items = books,
                                            )
                                        }
                                    }
                                    LazyColumn(
                                        overscrollEffect = rememberAppVerticalOverscrollEffect(),
                                        state = groupedListState,
                                        modifier = Modifier.fillMaxSize(),
                                        contentPadding = adaptiveContentPaddingOnlyVertical(
                                            top = 48.dp,
                                            bottom = 8.dp
                                        ),
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        items(
                                            items = sourceGroupedResults,
                                            key = { it.origin },
                                        ) { group ->
                                            SearchSourceSection(
                                                sourceName = group.sourceName,
                                                items = group.items,
                                                onClickBook = { book, coverKey ->
                                                    onIntent(SearchIntent.OpenSearchBook(book, coverKey))
                                                },
                                                onLongClickBook = { book, coverKey ->
                                                    previewBook = book
                                                    previewSharedCoverKey = coverKey
                                                },
                                                onViewAll = {
                                                    onIntent(
                                                        SearchIntent.ExpandSource(
                                                            group.origin,
                                                            group.sourceName
                                                        )
                                                    )
                                                },
                                                sharedTransitionScope = sharedTransitionScope,
                                                animatedVisibilityScope = animatedVisibilityScope,
                                                qualityMaskForBook = { book ->
                                                    qualityResults[qualityKey(book)]?.excluded == true
                                                },
                                            )
                                        }

                                        item {
                                            SearchResultFooter(
                                                isSearching = searching,
                                                hasMore = hasMore,
                                                hasResult = true,
                                                committedQuery = committedQuery,
                                                status = searchStatus,
                                            )
                                        }
                                    }
                                } else {
                                    LazyColumn(
                                        overscrollEffect = rememberAppVerticalOverscrollEffect(),
                                        modifier = Modifier.fillMaxSize(),
                                        state = listState,
                                        contentPadding = adaptiveContentPaddingOnlyVertical(
                                            top = 48.dp,
                                            bottom = 8.dp
                                        ),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        items(
                                            items = results,
                                            key = { it.book.bookUrl }
                                        ) { item ->
                                            val sharedCoverKey = bookCoverSharedElementKey(
                                                item.book.bookUrl,
                                                "search:${item.book.origin}"
                                            )
                                            val qualityMasked =
                                                qualityResults[qualityKey(item.book)]?.excluded == true
                                            SearchBookListItem(
                                                book = item.book,
                                                shelfState = item.shelfState,
                                                onClick = if (qualityMasked) {
                                                    null
                                                } else {
                                                    {
                                                        onIntent(
                                                            SearchIntent.OpenSearchBook(
                                                                item.book,
                                                                sharedCoverKey
                                                            )
                                                        )
                                                    }
                                                },
                                                onLongClick = { book, coverKey ->
                                                    previewBook = book
                                                    previewSharedCoverKey = coverKey
                                                },
                                                sharedTransitionScope = sharedTransitionScope,
                                                animatedVisibilityScope = animatedVisibilityScope,
                                                sharedCoverKey = sharedCoverKey,
                                                sourceCount = item.sourceCount,
                                                qualityMasked = qualityMasked,
                                                adaptCoverAspectRatio = true,
                                            )
                                        }

                                        item {
                                            SearchResultFooter(
                                                isSearching = searching,
                                                hasMore = hasMore,
                                                hasResult = true,
                                                committedQuery = committedQuery,
                                                status = searchStatus,
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        TopFloatingStickyItem(
                            item = if (showResultCountCard || showSourceProgressCard) {
                                SearchFloatingSummary(
                                    resultText = if (showResultCountCard) stringResource(R.string.search_result_count, state.results.size) else null,
                                    sourceText = if (showSourceProgressCard) stringResource(R.string.search_source_progress, state.processedSources, state.totalSources) else null,
                                )
                            } else {
                                null
                            },
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .padding(top = 6.dp),
                        ) { summary ->
                            NormalCard(
                                cornerRadius = 16.dp,
                                containerColor = LegadoTheme.colorScheme.surfaceContainer,
                                contentColor = LegadoTheme.colorScheme.onCardContainer
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                ) {
                                    summary.resultText?.let { text ->
                                        AppText(text = text, style = LegadoTheme.typography.labelSmallEmphasized)
                                    }
                                    summary.sourceText?.let { text ->
                                        AppText(text = text, style = LegadoTheme.typography.labelSmallEmphasized)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    AppAlertDialog(
        show = state.showClearHistoryDialog,
        onDismissRequest = {
            onIntent(SearchIntent.SetClearHistoryDialogVisible(false))
        },
        title = stringResource(R.string.draw),
        text = stringResource(R.string.sure_clear_search_history),
        confirmText = stringResource(R.string.ok),
        onConfirm = { onIntent(SearchIntent.ConfirmClearHistory) },
        dismissText = stringResource(R.string.cancel),
        onDismiss = {
            onIntent(SearchIntent.SetClearHistoryDialogVisible(false))
        },
    )

    AppAlertDialog(
        data = state.emptyScopeAction,
        onDismissRequest = {
            onIntent(SearchIntent.DismissEmptyScopeAction)
        },
        title = stringResource(R.string.draw),
        textProvider = {
            if (wasMatchMode == MatchMode.EXACT) {
                stringResource(R.string.search_empty_scope_disable_precision, scopeDisplay)
            } else {
                stringResource(R.string.search_empty_scope_switch_all, scopeDisplay)
            }
        },
        confirmText = stringResource(R.string.ok),
        onConfirm = { onIntent(SearchIntent.ConfirmEmptyScopeAction) },
        dismissText = stringResource(R.string.cancel),
        onDismiss = { onIntent(SearchIntent.DismissEmptyScopeAction) },
    )

    ScopeSelectSheet(
        show = state.showScopeSheet,
        onDismissRequest = { onIntent(SearchIntent.SetScopeSheetVisible(false)) },
        isAll = state.isAllScope,
        onSelectAll = { onIntent(SearchIntent.SelectAllScope) },
        groups = state.enabledGroups,
        selectedGroups = state.scopeDisplayNames,
        onToggleGroup = { onIntent(SearchIntent.ToggleScopeGroup(it)) },
        sources = state.enabledSources,
        selectedSources = state.selectedScopeSourceUrls,
        onToggleSource = { onIntent(SearchIntent.ToggleScopeSource(it)) },
        isSourceScope = state.isSourceScope,
        onConfirm = { onIntent(SearchIntent.OpenSourceManage) },
        onApplyScope = { selection ->
            onIntent(
                SearchIntent.ApplyScopeSelection(
                    groupNames = selection.groupNames,
                    sources = selection.sources,
                    isSourceScope = selection.isSourceScope,
                )
            )
        },
    )

    AppModalBottomSheet(
        show = state.showSettingsSheet,
        onDismissRequest = { onIntent(SearchIntent.SetSettingsSheetVisible(false)) },
        title = stringResource(R.string.setting),
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            CompactDropdownSettingItem(
                title = stringResource(R.string.layout_mode),
                selectedValue = searchLayoutMode.toString(),
                displayEntries = arrayOf(
                    stringResource(R.string.search_layout_source_grouped),
                    stringResource(R.string.search_layout_list)
                ),
                entryValues = arrayOf("1", "0"),
                imageVector = if (isSourceGroupedMode) Icons.Default.GridView else Icons.AutoMirrored.Outlined.FormatListBulleted,
                onValueChange = { newValue ->
                    if (newValue.toInt() != searchLayoutMode) {
                        onIntent(SearchIntent.SetLayoutMode(newValue.toInt()))
                    }
                }
            )

            CompactClickableSettingItem(
                title = stringResource(R.string.content_quality_detection),
                description = stringResource(R.string.content_quality_detection_summary),
                imageVector = Icons.Default.Book,
                onClick = { onIntent(SearchIntent.OpenContentQuality) },
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                AppIcon(Icons.Default.Layers, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                AppText(
                    text = stringResource(R.string.search_type),
                    style = LegadoTheme.typography.titleSmall
                )
            }

            Column(
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                SelectionItemCard(
                    title = stringResource(R.string.all),
                    isSelected = state.selectedSourceTypes.isEmpty(),
                    containerColor = LegadoTheme.colorScheme.onSheetContent,
                    inSelectionMode = true,
                    onToggleSelection = {
                        if (state.selectedSourceTypes.isNotEmpty()) {
                            onIntent(SearchIntent.ClearAllSourceTypes)
                        }
                    }
                )

                listOf(
                    0 to stringResource(R.string.noval),
                    2 to stringResource(R.string.manga),
                    1 to stringResource(R.string.audio),
                    4 to stringResource(R.string.video),
                ).forEach { (type, label) ->
                    SelectionItemCard(
                        title = label,
                        isSelected = state.selectedSourceTypes.contains(type),
                        containerColor = LegadoTheme.colorScheme.onSheetContent,
                        inSelectionMode = true,
                        onToggleSelection = {
                            onIntent(SearchIntent.ToggleSourceType(type))
                        }
                    )
                }
            }

            Spacer(modifier = Modifier.height(20.dp))
        }
    }

    ContentQualitySheet(
        state = state.contentQuality,
        resultCount = state.results.size,
        onIntent = onIntent,
    )

    val previewShelfState = previewBook?.let { book ->
        remember(state.results, book.bookUrl) {
            state.results.lastOrNull { it.book.bookUrl == book.bookUrl }?.shelfState
                ?: BookShelfState.NOT_IN_SHELF
        }
    }
    SearchBookPreviewSheet(
        data = previewBook,
        shelfState = previewShelfState,
        sharedCoverKey = previewSharedCoverKey,
        onDismissRequest = { previewBook = null },
        onOpenDetail = { book, sharedCoverKey ->
            previewBook = null
            onIntent(SearchIntent.OpenSearchBook(book, sharedCoverKey))
        },
        onAddToShelf = { book ->
            onIntent(SearchIntent.AddToShelf(book))
        },
    )

    BookshelfConflictSheet(
        conflict = state.bookshelfConflict,
        isResolving = state.isResolvingBookshelfConflict,
        onDismissRequest = { onIntent(SearchIntent.DismissBookshelfConflict) },
        onOpenExistingBook = { onIntent(SearchIntent.OpenBookshelfConflictBook(it)) },
        onCoexist = { existingBookUrl, options ->
            onIntent(SearchIntent.CoexistWithBookshelfConflict(existingBookUrl, options))
        },
        onMigrate = { existingBookUrl, options ->
            onIntent(SearchIntent.MigrateBookshelfConflict(existingBookUrl, options))
        },
    )

    ExpandedSourceSheet(
        show = state.showExpandedSource,
        sourceName = state.expandedSourceName ?: "",
        books = state.expandedSourceBooks,
        isLoading = state.expandedSourceLoading,
        isEnd = state.expandedSourceEnd,
        errorMsg = state.expandedSourceError,
        savedScrollIndex = state.expandedSourceSavedScrollIndex,
        savedScrollOffset = state.expandedSourceSavedScrollOffset,
        onDismiss = { onIntent(SearchIntent.DismissExpandedSource) },
        onLoadMore = { onIntent(SearchIntent.LoadMoreExpandedSource) },
        onSaveScrollState = { index, offset ->
            onIntent(SearchIntent.SaveExpandedSourceScrollState(index, offset))
        },
        onBookClick = { book, coverKey ->
            onIntent(SearchIntent.OpenExpandedSourceBook(book, coverKey))
        },
        onBookLongClick = { book, coverKey ->
            previewBook = book
            previewSharedCoverKey = coverKey
        },
    )
}

private fun qualityKey(book: SearchBook): String = "${book.origin}:${book.bookUrl}"

@Composable
private fun ContentQualitySheet(
    state: ContentQualityUiState,
    resultCount: Int,
    onIntent: (SearchIntent) -> Unit,
) {
    AppModalBottomSheet(
        show = state.showSheet,
        onDismissRequest = { onIntent(SearchIntent.CloseContentQuality) },
        title = stringResource(R.string.content_quality_detection),
        endSheetAction = SheetAction(
            onClick = { onIntent(SearchIntent.StartContentQuality) },
            enabled = !state.isRunning && resultCount > 0,
            icon = AppIcons.Check,
            text = stringResource(R.string.content_quality_start),
            contentDescription = stringResource(R.string.content_quality_start),
        ),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            TextField(
                value = state.chapterSpec,
                onValueChange = { onIntent(SearchIntent.UpdateContentQualityChapterSpec(it)) },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.content_quality_chapters)) },
                supportingText = { Text(stringResource(R.string.content_quality_chapters_summary)) },
                singleLine = true,
            )
            TextField(
                value = state.keywords,
                onValueChange = { onIntent(SearchIntent.UpdateContentQualityKeywords(it)) },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.content_quality_keywords)) },
                supportingText = { Text(stringResource(R.string.content_quality_keywords_summary)) },
                singleLine = true,
            )
            TextField(
                value = state.skipHeadChars,
                onValueChange = { onIntent(SearchIntent.UpdateContentQualitySkipHeadChars(it)) },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.content_quality_skip_chars)) },
                supportingText = { Text(stringResource(R.string.content_quality_skip_chars_summary)) },
                singleLine = true,
            )

            AppText(
                text = stringResource(R.string.content_quality_pipeline),
                style = LegadoTheme.typography.labelMediumEmphasized,
                color = LegadoTheme.colorScheme.onSurfaceVariant,
            )
            ContentQualityPipeline(stage = state.stage)

            if (state.isRunning) {
                val progress = if (state.totalBooks == 0) null else {
                    state.processedBooks.toFloat() / state.totalBooks
                }
                AppCircularProgressIndicator(progress = progress)
                AppText(
                    text = stringResource(
                        R.string.content_quality_progress,
                        state.processedBooks,
                        state.totalBooks,
                        state.currentBookName,
                    ),
                    style = LegadoTheme.typography.bodySmall,
                )
            } else if (state.results.isNotEmpty()) {
                val excludedCount = state.results.values.count { it.excluded }
                AppText(
                    text = stringResource(
                        R.string.content_quality_result,
                        state.results.size,
                        excludedCount,
                    ),
                    style = LegadoTheme.typography.bodySmall,
                )
            }
        }
    }
}

@Composable
private fun ContentQualityPipeline(stage: ContentQualityStage?) {
    val stages = listOf(
        ContentQualityStage.ChapterCount to R.string.content_quality_stage_chapter_count,
        ContentQualityStage.ContentCleaning to R.string.content_quality_stage_cleaning,
        ContentQualityStage.KeywordMatching to R.string.content_quality_stage_matching,
        ContentQualityStage.Excluding to R.string.content_quality_stage_excluding,
    )
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        stages.forEachIndexed { index, (itemStage, labelRes) ->
            val color = when {
                stage == ContentQualityStage.Completed || stage == itemStage -> LegadoTheme.colorScheme.primary
                stage != null && stage.ordinal > itemStage.ordinal -> LegadoTheme.colorScheme.secondary
                else -> LegadoTheme.colorScheme.onSurfaceVariant
            }
            AppText(
                text = stringResource(labelRes),
                color = color,
                style = LegadoTheme.typography.labelSmall,
                maxLines = 1,
            )
            if (index < stages.lastIndex) {
                AppText(text = "→", color = LegadoTheme.colorScheme.outline)
            }
        }
    }
}

private data class SearchFloatingSummary(
    val resultText: String?,
    val sourceText: String?,
)

@Composable
private fun SearchSuggestionPanel(
    state: SearchUiState,
    listState: LazyListState,
    onUseHistory: (String) -> Unit,
    onDeleteHistory: (SearchKeyword) -> Unit,
    onOpenBook: (BookShelfItem) -> Unit,
    onClearHistory: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // 私密且未获准的书不进搜索提示：这一块没有封面可供模糊，"空文本"会留下一个没有意义的
    // 空行，所以直接不出现——顺带也就不会泄露书名/作者
    val lockedUrls = rememberPrivateLockedBookUrls(state.bookshelfHints.map { it.bookUrl })
    val visibleHints = state.bookshelfHints.filterNot { it.bookUrl in lockedUrls }
    LazyColumn(
        overscrollEffect = rememberAppVerticalOverscrollEffect(),
        modifier = modifier,
        state = listState,
        verticalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = adaptiveContentPadding(
            top = 8.dp,
            bottom = 8.dp
        )
    ) {
        if (visibleHints.isNotEmpty()) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AppIcon(Icons.Default.Book, contentDescription = null)
                    Spacer(modifier = Modifier.width(6.dp))
                    AppText(
                        text = stringResource(R.string.bookshelf),
                        style = LegadoTheme.typography.titleSmall,
                    )
                }
            }

            items(visibleHints, key = { it.bookUrl }) { book ->
                SelectionItemCard(
                    modifier = Modifier.animateItem(),
                    title = book.name,
                    subtitle = book.author,
                    onToggleSelection = { onOpenBook(book) }
                )
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    modifier = Modifier.padding(vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    AppIcon(AppIcons.History, contentDescription = null)
                    Spacer(modifier = Modifier.width(6.dp))
                    AppText(
                        text = stringResource(R.string.searchHistory),
                        style = LegadoTheme.typography.titleSmall,
                    )
                }

                if (state.history.isNotEmpty()) {
                    SmallPlainButton(
                        onClick = onClearHistory,
                        text = stringResource(R.string.clear_all),
                        icon = Icons.Default.Close
                    )
                }
            }
        }

        if (state.history.isEmpty()) {
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = stringResource(R.string.search_empty),
                        style = LegadoTheme.typography.bodyMedium,
                        color = LegadoTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        } else {
            items(state.history, key = { it.word }) { history ->
                SelectionItemCard(
                    modifier = Modifier.animateItem(),
                    title = history.word,
                    onToggleSelection = { onUseHistory(history.word) },
                    trailingAction = {
                        SmallPlainButton(
                            onClick = { onDeleteHistory(history) },
                            icon = Icons.Default.Close,
                            contentDescription = stringResource(R.string.delete)
                        )
                    }
                )
            }
        }
    }
}

@Composable
private fun SearchResultFooter(
    isSearching: Boolean,
    hasMore: Boolean,
    hasResult: Boolean,
    committedQuery: String,
    status: String?,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 24.dp),
        contentAlignment = Alignment.Center,
    ) {
        when {
            status != null -> AppText(text = status)
            isSearching -> {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    AppCircularProgressIndicator()
                    Spacer(modifier = Modifier.padding(horizontal = 8.dp))
                    AppText(text = stringResource(R.string.is_loading))
                }
            }

            !hasResult && committedQuery.isNotBlank() -> {
                Text(
                    text = stringResource(R.string.search_empty),
                    color = LegadoTheme.colorScheme.onSurfaceVariant,
                )
            }

            hasMore -> {
                Text(
                    text = stringResource(R.string.search_has_more),
                    color = LegadoTheme.colorScheme.onSurfaceVariant,
                )
            }

            else -> {
                Text(
                    text = stringResource(R.string.no_more_data),
                    color = LegadoTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

private data class SourceGroup(
    val origin: String,
    val sourceName: String,
    val items: List<SearchResultItemUi>,
)

@Composable
private fun ExpandedSourceSheet(
    show: Boolean,
    sourceName: String,
    books: List<SearchBook>,
    isLoading: Boolean,
    isEnd: Boolean,
    errorMsg: String?,
    savedScrollIndex: Int,
    savedScrollOffset: Int,
    onDismiss: () -> Unit,
    onLoadMore: () -> Unit,
    onSaveScrollState: (Int, Int) -> Unit,
    onBookClick: (SearchBook, String?) -> Unit,
    onBookLongClick: ((SearchBook, String?) -> Unit)? = null,
) {
    AppModalBottomSheet(
        show = show,
        onDismissRequest = onDismiss,
        title = sourceName,
    ) {
        val listState = rememberLazyListState()
        val showLoadMoreFooter = isLoading || errorMsg != null || isEnd
        val currentOnSaveScrollState by rememberUpdatedState(onSaveScrollState)
        val shouldLoadMore by remember {
            derivedStateOf {
                val total = listState.layoutInfo.totalItemsCount
                val last = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
                total > 0 && last >= total - 3
            }
        }

        LaunchedEffect(show, shouldLoadMore, isLoading, isEnd, errorMsg) {
            if (show && shouldLoadMore && !isLoading && !isEnd && errorMsg == null) {
                onLoadMore()
            }
        }

        LaunchedEffect(savedScrollIndex, savedScrollOffset) {
            if (savedScrollIndex > 0 || savedScrollOffset > 0) {
                listState.scrollToItem(savedScrollIndex, savedScrollOffset)
                onSaveScrollState(0, 0)
            }
        }

        DisposableEffect(listState) {
            onDispose {
                val first = listState.firstVisibleItemIndex
                val offset = listState.firstVisibleItemScrollOffset
                if (first > 0 || offset > 0) {
                    currentOnSaveScrollState(first, offset)
                }
            }
        }

        LazyColumn(
            overscrollEffect = rememberAppVerticalOverscrollEffect(),
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = adaptiveContentPaddingOnlyVertical(
                top = 8.dp,
                bottom = 16.dp
            ),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(
                items = books,
                key = { it.bookUrl },
            ) { book ->
                SearchBookListItem(
                    book = book,
                    shelfState = BookShelfState.NOT_IN_SHELF,
                    onClick = { onBookClick(book, null) },
                    onLongClick = onBookLongClick,
                    adaptCoverAspectRatio = true,
                )
            }

            if (showLoadMoreFooter) {
                item {
                    LoadMoreFooter(
                        isLoading = isLoading,
                        errorMsg = errorMsg,
                        isEnd = isEnd,
                        onRetry = onLoadMore,
                        autoLoad = false,
                    )
                }
            }
        }
    }
}
