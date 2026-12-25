package io.legado.app.ui.book.read.sheet

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DownloadForOffline
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FindReplace
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Numbers
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.outlined.DownloadForOffline
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.collectAsState
import io.legado.app.R
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.Bookmark
import io.legado.app.help.book.isLocal
import io.legado.app.help.book.isLocalTxt
import io.legado.app.domain.model.ChapterSourceOverride
import io.legado.app.ui.book.read.ReadMenuSourceDropdown
import io.legado.app.ui.book.read.ReadMenuSingleChapterBadge
import io.legado.app.ui.book.read.readMenuSourceContent
import io.legado.app.ui.book.read.readMenuSourceDescription
import io.legado.app.ui.book.toc.DownloadState
import io.legado.app.ui.book.toc.TocBookmarkItemUi
import io.legado.app.ui.book.toc.TocEffect
import io.legado.app.ui.book.toc.TocIntent
import io.legado.app.ui.book.toc.TocItemUi
import io.legado.app.ui.book.toc.TocMarkingItemUi
import io.legado.app.ui.book.toc.TocUiState
import io.legado.app.ui.book.toc.TocViewModel
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.widget.components.AppFloatingActionButtonMenu
import io.legado.app.ui.widget.components.ChapterStatusIcons
import io.legado.app.ui.widget.components.EmptyMessage
import io.legado.app.ui.widget.components.FabMenuItem
import io.legado.app.ui.widget.components.bookmark.BookmarkEditSheet
import io.legado.app.ui.widget.components.card.NormalCard
import io.legado.app.ui.widget.components.card.TextCard
import io.legado.app.ui.widget.components.icon.AppIcon
import io.legado.app.ui.widget.components.image.cover.CoilBookCover
import io.legado.app.ui.widget.components.lazylist.FastScrollLazyColumn
import io.legado.app.ui.widget.components.menu.AppAction
import io.legado.app.ui.widget.components.menu.AppActionGroup
import io.legado.app.ui.widget.components.menu.AppActionMenu
import io.legado.app.ui.widget.components.modalBottomSheet.AppModalBottomSheet
import io.legado.app.ui.widget.components.progressIndicator.AppContainedLoadingIndicator
import io.legado.app.ui.widget.components.tabRow.CardTabRow
import io.legado.app.ui.widget.components.text.AppText
import io.legado.app.utils.HtmlFormatter
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class ReaderBookSheetTab {
    Information,
    Toc,
    Bookmarks,
    Marks,
}

@Composable
fun ReaderBookSheetRoute(
    show: Boolean,
    bookUrl: String,
    initialTab: ReaderBookSheetTab,
    onDismissRequest: () -> Unit,
    onChapterClick: (chapterIndex: Int, chapterPos: Int) -> Unit,
    currentChapterIndex: Int? = null,
    onOpenFullBookInfo: () -> Unit,
    onOpenFullToc: (initialPage: Int) -> Unit,
    /** 书签页跳转：携带完整书签供跳转前校验。 */
    onBookmarkNavigate: (Bookmark) -> Unit = { _ -> },
    /** 笔记页跳转：携带完整展示项供跳转前校验。 */
    onMarkingNavigate: (TocMarkingItemUi) -> Unit = { _ -> },
    /** 笔记页点击进入 MarkingSheet 编辑。 */
    onMarkingEdit: (markingId: String) -> Unit = {},
    bookSource: BookSource? = null,
    onOpenChapterUrl: () -> Unit = {},
    onToggleReadUrlInBrowser: () -> Unit = {},
    sourceActions: ReaderBookSourceActions? = null,
    /** 当前章是否可付费；决定书源菜单里「章节付费」是否出现，与顶栏同一判定。 */
    chapterPayable: Boolean = false,
    chapterSource: ChapterSourceOverride? = null,
    restoringChapterSource: Boolean = false,
    /**
     * 「本地目录规则」：只对本地 txt 书出现，由宿主导航到规则预览页；应用结果走书页结果通道
     * 回灌阅读页，规则保存后本面板会随 `bookRepository.flowBook` 自动刷新。
     */
    onEditLocalTocRule: (String?) -> Unit = {},
    /** 宿主内存中的 Book：与顶栏更多菜单同源，不依赖 books 表查询是否命中。 */
    book: Book? = null,
    viewModel: TocViewModel = koinViewModel(key = "reader-book-sheet-$bookUrl"),
) {
    // 组合期同步绑定，早于订阅建立：首次打开不再赌 LaunchedEffect
    // 与订阅的先后顺序，也不再赌 flowBook 是否已从 books 表发射。
    viewModel.bindBook(bookUrl, book)
    val currentBook by rememberUpdatedState(book)
    val context = LocalContext.current
    var pendingExportMarkdown by remember { mutableStateOf(false) }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("*/*")
    ) { uri: Uri? ->
        uri?.let { viewModel.onIntent(TocIntent.ExportBookmarks(it, pendingExportMarkdown)) }
    }

    LaunchedEffect(bookUrl) {
        viewModel.onIntent(TocIntent.LoadBook(bookUrl, currentBook))
    }
    LaunchedEffect(viewModel) {
        viewModel.effects.collectLatest { effect ->
            when (effect) {
                is TocEffect.ShowMessage ->
                    Toast.makeText(context, effect.message, Toast.LENGTH_SHORT).show()
            }
        }
    }

    // 不传 TocUiState 快照：玻璃 sheet 的 content 会被注册到 root dialog host 的
    // 另一个 composition，Compose 记忆化的 lambda 会把捕获的值固化成首帧。
    // StateFlow 是稳定引用，订阅发生在消费侧时更新才能穿透这条边界。
    ReaderBookSheet(
        show = show,
        screenStateFlow = viewModel.screenState,
        hostBook = book,
        initialTab = initialTab,
        onDismissRequest = {
            viewModel.onIntent(TocIntent.ClearSelection)
            viewModel.onIntent(TocIntent.SetSearchQuery(""))
            onDismissRequest()
        },
        onIntent = viewModel::onIntent,
        onChapterClick = { index -> onChapterClick(index, 0) },
        currentChapterIndex = currentChapterIndex,
        onBookmarkNavigate = onBookmarkNavigate,
        onMarkingNavigate = onMarkingNavigate,
        onMarkingEdit = onMarkingEdit,
        onOpenFullScreen = { tab ->
            when (tab) {
                ReaderBookSheetTab.Information -> onOpenFullBookInfo()
                ReaderBookSheetTab.Toc -> {
                    onOpenFullToc(0)
                }

                ReaderBookSheetTab.Bookmarks -> {
                    onOpenFullToc(1)
                }

                // 笔记页暂无对应的全屏页。
                ReaderBookSheetTab.Marks -> Unit
            }
        },
        onEditLocalTocRule = onEditLocalTocRule,
        onExportBookmarks = { isMarkdown, fileName ->
            pendingExportMarkdown = isMarkdown
            exportLauncher.launch(fileName)
        },
        bookSource = bookSource,
        onOpenFullBookInfo = onOpenFullBookInfo,
        onOpenChapterUrl = onOpenChapterUrl,
        onToggleReadUrlInBrowser = onToggleReadUrlInBrowser,
        sourceActions = sourceActions,
        chapterPayable = chapterPayable,
        chapterSource = chapterSource,
        restoringChapterSource = restoringChapterSource,
    )
}

