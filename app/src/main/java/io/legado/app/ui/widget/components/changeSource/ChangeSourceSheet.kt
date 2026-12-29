package io.legado.app.ui.widget.components.changeSource

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PauseCircleOutline
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.legado.app.R
import io.legado.app.constant.AppLog
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.SearchBook
import io.legado.app.domain.model.BookshelfConflict
import io.legado.app.domain.usecase.ChangeSourceMigrationOptions
import io.legado.app.domain.usecase.copyMigratableFieldsTo
import io.legado.app.help.book.isNotShelf
import io.legado.app.help.book.primaryStr
import io.legado.app.ui.book.changesource.ChangeBookSourceComposeViewModel
import io.legado.app.ui.book.changesource.ChangeBookSourceEffect
import io.legado.app.ui.book.changesource.ChangeSourceMigrationOptionsSheet
import io.legado.app.ui.book.changesource.ChangeSourceRow
import io.legado.app.ui.book.changesource.buildChangeSourceMenu
import io.legado.app.ui.book.changesource.changeSourceBookSessionKey
import io.legado.app.ui.book.search.ScopeSelectSheet
import io.legado.app.ui.main.MainActivity
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.widget.components.AppTextField
import io.legado.app.ui.widget.components.EmptyMessage
import io.legado.app.ui.widget.components.alert.AppAlertDialog
import io.legado.app.ui.widget.components.button.series.MediumPlainButton
import io.legado.app.ui.widget.components.button.series.SmallPlainButton
import io.legado.app.ui.widget.components.card.SelectionItemCard
import io.legado.app.ui.widget.components.conflict.BookshelfConflictSheet
import io.legado.app.ui.widget.components.menuItem.RoundDropdownMenuItem
import io.legado.app.ui.widget.components.modalBottomSheet.AppModalBottomSheet
import io.legado.app.ui.widget.components.modalBottomSheet.SheetAction
import io.legado.app.ui.widget.components.modalBottomSheet.SheetMenuAction
import io.legado.app.ui.widget.components.progressIndicator.AppCircularProgressIndicator
import io.legado.app.ui.widget.components.progressIndicator.AppLinearProgressIndicator
import io.legado.app.ui.widget.components.text.AppText
import io.legado.app.utils.toastOnUi
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel
import java.util.Locale

internal fun formatRespondTime(millis: Int): String {
    if (millis < 1000) return "${millis}ms"
    val seconds = millis / 1000.0
    return if (millis % 1000 == 0) "${millis / 1000}s" else String.format(Locale.US, "%.1fs", seconds)
}

/** 当前书源行必须同时匹配“书源 + 书籍地址”：不同书源可能返回相同的 bookUrl 路径。 */
internal fun isCurrentBookSource(book: SearchBook, currentBookKey: String?): Boolean =
    !currentBookKey.isNullOrBlank() && book.primaryStr() == currentBookKey

@Composable
internal fun ChangeSourceProgress(
    searching: Boolean,
    paused: Boolean,
    processed: Int,
    total: Int,
    count: Int,
    onToggleSelected: (() -> Unit)? = null,
    showingSelected: Boolean = false,
) {
    if (!searching && !paused && total <= 0) return
    Spacer(Modifier.height(12.dp))
    if (searching || paused) {
        AppLinearProgressIndicator(
            modifier = Modifier.fillMaxWidth(),
            progress = when {
                total > 0 -> processed.toFloat() / total
                else -> null
            },
        )
        Spacer(Modifier.height(8.dp))
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        val sourceCountText = stringResource(R.string.change_source_count, total)
        if (onToggleSelected != null) {
            SmallPlainButton(
                onClick = onToggleSelected,
                text = sourceCountText,
                contentColor = LegadoTheme.colorScheme.primary,
                contentDescription = stringResource(
                    if (showingSelected) R.string.change_source_return else R.string.change_source_jump
                ),
            )
        } else {
            AppText(
                text = sourceCountText,
                style = LegadoTheme.typography.labelSmallEmphasized,
                color = LegadoTheme.colorScheme.primary,
            )
        }
        Spacer(Modifier.width(8.dp))
        val summaryText = stringResource(R.string.change_source_summary, processed, total, count)
        AppText(
            text = if (paused) "${stringResource(R.string.download_paused)} · $summaryText" else summaryText,
            style = LegadoTheme.typography.bodySmall,
            color = LegadoTheme.colorScheme.onSurfaceVariant,
        )
    }
    Spacer(Modifier.height(12.dp))
}