@Composable
private fun ReaderBookSheet(
    show: Boolean,
    screenStateFlow: StateFlow<TocUiState>,
    hostBook: Book?,
    initialTab: ReaderBookSheetTab,
    onDismissRequest: () -> Unit,
    onIntent: (TocIntent) -> Unit,
    onChapterClick: (Int) -> Unit,
    currentChapterIndex: Int?,
    onBookmarkNavigate: (Bookmark) -> Unit,
    onMarkingNavigate: (TocMarkingItemUi) -> Unit,
    onMarkingEdit: (String) -> Unit,
    onOpenFullScreen: (ReaderBookSheetTab) -> Unit,
    onEditLocalTocRule: (String?) -> Unit,
    onExportBookmarks: (isMarkdown: Boolean, fileName: String) -> Unit,
    bookSource: BookSource? = null,
    onOpenFullBookInfo: () -> Unit = {},
    onOpenChapterUrl: () -> Unit = {},
    onToggleReadUrlInBrowser: () -> Unit = {},
    sourceActions: ReaderBookSourceActions? = null,
    chapterPayable: Boolean = false,
    chapterSource: ChapterSourceOverride? = null,
    restoringChapterSource: Boolean = false,
) {
    val initialPage = initialTab.ordinal
    val pagerState = rememberPagerState(initialPage = initialPage) { ReaderBookSheetTab.entries.size }
    val scope = rememberCoroutineScope()
    var editingBookmark by remember { mutableStateOf<Bookmark?>(null) }

    val density = LocalDensity.current
    val maxHeight = with(density) {
        LocalWindowInfo.current.containerSize.height.toDp() * 0.72f
    }

    LaunchedEffect(show, initialPage) {
        if (show) pagerState.scrollToPage(initialPage)
    }
    AppModalBottomSheet(
        show = show,
        onDismissRequest = onDismissRequest,
        animateContentSize = false,
        contentPaddingEnabled = false,
        modifier = Modifier
            .heightIn(max = maxHeight),
    ) {
        // 这里的 content 在 Miuix 玻璃 sheet 下由 root dialog host 的另一个 composition
        // 执行。订阅必须发生在消费侧：上游只传稳定的 StateFlow 引用，StateFlow 的值变化
        // 直接 invalidate 本 composition 的作用域，不依赖 content lambda 是否被重建。
        val rawState by screenStateFlow.collectAsState()
        val state = remember(rawState, hostBook) {
            if (hostBook != null && rawState.book == null) {
                rawState.copy(book = hostBook)
            } else rawState
        }
        BackHandler(enabled = show && state.action.selectedIds.isNotEmpty()) {
            onIntent(TocIntent.ClearSelection)
        }
        Box(modifier = Modifier.padding(horizontal = 16.dp)) {
            ReaderBookHeader(
                book = state.book,
                bookSource = bookSource,
                onOpenBookInfo = onOpenFullBookInfo,
                onOpenChapterUrl = onOpenChapterUrl,
                onToggleReadUrlInBrowser = onToggleReadUrlInBrowser,
                sourceActions = sourceActions,
                chapterPayable = chapterPayable,
                chapterSource = chapterSource,
                restoringChapterSource = restoringChapterSource,
            )
        }
        CardTabRow(
            tabTitles = listOf(
                stringResource(R.string.information),
                stringResource(R.string.chapter_list),
                stringResource(R.string.bookmark),
                stringResource(R.string.marks),
            ),
            selectedTabIndex = pagerState.currentPage,
            onTabSelected = {
                onIntent(TocIntent.SetSearchQuery(""))
                onIntent(TocIntent.ClearSelection)
                scope.launch { pagerState.animateScrollToPage(it) }
            },
            onTabLongClick = { index ->
                val tab = ReaderBookSheetTab.entries[index]
                if (tab != ReaderBookSheetTab.Marks) {
                    onDismissRequest()
                    onOpenFullScreen(tab)
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, top = 8.dp, end = 16.dp),
        )
        HorizontalPager(
            state = pagerState,
            // Sheet 内到边界时，平台 stretch 过冲会在松手后反向回弹。
            overscrollEffect = null,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
        ) { page ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
            ) {
                when (ReaderBookSheetTab.entries[page]) {
                    ReaderBookSheetTab.Information -> ReaderBookInformation(
                        book = state.book,
                    )

                    ReaderBookSheetTab.Toc -> ReaderBookTocPage(
                        state = state,
                        onIntent = onIntent,
                        onChapterClick = onChapterClick,
                        currentChapterIndex = currentChapterIndex,
                        onEditLocalTocRule = onEditLocalTocRule,
                    )

                    ReaderBookSheetTab.Bookmarks -> ReaderBookBookmarksPage(
                        state = state,
                        onIntent = onIntent,
                        onBookmarkNavigate = onBookmarkNavigate,
                        onEditBookmark = { editingBookmark = it },
                        onExportBookmarks = onExportBookmarks,
                    )

                    ReaderBookSheetTab.Marks -> ReaderBookMarkingsPage(
                        markings = state.markings,
                        currentChapterIndex = state.book?.durChapterIndex,
                        currentBookUrl = state.book?.bookUrl,
                        onMarkingNavigate = onMarkingNavigate,
                        onMarkingEdit = onMarkingEdit,
                    )
                }
            }
        }
    }

    val bookmark = editingBookmark
    BookmarkEditSheet(
        show = bookmark != null,
        bookmark = bookmark ?: remember { Bookmark() },
        onDismiss = { editingBookmark = null },
        onSave = {
            onIntent(TocIntent.UpdateBookmark(it))
            editingBookmark = null
        },
        onDelete = {
            onIntent(TocIntent.DeleteBookmark(it))
            editingBookmark = null
        },
    )
}