@Composable
internal fun ChangeSourceResultList(
    rows: ImmutableList<ChangeSourceRow>,
    loading: Boolean,
    showWordCount: Boolean,
    showChapterMatch: Boolean = true,
    selectedBookKey: String? = null,
    bookScoreFlow: (SearchBook) -> StateFlow<Int>,
    onBookScoreClick: (SearchBook) -> Unit,
    onSelect: (SearchBook) -> Unit,
    onTop: (SearchBook) -> Unit,
    onBottom: (SearchBook) -> Unit,
    onEdit: (String) -> Unit,
    onDisable: (SearchBook) -> Unit,
    onDelete: (SearchBook) -> Unit,
    listState: LazyListState = rememberLazyListState(),
) {
    if (rows.isEmpty()) {
        Box(
            modifier = Modifier.fillMaxWidth().padding(vertical = 40.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (!loading) EmptyMessage(message = stringResource(R.string.search_empty))
        }
        return
    }
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(rows, key = { it.key }) { row ->
            val item = row.book
            val score by remember(item.origin, item.name, item.author) {
                bookScoreFlow(item)
            }.collectAsStateWithLifecycle()
            SelectionItemCard(
                title = item.originName,
                // 由外层面板统一过渡高度，避免每行的弹簧逐帧改变列表和面板的目标尺寸。
                animateContentSize = false,
                containerColor = LegadoTheme.colorScheme.onSheetContent,
                selectedContainerColor = LegadoTheme.colorScheme.primaryContainer.copy(alpha = 0.32f),
                isSelected = isCurrentBookSource(item, selectedBookKey),
                onToggleSelection = { onSelect(item) },
                leadingContent = {
                    MediumPlainButton(
                        onClick = { onBookScoreClick(item) },
                        icon = Icons.Default.PushPin,
                        tint = if (score > 0) LegadoTheme.colorScheme.primary else LegadoTheme.colorScheme.outline,
                        contentDescription = stringResource(R.string.a11y_pin_source),
                    )
                },
                supportingContent = {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (item.author.isNotBlank()) {
                            AppText(
                                text = item.author,
                                style = LegadoTheme.typography.labelLargeEmphasized,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        AppText(
                            text = item.getDisplayLastChapterTitle(),
                            style = LegadoTheme.typography.labelMediumEmphasized,
                            color = LegadoTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        item.chapterWordCountText?.let { match ->
                            val lines = remember(match) { match.split('\n', limit = 2) }
                            val hasWordCountLine = lines.size > 1
                            val showLocation = showChapterMatch && lines[0].isNotBlank()
                            val showCount = showWordCount && hasWordCountLine
                            if (showLocation || showCount) {
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    if (showLocation) {
                                        AppText(
                                            text = lines[0],
                                            style = LegadoTheme.typography.labelSmallEmphasized,
                                            color = LegadoTheme.colorScheme.primary,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    if (showCount) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            AppText(
                                                text = lines[1],
                                                style = LegadoTheme.typography.labelSmallEmphasized,
                                                color = LegadoTheme.colorScheme.primary,
                                            )
                                            if (item.respondTime >= 0) {
                                                Spacer(Modifier.width(12.dp))
                                                AppText(
                                                    text = remember(item.respondTime) {
                                                        formatRespondTime(item.respondTime)
                                                    },
                                                    style = LegadoTheme.typography.labelSmallEmphasized,
                                                    color = LegadoTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                },
                dropdownContent = { dismiss ->
                    RoundDropdownMenuItem(
                        text = stringResource(R.string.to_top),
                        onClick = {
                            dismiss()
                            onTop(item)
                        },
                    )
                    RoundDropdownMenuItem(
                        text = stringResource(R.string.to_bottom),
                        onClick = {
                            dismiss()
                            onBottom(item)
                        },
                    )
                    RoundDropdownMenuItem(
                        text = stringResource(R.string.edit),
                        onClick = {
                            dismiss()
                            onEdit(item.origin)
                        },
                    )
                    RoundDropdownMenuItem(
                        text = stringResource(R.string.disable_source),
                        onClick = {
                            dismiss()
                            onDisable(item)
                        },
                    )
                    RoundDropdownMenuItem(
                        text = stringResource(R.string.delete),
                        color = LegadoTheme.colorScheme.error,
                        onClick = {
                            dismiss()
                            onDelete(item)
                        },
                    )
                },
            )
        }
    }
}

@Stable
private data class PendingShelfConflict(
    val conflict: BookshelfConflict,
    val source: BookSource,
    val newBook: Book,
    val toc: List<BookChapter>,
)

/**
 * 换源 Sheet。
 *
 * @param oldBook 要换源的书。**调用方必须如实带上「未上架」标记**（[io.legado.app.constant.BookType.notShelf]）：
 *   未上架的书换源不存在「新增还是替换」的歧义，本组件据此跳过该询问。
 *   详情页这类从书源解析出来的 Book 不带该标记，需要由调用方按自己的在架状态补上。
 */
@Composable
fun ChangeSourceSheet(
    show: Boolean,
    oldBook: Book,
    fromReadBookActivity: Boolean = false,
    allowAddAsNew: Boolean = true,
    dismissOnReplaceStart: Boolean = false,
    onDismissRequest: () -> Unit,
    onReplace: (BookSource, Book, List<BookChapter>, ChangeSourceMigrationOptions) -> Unit,
    onReplaceBook: ((Book) -> Unit)? = null,
    onAddAsNew: (Book, List<BookChapter>) -> Unit,
    onReplaceConflict: ((
        Book,
        BookSource,
        Book,
        List<BookChapter>,
        ChangeSourceMigrationOptions,
    ) -> Unit)? = null,
    onEditSource: ((String) -> Unit)? = null,
    editedSourceUrl: String? = null,
    onSourceEditHandled: (String) -> Unit = {},
    viewModel: ChangeBookSourceComposeViewModel = koinViewModel(
        key = "source-${changeSourceBookSessionKey(oldBook)}"
    ),
    sessionActive: Boolean = show,
) {
    val context = LocalContext.current
    val resources by rememberUpdatedState(LocalResources.current)
    val items by viewModel.searchDataFlow.collectAsStateWithLifecycle()
    val isSearching by viewModel.isSearching.collectAsStateWithLifecycle()
    val isPaused by viewModel.isPaused.collectAsStateWithLifecycle()
    val emptyScopeName by viewModel.emptyScopeName.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    var searchQuery by rememberSaveable { mutableStateOf("") }
    val checkAuthor = settings.checkAuthor
    val loadInfo = settings.loadInfo
    val loadToc = settings.loadToc
    val loadWordCount = settings.loadWordCount
    var actionBook by remember { mutableStateOf<SearchBook?>(null) }
    var mismatchBook by remember { mutableStateOf<SearchBook?>(null) }
    var shelfConflict by remember { mutableStateOf<PendingShelfConflict?>(null) }
    var showMigrationOptions by remember { mutableStateOf(false) }
    var loadingAction by remember { mutableStateOf(false) }
    var showFilterSheet by rememberSaveable { mutableStateOf(false) }
    val bookAddedToShelfText by rememberUpdatedState(stringResource(R.string.book_added_to_shelf))
    // 不在书架的书换源，只是给这本还没上架的书换个源，不存在「新增还是替换」的歧义，直接替换即可。
    val canAddAsNew = allowAddAsNew && !oldBook.isNotShelf

    val editSourceResult =
        rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()) {
        val origin = it.data?.getStringExtra("origin") ?: return@rememberLauncherForActivityResult
        viewModel.startSearch(origin)
    }

    if (sessionActive) {
        DisposableEffect(viewModel, oldBook.bookUrl, fromReadBookActivity) {
            viewModel.screen(searchQuery)
            viewModel.initData(oldBook.name, oldBook.author, oldBook, fromReadBookActivity)
            onDispose { viewModel.dispose() }
        }
    }

    LaunchedEffect(editedSourceUrl) {
        editedSourceUrl?.let {
            viewModel.startSearch(it)
            onSourceEditHandled(it)
        }
    }

    LaunchedEffect(viewModel) {
        viewModel.effects.collectLatest { effect ->
            when (effect) {
                is ChangeBookSourceEffect.ShowMessage -> context.toastOnUi(effect.message)
                is ChangeBookSourceEffect.ShowMessageResource ->
                    context.toastOnUi(resources.getString(effect.messageRes))
            }
        }
    }

    // 换源搜索由应用级会话托管：页面生命周期切换、关闭 Sheet 都不再自动暂停/取消。

    val performAction = fun(searchBook: SearchBook, replace: Boolean) {
        val book = viewModel.getBookFromMap(searchBook.primaryStr()) ?: searchBook.toBook()
        if (replace && dismissOnReplaceStart && onReplaceBook != null) {
            onDismissRequest()
            onReplaceBook(book)
            actionBook = null
            return
        }
        val dismissBeforeLoading = replace && dismissOnReplaceStart
        if (dismissBeforeLoading) {
            onDismissRequest()
        } else {
            loadingAction = true
        }
        viewModel.getToc(
            book,
            onSuccess = { toc, source ->
                if (replace) {
                    loadingAction = false
                    onReplace(source, book, toc, settings.migrationOptions())
                    if (!dismissBeforeLoading) {
                        onDismissRequest()
                    }
                } else if (onReplaceConflict != null) {
                    viewModel.findShelfConflict(book) { conflict ->
                        loadingAction = false
                        if (conflict == null) {
                            onAddAsNew(book, toc)
                            context.toastOnUi(bookAddedToShelfText)
                        } else {
                            shelfConflict = PendingShelfConflict(
                                conflict = conflict,
                                source = source,
                                newBook = book,
                                toc = toc,
                            )
                        }
                        actionBook = null
                    }
                } else {
                    loadingAction = false
                    onAddAsNew(book, toc)
                    context.toastOnUi(bookAddedToShelfText)
                    actionBook = null
                }
            },
            onError = {
                loadingAction = false
                AppLog.put("${resources.getString(R.string.error_load_toc)}\n${it.localizedMessage}", it, true)
                val message = if (replace) R.string.change_source_failed else R.string.add_book_failed
                context.toastOnUi(resources.getString(message))
            }
        )
    }

    val resultListState = rememberLazyListState()
    val coroutineScope = rememberCoroutineScope()
    var selectedJumpOrigin by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var selectedJumpKey by remember { mutableStateOf<String?>(null) }
    var showingSelected by remember { mutableStateOf(false) }
    val selectedIndex = items.indexOfFirst { isCurrentBookSource(it.book, oldBook.primaryStr()) }
    LaunchedEffect(settings.sortMode) {
        showingSelected = false
        selectedJumpOrigin = null
        selectedJumpKey = null
    }
    LaunchedEffect(isSearching) {
        if (isSearching) {
            showingSelected = false
            selectedJumpOrigin = null
            selectedJumpKey = null
        }
    }
    // 只要已经开启过定位，就保留返回入口：当前书源被排序隐藏或删除时也能回到原位。
    val toggleSelectedPosition: (() -> Unit)? = if (selectedIndex >= 0 || showingSelected) {
        {
            if (!showingSelected) {
                selectedJumpOrigin = resultListState.firstVisibleItemIndex to
                    resultListState.firstVisibleItemScrollOffset
                selectedJumpKey = items.getOrNull(resultListState.firstVisibleItemIndex)
                    ?.book?.primaryStr()
                showingSelected = true
                if (selectedIndex >= 0) {
                    coroutineScope.launch {
                        resultListState.animateScrollToItem(selectedIndex)
                    }
                }
            } else {
                showingSelected = false
                val origin = selectedJumpOrigin
                val anchorKey = selectedJumpKey
                coroutineScope.launch {
                    if (origin != null) {
                        // 定位期间结果可能被筛选、补齐或重排，优先按行 key 找回原锚点。
                        val anchorIndex = if (anchorKey != null) {
                            items.indexOfFirst { it.book.primaryStr() == anchorKey }
                        } else -1
                        if (anchorIndex >= 0) {
                            resultListState.animateScrollToItem(anchorIndex, origin.second)
                        } else {
                            val safeIndex = origin.first.coerceIn(
                                0, (items.size - 1).coerceAtLeast(0)
                            )
                            resultListState.animateScrollToItem(safeIndex, origin.second)
                        }
                    } else {
                        resultListState.animateScrollToItem(0)
                    }
                }
            }
        }
    } else null
    AppModalBottomSheet(
        show = show,
        retainExpansion = sessionActive,
        compactMotion = true,
        onDismissRequest = onDismissRequest,
        title = stringResource(R.string.change_origin),
        startSheetActions = persistentListOf(
            SheetAction(
                icon = Icons.Default.MoreVert,
                contentDescription = stringResource(R.string.more_menu),
                menu = buildChangeSourceMenu(
                    resolve = resources::getString,
                    checkAuthor = checkAuthor,
                    loadInfo = loadInfo,
                    loadToc = loadToc,
                    loadWordCount = loadWordCount,
                    sortMode = settings.sortMode,
                    chapterMatchMode = settings.chapterMatchMode,
                    onCheckAuthorChange = viewModel::onCheckAuthorChange,
                    onLoadInfoChange = viewModel::onLoadInfoChange,
                    onLoadTocChange = viewModel::onLoadTocChange,
                    onLoadWordCountChange = viewModel::onLoadWordCountChange,
                    onSortModeChange = viewModel::onSortModeChange,
                    onChapterMatchModeChange = viewModel::onChapterMatchModeChange,
                    extraActions = listOf(
                        SheetMenuAction(
                            id = "open_source_manage",
                            label = stringResource(R.string.book_source_manage),
                            onClick = {
                                context.startActivity(
                                    MainActivity.createBookSourceManageIntent(context)
                                )
                            },
                        )
                    ),
                ),
            ),
            SheetAction(
                onClick = { showMigrationOptions = true },
                icon = Icons.Outlined.Settings,
                contentDescription = stringResource(R.string.setting),
            ),
        ),
        endSheetActions = buildList<SheetAction> {
            if (isSearching || isPaused) {
                add(
                    SheetAction(
                        onClick = {
                            if (isPaused) viewModel.resumeSearch() else viewModel.pauseSearch()
                        },
                        icon = if (isPaused) Icons.Default.PlayArrow else Icons.Default.PauseCircleOutline,
                        contentDescription = stringResource(
                            if (isPaused) R.string.resume else R.string.pause
                        ),
                    )
                )
                add(
                    SheetAction(
                        onClick = { viewModel.cancelSearch() },
                        icon = Icons.Default.Stop,
                        contentDescription = stringResource(R.string.stop),
                    )
                )
            } else {
                add(
                    SheetAction(
                        onClick = { viewModel.startSearch() },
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
        }.toImmutableList(),
    ) {
        AppTextField(
            value = searchQuery,
            backgroundColor = LegadoTheme.colorScheme.surface,
            onValueChange = {
                searchQuery = it
                viewModel.screen(it)
            },
            label = stringResource(R.string.screen),
            modifier = Modifier.fillMaxWidth()
        )
        val progress by viewModel.changeSourceProgress.collectAsStateWithLifecycle()
        ChangeSourceProgress(
            searching = isSearching,
            paused = isPaused,
            processed = progress.first,
            total = progress.second,
            count = items.size,
            onToggleSelected = toggleSelectedPosition,
            showingSelected = showingSelected,
        )
        ChangeSourceResultList(
            rows = items,
            listState = resultListState,
            loading = isSearching || isPaused,
            showWordCount = loadWordCount,
            showChapterMatch = loadToc,
            selectedBookKey = oldBook.primaryStr(),
            bookScoreFlow = viewModel::bookScoreFlow,
            onBookScoreClick = viewModel::onBookScoreClick,
            onSelect = { item ->
                if (!isCurrentBookSource(item, oldBook.primaryStr())) {
                    if (!item.sameBookTypeLocal(oldBook.type)) {
                        mismatchBook = item
                    } else if (canAddAsNew) {
                        actionBook = item
                    } else {
                        performAction(item, true)
                    }
                }
            },
            onTop = viewModel::topSource,
            onBottom = viewModel::bottomSource,
            onEdit = onEditSource ?: { origin ->
                editSourceResult.launch(MainActivity.createBookSourceEditIntent(context, origin))
            },
            onDisable = viewModel::disableSource,
            onDelete = { item ->
                viewModel.del(item)
                if (isCurrentBookSource(item, oldBook.primaryStr())) {
                    viewModel.autoChangeSource(oldBook.type) { book, toc, source ->
                        onReplace(source, book, toc, settings.migrationOptions())
                    }
                }
            },
        )
        Spacer(modifier = Modifier.height(16.dp))
    }

    AppAlertDialog(
        data = mismatchBook,
        onDismissRequest = { mismatchBook = null },
        title = stringResource(R.string.book_type_different),
        text = stringResource(R.string.soure_change_source),
        confirmText = stringResource(android.R.string.ok),
        onConfirm = { searchBook ->
            mismatchBook = null
            if (canAddAsNew) {
                actionBook = searchBook
            } else {
                performAction(searchBook, true)
            }
        },
        dismissText = stringResource(android.R.string.cancel),
        onDismiss = { mismatchBook = null }
    )
    if (canAddAsNew) {
        AppAlertDialog(
            data = actionBook,
            onDismissRequest = { actionBook = null },
            title = stringResource(R.string.change_source_option_title),
            dismissText = stringResource(R.string.add_as_new_book),
            onDismiss = { actionBook?.let { performAction(it, false) } },
            confirmText = stringResource(R.string.replace_current_book),
            onConfirm = { performAction(it, true) }
        )
    }
    BookshelfConflictSheet(
        conflict = shelfConflict?.conflict,
        onDismissRequest = { shelfConflict = null },
        onOpenExistingBook = { summary ->
            // 先收起冲突 Sheet 再跳转，否则返回本页时它会重新显示并吃掉一次返回键。
            shelfConflict = null
            context.startActivity(
                MainActivity.createBookInfoIntent(
                    context = context,
                    name = summary.name,
                    author = summary.author,
                    bookUrl = summary.bookUrl,
                    origin = summary.origin,
                    coverPath = summary.displayCover,
                )
            )
        },
        onCoexist = { existingBookUrl, options ->
            val pending = shelfConflict
            shelfConflict = null
            if (pending != null) {
                // 共存也必须兑现 Sheet 上勾选的数据项，否则同一个交互在换源入口与其它入口
                // 语义不一致。这里只按选项把已有作品的字段复制到新书，不碰阅读记录。
                viewModel.loadShelfBook(existingBookUrl) { existingBook ->
                    existingBook?.copyMigratableFieldsTo(pending.newBook, options)
                    onAddAsNew(pending.newBook, pending.toc)
                    context.toastOnUi(bookAddedToShelfText)
                }
            }
        },
        onMigrate = { existingBookUrl, options ->
            val pending = shelfConflict
            shelfConflict = null
            if (pending != null) {
                viewModel.loadShelfBook(existingBookUrl) { oldBook ->
                    if (oldBook != null) {
                        onReplaceConflict?.invoke(
                            oldBook,
                            pending.source,
                            pending.newBook,
                            pending.toc,
                            options,
                        )
                    }
                    onDismissRequest()
                }
            }
        },
    )
    AppAlertDialog(
        data = emptyScopeName,
        onDismissRequest = viewModel::dismissEmptyScopeSearch,
        title = stringResource(R.string.draw),
        textProvider = {
            stringResource(
                R.string.search_empty_scope_switch_all,
                emptyScopeName.orEmpty(),
            )
        },
        confirmText = stringResource(R.string.ok),
        onConfirm = { viewModel.confirmEmptyScopeSearch() },
        dismissText = stringResource(R.string.cancel),
        onDismiss = viewModel::dismissEmptyScopeSearch,
    )
    AppAlertDialog(
        show = loadingAction,
        onDismissRequest = {},
        content = {
            Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                AppCircularProgressIndicator()
            }
        }
    )
    ChangeSourceMigrationOptionsSheet(
        show = showMigrationOptions,
        title = stringResource(R.string.change_source_options),
        initialOptions = settings.migrationOptions(),
        onDismissRequest = { showMigrationOptions = false },
        onConfirm = { options ->
            viewModel.setMigrationOptions(options)
            showMigrationOptions = false
        }
    )

    val groups by viewModel.enabledGroups.collectAsStateWithLifecycle(initialValue = emptyList())
    val enabledSources by viewModel.enabledSources.collectAsStateWithLifecycle()
    val scopeState by viewModel.scopeUiState.collectAsStateWithLifecycle()
    ScopeSelectSheet(
        show = show && showFilterSheet,
        onDismissRequest = { showFilterSheet = false },
        isAll = scopeState.isAll,
        onSelectAll = { viewModel.selectAllScope() },
        groups = groups,
        selectedGroups = scopeState.displayNames,
        onToggleGroup = { viewModel.toggleScopeGroup(it) },
        sources = enabledSources,
        selectedSources = scopeState.sourceUrls,
        onToggleSource = { viewModel.toggleScopeSource(it) },
        isSourceScope = scopeState.isSource,
        onApplyScope = { selection ->
            viewModel.applyScopeSelection(selection)
            showFilterSheet = false
        }
    )
}