@Stable
data class ReaderBookSourceActions(
    val onLogin: () -> Unit = {},
    val onPay: () -> Unit = {},
    val onRestore: () -> Unit = {},
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ReaderBookHeader(
    book: Book?,
    bookSource: BookSource? = null,
    onOpenBookInfo: (() -> Unit)? = null,
    onOpenChapterUrl: (() -> Unit)? = null,
    onToggleReadUrlInBrowser: (() -> Unit)? = null,
    sourceActions: ReaderBookSourceActions? = null,
    chapterPayable: Boolean = false,
    chapterSource: ChapterSourceOverride? = null,
    restoringChapterSource: Boolean = false,
) {
    val current = ((book?.durChapterIndex ?: -1) + 1).coerceAtLeast(0)
    val total = book?.totalChapterNum?.coerceAtLeast(0) ?: 0
    val isLocal = book?.isLocal == true
    var sourceMenuExpanded by remember(book?.bookUrl, chapterSource) { mutableStateOf(false) }

    Row(
        modifier = Modifier
            .fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CoilBookCover(
            name = book?.name,
            author = book?.author,
            path = book?.getDisplayCover(),
            sourceOrigin = book?.origin,
            // 阅读抽屉也是书维度场景，本地优先不跑书源脚本
            bookUrl = book?.bookUrl,
            preferCache = true,
            modifier = Modifier.width(40.dp),
        )
        Column(
            modifier = Modifier.weight(1f),
        ) {
            AppText(
                text = book?.name.orEmpty(),
                modifier = if (onOpenBookInfo != null) {
                    Modifier.clickable { onOpenBookInfo() }
                } else {
                    Modifier
                },
                style = LegadoTheme.typography.labelLargeEmphasized,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AppText(
                    modifier = Modifier
                        .padding(end = 16.dp)
                        .basicMarquee()
                        .weight(1f)
                        .then(
                            if (!isLocal && onOpenChapterUrl != null) {
                                Modifier.combinedClickable(
                                    onClick = { onOpenChapterUrl() },
                                    onLongClick = onToggleReadUrlInBrowser,
                                )
                            } else {
                                Modifier
                            }
                        ),
                    text = book?.durChapterTitle.orEmpty(),
                    style = LegadoTheme.typography.labelSmallEmphasized,
                    color = LegadoTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                TextCard(
                    backgroundColor = LegadoTheme.colorScheme.onSheetContent,
                    text = if (total > 0) "$current / $total" else "--",
                )
            }
            if (!isLocal && sourceActions != null && book != null) {
                val menuContent = readMenuSourceContent(
                    chapterSource != null,
                    !bookSource?.loginUrl.isNullOrBlank(),
                    chapterPayable,
                )
                val description = if (chapterSource != null) {
                    readMenuSourceDescription(book.originName, chapterSource.originName)
                } else book.originName
                Box {
                    Row(
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .clickable(enabled = menuContent.hasContent) { sourceMenuExpanded = true }
                            .semantics(mergeDescendants = true) { contentDescription = description },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        AppText(
                            text = chapterSource?.originName ?: book.originName,
                            modifier = Modifier.weight(1f, fill = false).clearAndSetSemantics { },
                            style = LegadoTheme.typography.labelSmall,
                            color = LegadoTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (chapterSource != null) ReadMenuSingleChapterBadge()
                    }
                    ReadMenuSourceDropdown(
                        expanded = sourceMenuExpanded,
                        modifier = Modifier.matchParentSize(),
                        onDismissRequest = { sourceMenuExpanded = false },
                        bookSource = bookSource,
                        chapterSource = chapterSource,
                        restoring = restoringChapterSource,
                        payVisible = chapterPayable,
                        onLogin = sourceActions.onLogin,
                        onPay = sourceActions.onPay,
                        onRestore = sourceActions.onRestore,
                    )
                }
            }
        }
    }
}

@Stable
data class ReaderBookHeaderState(
    val bookUrl: String,
    val sourceUrl: String,
    val sourceName: String,
    val title: String,
    val author: String,
    val coverUrl: String? = null,
    val customCoverUrl: String? = null,
    val chapterTitle: String,
    val chapterIndex: Int,
    val chapterCount: Int,
)

@Composable
internal fun ReaderBookHeader(state: ReaderBookHeaderState) {
    ReaderBookHeader(
        book = Book(
            bookUrl = state.bookUrl,
            origin = state.sourceUrl,
            originName = state.sourceName,
            name = state.title,
            author = state.author,
            coverUrl = state.coverUrl,
            customCoverUrl = state.customCoverUrl,
            durChapterTitle = state.chapterTitle,
            durChapterIndex = state.chapterIndex,
            totalChapterNum = state.chapterCount,
        ),
    )
}

@Composable
private fun ReaderBookInformation(
    book: Book?,
) {
    // 简介直接以 book.intro 原样塑进 Text 会有问题：部分书源的简介带
    // <usehtml>/<useweb>/<md> 前缀、<button>@onclick:JS</button> 与 HTML 标签，
    // 展示出来就是一堆调用源码；formatDisplayText 还会给每行补段首缩进
    // （两个全角空格），与详情页观感不一致。
    // 这里改用与详情页同一套解析规则的 formatReadableText 清洗——去前缀、
    // 丢弃 @onclick:JS 片段（只保留按钮文字，如“💬 本书讨论”）、不补缩进。
    // 注意：LazyColumn 的 content lambda 不是 composable 作用域，remember 必须
    // 提在本函数体开头调用。
    val rawIntro = book?.getDisplayIntro()?.takeIf { it.isNotBlank() }
    val formattedIntro = remember(rawIntro) {
        rawIntro?.let { HtmlFormatter.formatReadableText(it) }
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item { InformationRow(stringResource(R.string.author), book?.author.orEmpty()) }
        item {
            InformationRow(
                stringResource(R.string.book_source),
                book?.originName?.ifBlank { book.origin }.orEmpty(),
            )
        }
        book?.remark?.takeIf { it.isNotBlank() }?.let { remark ->
            item { InformationRow(stringResource(R.string.book_remark), remark) }
        }
        if (!formattedIntro.isNullOrBlank()) {
            item { InformationRow(stringResource(R.string.book_intro), formattedIntro) }
        }
    }
}

@Composable
private fun InformationRow(label: String, value: String) {
    NormalCard(
        cornerRadius = 14.dp,
        containerColor = LegadoTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            AppText(
                text = label,
                style = LegadoTheme.typography.labelMediumEmphasized,
                color = LegadoTheme.colorScheme.primary,
            )
            AppText(
                text = value.ifBlank { "--" },
                style = LegadoTheme.typography.bodyMedium,
                color = LegadoTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun CompactSearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(10.dp)
    BasicTextField(
        value = query,
        onValueChange = onQueryChange,
        modifier = modifier
            .height(32.dp)
            .clip(shape)
            .background(LegadoTheme.colorScheme.surfaceContainerLow),
        singleLine = true,
        textStyle = LegadoTheme.typography.bodySmall.copy(
            color = LegadoTheme.colorScheme.onSurface,
        ),
        cursorBrush = SolidColor(LegadoTheme.colorScheme.primary),
        decorationBox = { innerTextField ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                AppIcon(
                    imageVector = Icons.Default.Search,
                    contentDescription = null,
                    tint = LegadoTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(14.dp),
                )
                Box(
                    modifier = Modifier.weight(1f),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (query.isEmpty()) {
                        AppText(
                            text = placeholder,
                            style = LegadoTheme.typography.labelSmall,
                            color = LegadoTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    innerTextField()
                }
            }
        },
    )
}

@Composable
private fun CompactToolIconBox(
    selected: Boolean,
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
) {
    val containerColor = if (selected) {
        LegadoTheme.colorScheme.secondaryContainer
    } else {
        LegadoTheme.colorScheme.surfaceContainerLow
    }
    val contentColor = if (selected) {
        LegadoTheme.colorScheme.onSecondaryContainer
    } else {
        LegadoTheme.colorScheme.onSurfaceVariant
    }
    Box(
        modifier = Modifier
            .size(32.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(containerColor)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        AppIcon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = contentColor,
            modifier = Modifier.size(16.dp),
        )
    }
}

@Composable
private fun ReaderBookTocPage(
    state: TocUiState,
    onIntent: (TocIntent) -> Unit,
    onChapterClick: (Int) -> Unit,
    currentChapterIndex: Int?,
    onEditLocalTocRule: (String?) -> Unit,
) {
    val action = state.action
    val listState = rememberLazyListState()
    val focusRequester = remember { FocusRequester() }
    var menuExpanded by rememberSaveable { mutableStateOf(false) }
    var fabExpanded by rememberSaveable { mutableStateOf(false) }
    val selected = action.selectedIds.isNotEmpty()
    val selectAllText = stringResource(R.string.select_all)
    val loadingText = stringResource(R.string.loading)
    // 加载态只是一次反馈，不能成为内容显示不出来的闸门：章节到达后立即渲染列表。
    val showLoading = state.isLoading && state.action.items.isEmpty()
    val invertText = stringResource(R.string.invert_selection)
    val bookmarkText = stringResource(R.string.bookmark_add)
    val downloadSelectedText = stringResource(
        R.string.download_selected_count,
        action.selectedIds.size,
    )
    val cancelText = stringResource(R.string.cancel)
    val deleteAssignmentText = stringResource(R.string.cast_assignment_delete)
    val deleteAudioText = stringResource(R.string.read_aloud_audio_download_delete)
    val fabItems = remember(
        selected,
        action.selectedIds,
        selectAllText,
        invertText,
        bookmarkText,
        downloadSelectedText,
        deleteAssignmentText,
        deleteAudioText,
        cancelText,
    ) {
        listOf(
            FabMenuItem(Icons.Default.SelectAll, selectAllText) {
                onIntent(TocIntent.SelectAll)
            },
            FabMenuItem(Icons.Default.SwapVert, invertText) {
                onIntent(TocIntent.InvertSelection)
            },
            FabMenuItem(Icons.Default.BookmarkAdd, bookmarkText) {
                onIntent(TocIntent.AddBookmarksForSelected)
            },
            FabMenuItem(Icons.Default.Download, downloadSelectedText) {
                onIntent(TocIntent.DownloadSelected)
            },
            FabMenuItem(Icons.Default.Groups, deleteAssignmentText) {
                onIntent(TocIntent.DeleteAssignmentsForSelected)
            },
            FabMenuItem(Icons.Default.DownloadForOffline, deleteAudioText) {
                onIntent(TocIntent.DeleteAudioDownloadsForSelected)
            },
            FabMenuItem(Icons.Default.Clear, cancelText) {
                onIntent(TocIntent.ClearSelection)
            },
        )
    }
    LaunchedEffect(selected) {
        fabExpanded = false
    }
    LaunchedEffect(
        state.book?.totalChapterNum,
        state.isReverse,
        action.items.isNotEmpty(),
        currentChapterIndex,
    ) {
        val currentIndex = action.items.indexOfFirst {
            it.id == (currentChapterIndex ?: state.book?.durChapterIndex)
        }
        if (currentIndex >= 0) listState.scrollToItem(currentIndex)
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CompactSearchField(
                query = action.searchKey,
                onQueryChange = { onIntent(TocIntent.SetSearchQuery(it)) },
                placeholder = stringResource(R.string.search_chapters),
                modifier = Modifier.weight(1f),
            )
            CompactToolIconBox(
                selected = action.useReplace,
                icon = Icons.Default.FindReplace,
                contentDescription = stringResource(R.string.use_replace_rule),
                onClick = { onIntent(TocIntent.ToggleUseReplace) },
            )
            CompactToolIconBox(
                selected = action.showWordCount,
                icon = Icons.Default.Numbers,
                contentDescription = stringResource(R.string.show_word_count),
                onClick = { onIntent(TocIntent.ToggleShowWordCount) },
            )
            CompactToolIconBox(
                selected = state.isReverse,
                icon = Icons.Default.SwapVert,
                contentDescription = stringResource(R.string.reverse_toc),
                onClick = { onIntent(TocIntent.ReverseToc) },
            )
            Box {
                CompactToolIconBox(
                    selected = menuExpanded,
                    icon = Icons.Default.MoreVert,
                    contentDescription = stringResource(R.string.more_menu),
                    onClick = { menuExpanded = !menuExpanded },
                )
                // 展开态还要给工具按钮做高亮，开合留给页面；入口只渲染弹层。
                AppActionMenu(
                    groups = readerBookTocMenuGroups(state),
                    onAction = { id ->
                        readerBookTocActionFor(id, state, onIntent, onEditLocalTocRule)
                    },
                    modifier = Modifier.matchParentSize(),
                    embeddedExpanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                    trigger = {},
                )
            }
        }
        Box(modifier = Modifier.weight(1f)) {
            if (showLoading) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .semantics { contentDescription = loadingText },
                    contentAlignment = Alignment.Center,
                ) {
                    AppContainedLoadingIndicator()
                }
            } else {
                ReaderSheetChapterList(
                    state = state,
                    listState = listState,
                    onIntent = onIntent,
                    onChapterClick = onChapterClick,
                    currentChapterIndex = currentChapterIndex,
                )
            }
            AppFloatingActionButtonMenu(
                expanded = fabExpanded,
                onExpandedChange = { fabExpanded = it },
                items = fabItems,
                visible = selected,
                focusRequester = focusRequester,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .offset(x = 8.dp, y = 8.dp),
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ReaderSheetChapterList(
    state: TocUiState,
    listState: androidx.compose.foundation.lazy.LazyListState,
    onIntent: (TocIntent) -> Unit,
    onChapterClick: (Int) -> Unit,
    currentChapterIndex: Int?,
) {
    FastScrollLazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 88.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        items(
            items = state.action.items,
            key = { item -> if (item.isVolume) "sheet-volume-${item.id}" else "sheet-chapter-${item.id}" },
            contentType = { item -> if (item.isVolume) "volume" else "chapter" },
        ) { item ->
            if (item.isVolume) {
                ReaderSheetVolumeItem(
                    item = item,
                    collapsed = item.id in state.collapsedVolumes,
                    onClick = { onIntent(TocIntent.ToggleVolume(item.id)) },
                    modifier = Modifier.animateItem(),
                )
            } else {
                ReaderSheetChapterItem(
                    item = item.copy(
                        isDur = item.id == (currentChapterIndex ?: state.book?.durChapterIndex),
                    ),
                    showWordCount = state.action.showWordCount,
                    selectionMode = state.action.selectedIds.isNotEmpty(),
                    onClick = {
                        if (state.action.selectedIds.isNotEmpty()) {
                            onIntent(TocIntent.ToggleSelection(item.id))
                        } else {
                            onChapterClick(item.id)
                        }
                    },
                    onLongClick = { onIntent(TocIntent.ToggleSelection(item.id)) },
                    onDownloadClick = { onIntent(TocIntent.DownloadChapter(item.id)) },
                    modifier = Modifier.animateItem(),
                )
            }
        }
    }
}

@Composable
private fun ReaderSheetVolumeItem(
    item: TocItemUi,
    collapsed: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    NormalCard(
        onClick = onClick,
        cornerRadius = 12.dp,
        containerColor = LegadoTheme.colorScheme.surfaceContainerLow,
        modifier = modifier
            .fillMaxWidth()
            .padding(start = (item.tocLevel.coerceIn(0, 6) * 10).dp),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AppIcon(
                imageVector = Icons.Default.ExpandMore,
                contentDescription = null,
                modifier = Modifier
                    .size(18.dp)
                    .rotate(if (collapsed) -90f else 0f),
                tint = LegadoTheme.colorScheme.primary,
            )
            AppText(
                text = item.title,
                style = LegadoTheme.typography.labelLargeEmphasized,
                modifier = Modifier.padding(start = 8.dp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun ReaderSheetChapterItem(
    item: TocItemUi,
    showWordCount: Boolean,
    selectionMode: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onDownloadClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val containerColor = when {
        item.isSelected -> LegadoTheme.colorScheme.primaryContainer
        item.isDur -> LegadoTheme.colorScheme.secondaryContainer
        else -> LegadoTheme.colorScheme.surfaceContainerLow
    }
    val contentColor = when {
        item.isSelected -> LegadoTheme.colorScheme.onPrimaryContainer
        item.isDur -> LegadoTheme.colorScheme.onSecondaryContainer
        else -> LegadoTheme.colorScheme.onSurface
    }
    NormalCard(
        onClick = onClick,
        onLongClick = onLongClick,
        cornerRadius = 12.dp,
        containerColor = containerColor,
        contentColor = contentColor,
        modifier = modifier
            .fillMaxWidth()
            .padding(start = (item.tocLevel.coerceIn(0, 6) * 10).dp),
    ) {
        Column(
            modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 12.dp, bottom = 12.dp),
        ) {
            // 尾部状态图标跟随标题行居中，而不是跟随「标题 + 附加信息」整列居中，
            // 否则有 tag 时图标会落在两行之间，且没有 tag 时还会被标题行的底部留白顶偏。
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (item.isVip && !item.isPay) {
                    AppIcon(
                        imageVector = Icons.Default.Lock,
                        contentDescription = stringResource(R.string.a11y_vip_locked),
                        tint = LegadoTheme.colorScheme.error,
                        modifier = Modifier
                            .size(14.dp)
                            .padding(end = 4.dp),
                    )
                }
                AppText(
                    text = item.title,
                    modifier = Modifier.weight(1f),
                    style = LegadoTheme.typography.labelMediumEmphasized,
                    color = contentColor,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                ChapterStatusIcons(
                    item = item,
                    iconSize = 14.dp,
                    spacing = 3.dp,
                    modifier = Modifier.padding(start = 4.dp),
                )
                ReaderSheetChapterStatus(
                    item = item,
                    showWordCount = showWordCount,
                    enabled = !selectionMode,
                    onDownloadClick = onDownloadClick,
                )
            }
            if (!item.tag.isNullOrBlank()) {
                AppText(
                    text = item.tag,
                    modifier = Modifier.padding(top = 2.dp),
                    style = LegadoTheme.typography.labelSmall,
                    color = contentColor.copy(alpha = 0.72f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun ReaderSheetChapterStatus(
    item: TocItemUi,
    showWordCount: Boolean,
    enabled: Boolean,
    onDownloadClick: () -> Unit,
) {
    val showCount = showWordCount &&
        !item.wordCount.isNullOrBlank() &&
        (item.downloadState == DownloadState.LOCAL || item.downloadState == DownloadState.SUCCESS)
    when {
        showCount -> NormalCard(
            cornerRadius = 8.dp,
            containerColor = if (item.isDur) {
                LegadoTheme.colorScheme.primaryContainer
            } else {
                LegadoTheme.colorScheme.surfaceContainer
            },
            modifier = Modifier.padding(horizontal = 8.dp),
        ) {
            AppText(
                text = item.wordCount,
                style = LegadoTheme.typography.labelSmallEmphasized.copy(fontSize = 8.sp),
                color = if (item.isDur) {
                    LegadoTheme.colorScheme.onPrimaryContainer
                } else {
                    LegadoTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
        item.isDur -> ReaderSheetStatusIcon(Icons.Default.LocationOn)
        item.downloadState == DownloadState.DOWNLOADING -> AppContainedLoadingIndicator(
            modifier = Modifier
                .padding(horizontal = 8.dp)
                .size(16.dp),
        )
        item.downloadState == DownloadState.SUCCESS -> ReaderSheetStatusIcon(
            imageVector = Icons.Default.CheckCircle,
        )
        item.downloadState == DownloadState.ERROR -> ReaderSheetStatusIconButton(
            imageVector = Icons.Default.Refresh,
            enabled = enabled,
            contentDescription = stringResource(R.string.a11y_retry_chapter, item.title),
            onClick = onDownloadClick,
        )

        item.downloadState == DownloadState.NONE -> ReaderSheetStatusIconButton(
            imageVector = Icons.Outlined.DownloadForOffline,
            enabled = enabled,
            contentDescription = stringResource(R.string.download_chapter, item.title),
            onClick = onDownloadClick,
        )
    }
}

/**
 * 可点击的状态图标：与 [ReaderSheetStatusIcon] 占同一槽位（32dp 宽 × 16dp 高），
 * 不再用 32dp 见方的按钮，避免下载/重试态把整行撑高、让上下留白看起来比别的大。
 */
@Composable
private fun ReaderSheetStatusIconButton(
    imageVector: ImageVector,
    enabled: Boolean,
    contentDescription: String,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(width = 32.dp, height = 16.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        AppIcon(
            imageVector = imageVector,
            contentDescription = contentDescription,
            tint = LegadoTheme.colorScheme.onSurfaceVariant
                .copy(alpha = if (enabled) 1f else 0.38f),
            modifier = Modifier.size(16.dp),
        )
    }
}

@Composable
private fun ReaderSheetStatusIcon(
    imageVector: ImageVector,
) {
    AppIcon(
        imageVector = imageVector,
        contentDescription = null,
        tint = LegadoTheme.colorScheme.secondary,
        modifier = Modifier
            .padding(horizontal = 8.dp)
            .size(16.dp),
    )
}

/** 目录页顶栏菜单的稳定 ID：声明与分派共用，避免字面量漂移。 */
private enum class ReaderBookTocMenuAction(val id: String, @StringRes val labelRes: Int) {
    DownloadAll("download_all", R.string.download_all),
    ExpandAllVolumes("expand_all_volumes", R.string.expand_volume),
    CollapseAllVolumes("collapse_all_volumes", R.string.coll_volume),
    UpdateToc("update_toc", R.string.update_toc),
    TxtTocRule("txt_toc_rule", R.string.txt_toc_rule),
    ToggleSplitLongChapter("toggle_split_long_chapter", R.string.split_long_chapters),
}

@Composable
private fun readerBookTocMenuGroups(state: TocUiState): ImmutableList<AppActionGroup> {
    val book = state.book
    val hasVolume = state.action.items.any { it.isVolume }
    val actions = ReaderBookTocMenuAction.entries.mapNotNull { action ->
        when (action) {
            ReaderBookTocMenuAction.ExpandAllVolumes,
            ReaderBookTocMenuAction.CollapseAllVolumes,
            -> if (!hasVolume) return@mapNotNull null
            ReaderBookTocMenuAction.TxtTocRule ->
                if (book?.isLocal != true || !book.isLocalTxt) return@mapNotNull null
            ReaderBookTocMenuAction.ToggleSplitLongChapter ->
                if (book?.isLocal != true) return@mapNotNull null
            else -> Unit
        }
        AppAction(
            id = action.id,
            label = stringResource(action.labelRes),
            // 独立开关，不是互斥模式：用 checked 而不是 selected。
            checked = if (action == ReaderBookTocMenuAction.ToggleSplitLongChapter) {
                state.isSplitLongChapter
            } else {
                null
            },
        )
    }
    return persistentListOf(
        AppActionGroup(id = "reader_book_toc", actions = actions.toImmutableList()),
    )
}

private fun readerBookTocActionFor(
    id: String,
    state: TocUiState,
    onIntent: (TocIntent) -> Unit,
    onEditLocalTocRule: (String?) -> Unit,
) {
    when (id) {
        ReaderBookTocMenuAction.DownloadAll.id -> onIntent(TocIntent.DownloadAll)
        ReaderBookTocMenuAction.ExpandAllVolumes.id -> onIntent(TocIntent.ExpandAllVolumes)
        ReaderBookTocMenuAction.CollapseAllVolumes.id -> onIntent(TocIntent.CollapseAllVolumes)
        ReaderBookTocMenuAction.UpdateToc.id -> onIntent(TocIntent.UpdateToc)
        ReaderBookTocMenuAction.TxtTocRule.id -> onEditLocalTocRule(state.book?.tocUrl)
        ReaderBookTocMenuAction.ToggleSplitLongChapter.id ->
            onIntent(TocIntent.ToggleSplitLongChapter)
    }
}

/** 书签页顶栏菜单的稳定 ID：声明与分派共用，避免字面量漂移。 */
private enum class ReaderBookBookmarkMenuAction(val id: String, @StringRes val labelRes: Int) {
    ExportJson("export_bookmarks_json", R.string.export_bookmarks_json),
    ExportMarkdown("export_bookmarks_markdown", R.string.export_bookmarks_markdown),
}

@Composable
private fun readerBookBookmarkMenuGroups(): ImmutableList<AppActionGroup> {
    val actions = ReaderBookBookmarkMenuAction.entries.map { action ->
        AppAction(id = action.id, label = stringResource(action.labelRes))
    }
    return persistentListOf(
        AppActionGroup(id = "reader_book_bookmarks", actions = actions.toImmutableList()),
    )
}

private fun readerBookBookmarkActionFor(
    id: String,
    fileNameBase: String,
    onExportBookmarks: (Boolean, String) -> Unit,
) {
    val markdown = when (id) {
        ReaderBookBookmarkMenuAction.ExportJson.id -> false
        ReaderBookBookmarkMenuAction.ExportMarkdown.id -> true
        else -> return
    }
    onExportBookmarks(markdown, "$fileNameBase.${if (markdown) "md" else "json"}")
}

@Composable
private fun ReaderBookBookmarksPage(
    state: TocUiState,
    onIntent: (TocIntent) -> Unit,
    onBookmarkNavigate: (Bookmark) -> Unit,
    onEditBookmark: (Bookmark) -> Unit,
    onExportBookmarks: (Boolean, String) -> Unit,
) {
    var menuExpanded by rememberSaveable { mutableStateOf(false) }
    val date = remember { SimpleDateFormat("yyyyMMdd_HHmm", Locale.getDefault()).format(Date()) }
    val fileNameBase = "${state.book?.name ?: "bookmark"}_$date"
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CompactSearchField(
                query = state.action.searchKey,
                onQueryChange = { onIntent(TocIntent.SetSearchQuery(it)) },
                placeholder = stringResource(R.string.search),
                modifier = Modifier.weight(1f),
            )
            Box {
                CompactToolIconBox(
                    selected = menuExpanded,
                    icon = Icons.Default.MoreVert,
                    contentDescription = stringResource(R.string.more_menu),
                    onClick = { menuExpanded = !menuExpanded },
                )
                // 展开态还要给工具按钮做高亮，开合留给页面；入口只渲染弹层。
                AppActionMenu(
                    groups = readerBookBookmarkMenuGroups(),
                    onAction = { id ->
                        readerBookBookmarkActionFor(id, fileNameBase, onExportBookmarks)
                    },
                    modifier = Modifier.matchParentSize(),
                    embeddedExpanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                    trigger = {},
                )
            }
        }
        ReaderSheetBookmarkList(
            bookmarks = state.bookmarks,
            currentChapterIndex = state.book?.durChapterIndex,
            onBookmarkNavigate = onBookmarkNavigate,
            onEditBookmark = onEditBookmark,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ReaderSheetBookmarkList(
    bookmarks: List<TocBookmarkItemUi>,
    currentChapterIndex: Int?,
    onBookmarkNavigate: (Bookmark) -> Unit,
    onEditBookmark: (Bookmark) -> Unit,
) {
    val listState = rememberLazyListState()

    LaunchedEffect(bookmarks, currentChapterIndex) {
        if (bookmarks.isNotEmpty() && currentChapterIndex != null) {
            val currentPosition = bookmarks
                .indexOfLast { it.chapterIndex <= currentChapterIndex }
                .coerceAtLeast(0)
            listState.scrollToItem(currentPosition)
        }
    }

    if (bookmarks.isEmpty()) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            EmptyMessage(message = stringResource(R.string.no_bookmark))
        }
        return
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        items(
            items = bookmarks,
            key = { it.id },
            contentType = { "bookmark" },
        ) { bookmark ->
            ReaderSheetBookmarkItem(
                item = bookmark,
                onClick = { onEditBookmark(bookmark.raw) },
                onLongClick = {
                    onBookmarkNavigate(bookmark.raw)
                },
                modifier = Modifier.animateItem(),
            )
        }
    }
}

@Composable
private fun ReaderSheetBookmarkItem(
    item: TocBookmarkItemUi,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val containerColor = if (item.isDur) {
        LegadoTheme.colorScheme.secondaryContainer
    } else {
        LegadoTheme.colorScheme.surfaceContainerLow
    }
    val contentColor = if (item.isDur) {
        LegadoTheme.colorScheme.onSecondaryContainer
    } else {
        LegadoTheme.colorScheme.onSurface
    }

    NormalCard(
        onClick = onClick,
        onLongClick = onLongClick,
        cornerRadius = 12.dp,
        containerColor = containerColor,
        contentColor = contentColor,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AppText(
                    text = item.chapterName,
                    style = LegadoTheme.typography.labelMediumEmphasized,
                    color = contentColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (item.isDur) {
                    AppIcon(
                        imageVector = Icons.Default.LocationOn,
                        contentDescription = null,
                        tint = contentColor,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
            if (item.raw.bookText.isNotBlank()) {
                AppText(
                    text = item.raw.bookText,
                    style = LegadoTheme.typography.bodyMedium,
                    color = contentColor.copy(alpha = 0.78f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (item.content.isNotBlank()) {
                AppText(
                    text = item.content,
                    style = LegadoTheme.typography.labelMedium,
                    color = LegadoTheme.colorScheme.primary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * 划线/高亮笔记页：与书签一致，点按进入编辑（MarkingSheet），长按跳转到标记位置。
 */
@Composable
private fun ReaderBookMarkingsPage(
    markings: List<TocMarkingItemUi>,
    currentChapterIndex: Int?,
    currentBookUrl: String?,
    onMarkingNavigate: (TocMarkingItemUi) -> Unit,
    onMarkingEdit: (String) -> Unit,
) {
    if (markings.isEmpty()) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            EmptyMessage(message = stringResource(R.string.marks_empty))
        }
        return
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        items(
            items = markings,
            key = { it.id },
            contentType = { "marking" },
        ) { marking ->
            ReaderSheetMarkingItem(
                item = marking,
                isOtherSource = currentBookUrl != null &&
                        marking.bookUrl.isNotBlank() &&
                        marking.bookUrl != currentBookUrl,
                onClick = { onMarkingEdit(marking.id) },
                onLongClick = { onMarkingNavigate(marking) },
                modifier = Modifier.animateItem(),
            )
        }
    }
}

@Composable
private fun ReaderSheetMarkingItem(
    item: TocMarkingItemUi,
    isOtherSource: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val containerColor = if (item.isDur) {
        LegadoTheme.colorScheme.secondaryContainer
    } else {
        LegadoTheme.colorScheme.surfaceContainerLow
    }
    val contentColor = if (item.isDur) {
        LegadoTheme.colorScheme.onSecondaryContainer
    } else {
        LegadoTheme.colorScheme.onSurface
    }
    val createdTime = remember(item.raw.createdAt) {
        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
            .format(Date(item.raw.createdAt))
    }

    NormalCard(
        onClick = onClick,
        onLongClick = onLongClick,
        cornerRadius = 12.dp,
        containerColor = containerColor,
        contentColor = contentColor,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AppText(
                    text = createdTime,
                    style = LegadoTheme.typography.labelSmallEmphasized,
                    color = contentColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                AppText(
                    text = item.chapterName.ifBlank {
                        stringResource(R.string.chapter_index_format, item.chapterIndex + 1)
                    },
                    style = LegadoTheme.typography.labelSmallEmphasized,
                    color = LegadoTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(end = 4.dp),
                )
                if (isOtherSource) {
                    AppText(
                        text = stringResource(R.string.marks_other_source),
                        style = LegadoTheme.typography.labelSmall,
                        color = LegadoTheme.colorScheme.error,
                        modifier = Modifier.padding(end = 4.dp),
                    )
                }
                if (item.isDur) {
                    AppIcon(
                        imageVector = Icons.Default.LocationOn,
                        contentDescription = null,
                        tint = contentColor,
                        modifier = Modifier.size(12.dp),
                    )
                }
            }
            if (item.text.isNotBlank()) {
                AppText(
                    text = item.text,
                    style = LegadoTheme.typography.bodyMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (item.note.isNotBlank()) {
                AppText(
                    text = item.note,
                    style = LegadoTheme.typography.labelMedium,
                    color = LegadoTheme.colorScheme.primary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
