package io.legado.app.ui.book.info

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Message
import android.view.MotionEvent
import android.view.View
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.Crossfade
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.outlined.FormatListBulleted
import androidx.compose.material.icons.filled.Book
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.Timeline
import androidx.compose.material.icons.outlined.Book
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.MediumFlexibleTopAppBar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.size.Size
import io.legado.app.R
import io.legado.app.constant.BookType
import io.legado.app.data.entities.BaseSource
import io.legado.app.data.entities.BookGroup
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.SearchBook
import io.legado.app.help.WebCacheManager
import io.legado.app.help.coil.CoverExtras
import io.legado.app.help.http.handleRenderProcessGone
import io.legado.app.help.webView.WebJsExtensions
import io.legado.app.ui.association.OnLineImportActivity
import io.legado.app.ui.main.homepage.modules.BannerModule
import io.legado.app.ui.theme.ComposeEngine
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.theme.LocalAppUiConfiguration
import io.legado.app.ui.theme.LocalHazeState
import io.legado.app.ui.theme.LocalLegadoThemeColors
import io.legado.app.ui.theme.ProvideColorSchemeOverride
import io.legado.app.ui.theme.ThemeOverrideState
import io.legado.app.ui.theme.animateColorSchemeAsState
import io.legado.app.ui.theme.fadingEdge
import io.legado.app.ui.theme.rememberImageSeedColor
import io.legado.app.ui.theme.rememberThemeOverride
import io.legado.app.ui.theme.responsiveHazeEffectFixedStyle
import io.legado.app.ui.theme.MiuixBlurredTopBar
import io.legado.app.ui.widget.components.AppPullToRefresh
import io.legado.app.ui.widget.components.AppScaffold
import io.legado.app.ui.widget.components.AppTextField
import io.legado.app.ui.widget.components.WebViewContainerCompose
import io.legado.app.ui.widget.components.alert.AppAlertDialog
import io.legado.app.ui.widget.components.button.series.SmallTonalButton
import io.legado.app.ui.widget.components.card.GlassCard
import io.legado.app.ui.widget.components.card.HighlightTagRow
import io.legado.app.ui.widget.components.card.TextCard
import io.legado.app.ui.widget.components.changeSource.ChangeSourceSheet
import io.legado.app.ui.widget.components.conflict.BookshelfConflictSheet
import io.legado.app.ui.widget.components.icon.AppIcon
import io.legado.app.ui.widget.components.icon.AppIcons
import io.legado.app.ui.widget.components.image.cover.BookCoverImage
import io.legado.app.ui.widget.components.image.cover.CoilBookCover
import io.legado.app.ui.widget.components.image.cover.buildCoverImageRequest
import io.legado.app.ui.widget.components.image.cover.cachedCoverAspectRatio
import io.legado.app.ui.widget.components.image.cover.usesDefaultBookCover
import io.legado.app.ui.widget.components.log.AppLogSheet
import io.legado.app.ui.widget.components.privacy.PrivateLockedCover
import io.legado.app.ui.widget.components.privacy.PrivateLockedHint
import io.legado.app.ui.widget.components.privacy.PrivateMaskLine
import io.legado.app.ui.widget.components.progressIndicator.AppCircularProgressIndicator
import io.legado.app.ui.widget.components.text.AnimatedTextLine
import io.legado.app.ui.widget.components.text.AppText
import io.legado.app.ui.widget.components.text.HtmlContent
import io.legado.app.ui.widget.components.text.MarkdownBlock
import io.legado.app.ui.widget.components.topbar.GlassTopAppBarDefaults
import io.legado.app.ui.widget.components.topbar.GlassTopAppBarScrollBehavior
import io.legado.app.ui.widget.components.topbar.M3GlassScrollBehavior
import io.legado.app.ui.widget.components.topbar.MiuixGlassScrollBehavior
import io.legado.app.ui.widget.components.topbar.MiuixNativeTopBar
import io.legado.app.ui.widget.components.topbar.TopBarActionButton
import io.legado.app.ui.widget.components.topbar.TopBarActionsRow
import io.legado.app.ui.widget.components.mochi.ProvideMochiScrollBlurProgress
import io.legado.app.ui.widget.components.topbar.TopBarNavigationButton
import ui.feice.mochi.basic.MochiButtonDefaults
import io.legado.app.ui.widget.components.variable.VariableEditorSheet
import io.legado.app.utils.ColorUtils
import io.legado.app.utils.HtmlFormatter
import io.legado.app.utils.openUrl
import kotlinx.collections.immutable.ImmutableList
import io.legado.app.ui.widget.components.menu.AppAction
import io.legado.app.ui.widget.components.menu.AppActionGroup
import io.legado.app.ui.widget.components.menu.AppActionMenu
import io.legado.app.ui.widget.components.topbar.TopBarActionMenu
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import io.legado.app.model.BookCover as BookCoverModel
import top.yukonga.miuix.kmp.basic.TopAppBar as MiuixTopAppBar

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BookInfoScreen(
    state: BookInfoUiState,
    groups: ImmutableList<BookGroup>,
    onIntent: (BookInfoIntent) -> Unit,
    onBack: () -> Unit,
    onOpenExplore: (title: String, url: String) -> Unit = { _, _ -> },
    sharedTransitionScope: SharedTransitionScope? = null,
    animatedVisibilityScope: AnimatedVisibilityScope? = null,
    sharedCoverKey: String? = null,
) {
    val waitForSharedTransition = sharedCoverKey != null && animatedVisibilityScope != null
    val transition = animatedVisibilityScope?.transition
    val transitionSettled = transition?.let {
        it.currentState == EnterExitState.Visible &&
                it.targetState == EnterExitState.Visible &&
                !it.isRunning
    } == true
    val sharedTransitionFinished = !waitForSharedTransition || transitionSettled
    var canApplyCoverTheme by remember(
        sharedCoverKey,
        state.book?.bookUrl,
        waitForSharedTransition,
    ) {
        mutableStateOf(!waitForSharedTransition)
    }
    LaunchedEffect(sharedTransitionFinished) {
        if (sharedTransitionFinished) {
            canApplyCoverTheme = true
        }
    }
    val initiallyUsesDefaultCover = state.book?.let { usesDefaultBookCover(it.coverPath) } ?: true
    var usesDefaultCover by remember(
        state.book?.bookUrl,
        state.book?.coverPath,
        initiallyUsesDefaultCover,
    ) {
        mutableStateOf(initiallyUsesDefaultCover)
    }
    val backdropStyle = state.book?.let {
        resolveBookInfoBackdropStyle(
            book = it,
            usesDefaultCover = usesDefaultCover,
            defaultCoverBackground = state.bookInfoDefaultCoverBackground,
            networkCoverBackground = state.bookInfoNetworkCoverBackground,
        )
    }
    val bookColorTheme = rememberBookInfoColorTheme(
        book = state.book,
        enabled = backdropStyle?.showCover == true,
        usesDefaultCover = usesDefaultCover,
        followCoverColor = state.bookInfoFollowCoverColor,
        defaultCover = state.defaultCover,
        defaultCoverDark = state.defaultCoverDark,
        loadCoverOnlyOnWifi = state.loadCoverOnlyOnWifi,
    )

    BookInfoColorTheme(theme = bookColorTheme.takeIf {
        canApplyCoverTheme && backdropStyle?.showCover == true
    }) {
        BookInfoScreenContent(
            state = state,
            groups = groups,
            onIntent = onIntent,
            onBack = onBack,
            sharedTransitionScope = sharedTransitionScope,
            animatedVisibilityScope = animatedVisibilityScope,
            sharedCoverKey = sharedCoverKey,
            backdropStyle = backdropStyle,
            usesDefaultCover = usesDefaultCover,
            onOpenExplore = onOpenExplore,
            onNetworkCoverLoadError = { failedCoverPath ->
                if (failedCoverPath == state.book?.coverPath) {
                    usesDefaultCover = true
                }
            },
        )
    }

    if (state.showPrivatePasswordDialog) {
        var password by remember { mutableStateOf("") }
        AppAlertDialog(
            show = true,
            onDismissRequest = { onIntent(BookInfoIntent.DismissPrivatePassword) },
            title = stringResource(R.string.private_unlock_password_title),
            content = {
                AppTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = stringResource(R.string.private_unlock_password_title),
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmText = stringResource(R.string.ok),
            onConfirm = { onIntent(BookInfoIntent.SubmitPrivatePassword(password)) },
            dismissText = stringResource(R.string.cancel),
            onDismiss = { onIntent(BookInfoIntent.DismissPrivatePassword) },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalSharedTransitionApi::class,
    ExperimentalMaterial3ExpressiveApi::class
)
@Composable
private fun BookInfoScreenContent(
    state: BookInfoUiState,
    groups: ImmutableList<BookGroup>,
    onIntent: (BookInfoIntent) -> Unit,
    onBack: () -> Unit,
    sharedTransitionScope: SharedTransitionScope?,
    animatedVisibilityScope: AnimatedVisibilityScope?,
    sharedCoverKey: String?,
    backdropStyle: BookInfoBackdropStyle?,
    usesDefaultCover: Boolean,
    onNetworkCoverLoadError: (String?) -> Unit,
    onOpenExplore: (title: String, url: String) -> Unit,
) {
    val isMiuix = LegadoTheme.composeEngine == ComposeEngine.Miuix
    val intro = state.book?.intro
    val hasWebIntro = remember(intro) { parseBookInfoIntro(intro) is BookInfoIntroContent.Web }
    val scrollBehavior = if (isMiuix) {
        MiuixGlassScrollBehavior(MiuixScrollBehavior())
    } else {
        M3GlassScrollBehavior(TopAppBarDefaults.exitUntilCollapsedScrollBehavior())
    }
    val listState = rememberLazyListState()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    // 资源串在 composable 作用域内解析：LocalContext.current.getString 不感知配置变化，
    // 语言/字体缩放切换后可能拿到过期值（LocalContextGetResourceValueCall）。
    val jumpToAnotherAppMessage = stringResource(R.string.jump_to_another_app)
    val confirmLabel = stringResource(R.string.confirm)
    val readingLabel = stringResource(R.string.reading)
    val jumpToAnotherApp: (Uri) -> Unit = { uri ->
        scope.launch {
            val result = snackbarHostState.showSnackbar(
                message = jumpToAnotherAppMessage,
                actionLabel = confirmLabel,
            )
            if (result == SnackbarResult.ActionPerformed) {
                context.openUrl(uri)
            }
        }
    }

    AppScaffold(
        modifier = Modifier
            .fillMaxSize()
            .nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            BookInfoTransparentTopAppBar(
                state = state,
                onMenuAction = { onIntent(BookInfoIntent.MenuAction(it)) },
                onBackPressed = onBack,
                scrollBehavior = scrollBehavior,
            )
        },
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        floatingActionButton = {
            // 未验证时不提供"直接开始阅读"的入口，避免绕过验证
            if (!state.privateLocked) {
                ExtendedFloatingActionButton(
                    onClick = { onIntent(BookInfoIntent.ReadClick) },
                    modifier = Modifier.semantics {
                        contentDescription = readingLabel
                    },
                    containerColor = LegadoTheme.colorScheme.primaryContainer,
                    contentColor = LegadoTheme.colorScheme.onPrimaryContainer,
                    icon = { AppIcon(Icons.Default.Book, null) },
                    text = {
                        val book = state.book
                        // 与进度行同一口径：章首 + 位置 0 视为未读
                        val isUnread = book == null ||
                            (book.durChapterIndex == 0 && book.durChapterPos == 0)
                        Column {
                            AppText(
                                text = when {
                                    isUnread -> stringResource(R.string.start_read)
                                    book.totalChapterNum > 0 -> stringResource(
                                        R.string.book_info_read_cta_progress,
                                        book.durChapterIndex + 1,
                                        book.totalChapterNum,
                                    )

                                    else -> stringResource(R.string.continue_read)
                                },
                            )
                            if (book != null && !isUnread) {
                                val lastRead = remember(book.durChapterTime) {
                                    SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
                                        .format(Date(book.durChapterTime))
                                }
                                AppText(
                                    text = stringResource(R.string.book_info_last_read, lastRead),
                                    style = LegadoTheme.typography.labelSmall,
                                )
                            }
                        }
                    },
                )
            }
        },
        alwaysDrawBehindBars = true,
        // 避免把 WebView 简介录入模糊或玻璃的正文采样图层（#2610）。
        disableContentSampling = hasWebIntro,
    ) { paddingValues ->
        val book = state.book
        if (book == null) {
            Box(modifier = Modifier.fillMaxSize())
        } else {
            // 脱敏 ⇄ 解锁用交叉淡化过渡。
            // 刻意不在整页上加模糊：那会把脱敏封面的圆角与阴影一起糊掉，
            // 而且整页级别的大区域模糊在低端机上开销明显。
            Crossfade(
                targetState = state.privateLocked,
                modifier = Modifier.fillMaxSize(),
                animationSpec = tween(320),
            ) { locked ->
                // 过渡期间新旧两份内容会同时组合：共享元素 key 只交给与目标一致的那一份，
                // 否则同一个 sharedBounds key 会短暂出现两个持有者
                if (locked) {
                    BookInfoLockedContent(
                        book = book,
                        hasLocalPassword = state.privateAccess.hasPassword,
                        paddingValues = paddingValues,
                        usesDefaultCover = usesDefaultCover,
                        applySeedOverlay = backdropStyle?.applySeedOverlay == true,
                        sharedTransitionScope = sharedTransitionScope,
                        animatedVisibilityScope = animatedVisibilityScope,
                        sharedCoverKey = sharedCoverKey.takeIf { state.privateLocked },
                        onVerify = { onIntent(BookInfoIntent.RequestPrivateUnlock) },
                    )
                } else {
                    val resolvedBackdropStyle = requireNotNull(backdropStyle)
                    Box(modifier = Modifier.fillMaxSize()) {
                        BookInfoBackdrop(
                            book = book,
                            style = resolvedBackdropStyle,
                            usesDefaultCover = usesDefaultCover,
                            onNetworkCoverLoadError = onNetworkCoverLoadError,
                        )
                        AppPullToRefresh(
                            modifier = Modifier.fillMaxSize(),
                            isRefreshing = state.isTocLoading,
                            onRefresh = { onIntent(BookInfoIntent.MenuAction(BookInfoMenuAction.Refresh)) },
                            topPadding = paddingValues.calculateTopPadding(),
                            scrollBehavior = scrollBehavior
                        ) {
                            LazyColumn(
                                state = listState,
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(
                                    top = paddingValues.calculateTopPadding() + 8.dp,
                                    bottom = paddingValues.calculateBottomPadding() + 88.dp,
                                ),
                            ) {
                                item {
                                    BookInfoHeader(
                                        book = book,
                                        highlightedTags = state.highlightedTags,
                                        kindLabels = state.kindLabels,
                                        groupNames = state.groupNames,
                                        onKindClick = onOpenExplore,
                                        onCoverClick = { onIntent(BookInfoIntent.CoverClick) },
                                        onCoverLongClick = { onIntent(BookInfoIntent.CoverLongClick) },
                                        onAuthorClick = { longClick, author -> onIntent(BookInfoIntent.AuthorClick(longClick, author)) },
                                        onBookNameClick = { onIntent(BookInfoIntent.BookNameClick(it)) },
                                        onOriginClick = { onIntent(BookInfoIntent.OriginClick) },
                                        onNetworkCoverLoadError = {
                                            onNetworkCoverLoadError(book.coverPath)
                                        },
                                        usesDefaultCover = usesDefaultCover,
                                        applySeedOverlay = resolvedBackdropStyle.applySeedOverlay,
                                        sharedTransitionScope = sharedTransitionScope,
                                        animatedVisibilityScope = animatedVisibilityScope,
                                        sharedCoverKey = sharedCoverKey.takeIf { !state.privateLocked },
                                    )
                                }
                                item {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .background(
                                                color = LegadoTheme.colorScheme.surface
                                            )
                                            .padding(bottom = 24.dp)
                                    ) {
                                        BookInfoActions(
                                            inBookshelf = state.inBookshelf,
                                            hasShelfDuplicates = state.shelfDuplicates.isNotEmpty(),
                                            onShelfClick = { onIntent(BookInfoIntent.ShelfClick) },
                                            onTocClick = { onIntent(BookInfoIntent.TocClick) },
                                            onGroupClick = { onIntent(BookInfoIntent.GroupClick) },
                                            onSourceClick = { onIntent(BookInfoIntent.ChangeSourceClick) },
                                            onReadRecordClick = { onIntent(BookInfoIntent.ReadRecordClick) },
                                        )
                                        if (
                                            state.characters.isNotEmpty() ||
                                            state.knowledgeEntries.isNotEmpty() ||
                                            state.recentEvents.isNotEmpty()
                                        ) {
                                            BookInfoCharacters(
                                                characters = state.characters,
                                                onCharacterClick = {
                                                    onIntent(BookInfoIntent.CharacterClick(it))
                                                },
                                                onNetworkClick = {
                                                    onIntent(BookInfoIntent.CharacterNetworkClick)
                                                },
                                                onViewAllClick = {
                                                    onIntent(BookInfoIntent.CharacterListClick)
                                                },
                                                onKnowledgeClick = {
                                                    onIntent(BookInfoIntent.KnowledgeListClick)
                                                },
                                                onEventsClick = {
                                                    onIntent(BookInfoIntent.EventListClick)
                                                },
                                            )
                                        }
                                        BookInfoSummary(
                                            book = book,
                                            tocLoadFailed = state.tocLoadFailed,
                                            onRemarkClick = { onIntent(BookInfoIntent.RemarkClick) },
                                            bookSource = state.bookSource,
                                            onJumpToAnotherApp = jumpToAnotherApp,
                                            onIntroButtonClick = { name, click ->
                                                onIntent(
                                                    BookInfoIntent.IntroButtonClick(
                                                        name,
                                                        click
                                                    )
                                                )
                                            },
                                            onIntroImageClick = { click ->
                                                onIntent(BookInfoIntent.IntroImageClick(click))
                                            },
                                            onIntroImageLongClick = { source ->
                                                onIntent(BookInfoIntent.IntroImageLongClick(source))
                                            },
                                        )
                                        state.relatedBooks.forEach { module ->
                                            RelatedBooksBanner(
                                                title = module.title,
                                                books = module.books,
                                                showMore = module.resolvedUrl.isNotBlank(),
                                                onBookClick = { book, _ ->
                                                    onIntent(BookInfoIntent.RelatedBookClick(book))
                                                },
                                                onMoreClick = {
                                                    onIntent(
                                                        BookInfoIntent.RelatedBooksMore(
                                                            module.title,
                                                            module.resolvedUrl
                                                        )
                                                    )
                                                },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    val currentSheet = state.sheet
    var renderedSheet by remember { mutableStateOf<BookInfoSheet>(BookInfoSheet.None) }

    LaunchedEffect(currentSheet) {
        if (currentSheet == BookInfoSheet.None) {
            delay(300)
            renderedSheet = BookInfoSheet.None
        } else {
            renderedSheet = currentSheet
        }
    }

    when (val sheet = renderedSheet) {
        BookInfoSheet.None -> Unit
        BookInfoSheet.CoverPicker -> ChangeCoverSheet(
            show = currentSheet == BookInfoSheet.CoverPicker,
            name = state.book?.name.orEmpty(),
            author = state.book?.author.orEmpty(),
            onDismissRequest = { onIntent(BookInfoIntent.DismissSheet) },
            onSelect = { onIntent(BookInfoIntent.SelectCover(it)) },
        )
        BookInfoSheet.GroupPicker -> {
            GroupSelectSheet(
                show = currentSheet == BookInfoSheet.GroupPicker,
                groups = groups,
                currentGroupId = state.book?.group ?: 0L,
                onDismissRequest = { onIntent(BookInfoIntent.DismissSheet) },
                onConfirm = { onIntent(BookInfoIntent.SelectGroup(it)) },
            )
        }
        BookInfoSheet.ShelfDelete -> ShelfDeleteSheet(
            show = currentSheet == BookInfoSheet.ShelfDelete,
            book = state.book?.toConflictSummary(),
            copies = state.shelfDuplicates,
            isLocal = state.book?.isLocal == true,
            initialDeleteOriginal = state.deleteOriginal,
            onOpenCopy = { onIntent(BookInfoIntent.OpenShelfDuplicate(it)) },
            onDelete = { onIntent(BookInfoIntent.ShelfDeleteConfirm(it)) },
            onDismissRequest = { onIntent(BookInfoIntent.DismissSheet) },
        )
        is BookInfoSheet.SourcePicker -> {
            ChangeSourceSheet(
                show = currentSheet is BookInfoSheet.SourcePicker,
                oldBook = sheet.oldBook,
                onDismissRequest = { onIntent(BookInfoIntent.DismissSheet) },
                onReplace = { source, newBook, toc, options ->
                    onIntent(BookInfoIntent.ReplaceWithSource(source, newBook, toc, options))
                },
                onAddAsNew = { newBook, toc ->
                    onIntent(BookInfoIntent.AddSourceAsNewBook(newBook, toc))
                },
                onReplaceConflict = { oldBook, source, newBook, toc, options ->
                    onIntent(
                        BookInfoIntent.ReplaceConflictingBook(
                            oldBook = oldBook,
                            source = source,
                            book = newBook,
                            toc = toc,
                            options = options,
                        )
                    )
                },
            )
        }
        BookInfoSheet.ReadRecord -> BookReadRecordSheet(
            show = currentSheet == BookInfoSheet.ReadRecord,
            totalReadTime = state.readRecordTotalTime,
            timelineDays = state.readRecordTimelineDays,
            onDismissRequest = { onIntent(BookInfoIntent.DismissSheet) },
        )
        is BookInfoSheet.WebFiles -> WebFileSheet(
            show = currentSheet is BookInfoSheet.WebFiles,
            files = state.webFiles,
            title = stringResource(R.string.download_and_import_file),
            onDismissRequest = { onIntent(BookInfoIntent.DismissSheet) },
            onSelect = { onIntent(BookInfoIntent.SelectWebFile(it, sheet.openAfterImport)) },
        )
        is BookInfoSheet.ArchiveEntries -> WebFileSheet(
            show = currentSheet is BookInfoSheet.ArchiveEntries,
            files = sheet.entries.map { BookInfoWebFile(it, it) },
            title = stringResource(R.string.import_select_book),
            onDismissRequest = { onIntent(BookInfoIntent.DismissSheet) },
            onSelect = {
                onIntent(
                    BookInfoIntent.SelectArchiveEntry(
                        archiveUri = sheet.archiveUri,
                        entryName = it.name,
                        openAfterImport = sheet.openAfterImport,
                    )
                )
            },
        )
        is BookInfoSheet.Variable -> VariableEditorSheet(
            state = sheet.editor.takeIf { currentSheet is BookInfoSheet.Variable },
            onValueChange = { onIntent(BookInfoIntent.UpdateVariable(it)) },
            onSave = { onIntent(BookInfoIntent.SaveVariable) },
            onDismissRequest = { onIntent(BookInfoIntent.DismissSheet) },
        )
    }

    BookshelfConflictSheet(
        conflict = state.shelfConflict,
        isResolving = state.isResolvingShelfConflict,
        onDismissRequest = { onIntent(BookInfoIntent.DismissShelfConflict) },
        onOpenExistingBook = { onIntent(BookInfoIntent.OpenShelfConflictBook(it)) },
        onCoexist = { existingBookUrl, options ->
            onIntent(BookInfoIntent.CoexistWithShelfConflict(existingBookUrl, options))
        },
        onMigrate = { existingBookUrl, options ->
            onIntent(BookInfoIntent.MigrateShelfConflict(existingBookUrl, options))
        },
    )

    BookInfoDialogs(state = state, onIntent = onIntent)
}

@Composable
private fun BookInfoColorTheme(
    theme: ThemeOverrideState?,
    content: @Composable () -> Unit,
) {
    val baseTheme = LocalLegadoThemeColors.current
    val animationSpec = tween<Color>(
        durationMillis = 400,
        easing = FastOutSlowInEasing,
    )
    val targetColorScheme = theme?.colorScheme ?: baseTheme.colorScheme
    val targetSeedColor = theme?.seedColor ?: baseTheme.seedColor
    // 「设备默认取色 → 封面取色」的渐变：整色板 400ms 插值。
    //
    // 代价是明确的：插值期间每帧都会产出新的 ColorScheme/LegadoColorScheme/LocalLegadoThemeColors
    // 并重建 Miuix ThemeController，详情页会在转场期间反复重组 + 强制布局。这里仍然选它，
    // 因为一次性切换会在过渡里闪出一帧平台底色（surface），观感上更差。
    val animatedColorScheme = targetColorScheme.animateColorSchemeAsState(animationSpec)
    val animatedSeedColor by animateColorAsState(
        targetValue = targetSeedColor,
        animationSpec = animationSpec,
        label = "book_info_theme_seed",
    )
    ProvideColorSchemeOverride(
        colorScheme = animatedColorScheme,
        seedColor = animatedSeedColor,
        overrideIsDark = theme?.isDark ?: baseTheme.isDark,
        content = content,
    )
}

/**
 * 未验证时的详情页：**沿用正常详情页的同一套布局**，只是封面模糊、文字全部换成占位条。
 *
 * 复用 `BookInfoHeader`（而不是另写一份骨架）有两个直接好处：
 * 1. 共享元素动画能接上——封面用的还是同一个 sharedCoverKey 与同一个 scope；
 * 2. 脱敏态就是最终形态，不存在"进去时先是一样、再变成另一样"的闪烁。
 */
@Composable
private fun BookInfoLockedContent(
    book: BookInfoBookUi,
    hasLocalPassword: Boolean,
    paddingValues: PaddingValues,
    usesDefaultCover: Boolean,
    applySeedOverlay: Boolean,
    sharedTransitionScope: SharedTransitionScope?,
    animatedVisibilityScope: AnimatedVisibilityScope?,
    sharedCoverKey: String?,
    onVerify: () -> Unit,
) {
    // 刻意不渲染 BookInfoBackdrop：脱敏态连背景大图都不出现
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            top = paddingValues.calculateTopPadding() + 8.dp,
            bottom = paddingValues.calculateBottomPadding() + 96.dp,
        ),
    ) {
        item {
            BookInfoHeader(
                book = book,
                highlightedTags = emptyList(),
                kindLabels = emptyList(),
                groupNames = null,
                onKindClick = { _, _ -> },
                onCoverClick = {},
                onCoverLongClick = {},
                onAuthorClick = { _, _ -> },
                onBookNameClick = {},
                onOriginClick = {},
                onNetworkCoverLoadError = {},
                usesDefaultCover = usesDefaultCover,
                applySeedOverlay = applySeedOverlay,
                sharedTransitionScope = sharedTransitionScope,
                animatedVisibilityScope = animatedVisibilityScope,
                sharedCoverKey = sharedCoverKey,
                locked = true,
            )
        }
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(24.dp),
            ) {
                // 只保留书名/作者/书源的占位（在 header 内），正文区直接给提示，不再铺占位条
                PrivateLockedHint(
                    title = stringResource(R.string.private_locked_book_title),
                    description = stringResource(
                        if (hasLocalPassword) {
                            R.string.private_locked_book_desc
                        } else {
                            R.string.private_content_no_password
                        }
                    ),
                    actionText = stringResource(
                        if (hasLocalPassword) {
                            R.string.private_verify_and_open
                        } else {
                            R.string.set_local_password
                        }
                    ),
                    onAction = onVerify,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun BookInfoTransparentTopAppBar(
    state: BookInfoUiState,
    onMenuAction: (BookInfoMenuAction) -> Unit,
    onBackPressed: () -> Unit,
    scrollBehavior: GlassTopAppBarScrollBehavior,
) {
    val hazeState = LocalHazeState.current
    val isMiuix = LegadoTheme.composeEngine == ComposeEngine.Miuix
    val isMochi = LegadoTheme.composeEngine == ComposeEngine.Mochi
    // The M3 host supplies 4dp inside each slot. Complete the engine's outer margin.
    val slotEdgePadding = if (isMochi) MochiButtonDefaults.BarHorizontalPadding - 4.dp else 12.dp
    val collapsedColor = if (isMiuix) {
        GlassTopAppBarDefaults.getMiuixAppBarColor()
    } else {
        GlassTopAppBarDefaults.scrolledContainerColor()
    }
    val isAtTop = scrollBehavior.collapsedFraction <= 0.001f
    val resolvedColor = if (isAtTop) Color.Transparent else collapsedColor
    val topBarColors = TopAppBarDefaults.topAppBarColors(
        containerColor = resolvedColor,
        scrolledContainerColor = resolvedColor,
    )

    if (isMiuix) {
        val miuixBehavior = (scrollBehavior as? MiuixGlassScrollBehavior)?.miuixBehavior
        val navigationIcon: @Composable () -> Unit = { TopBarNavigationButton(onClick = onBackPressed) }
        val actions: @Composable RowScope.() -> Unit = {
            BookInfoTopBarActions(state = state, onMenuAction = onMenuAction)
        }
        MiuixNativeTopBar(
            title = "",
            scrollBehavior = miuixBehavior,
            defaultWindowInsetsPadding = true,
            navigationIcon = navigationIcon,
            actions = actions,
        ) {
            MiuixBlurredTopBar(scrollBehavior = miuixBehavior, fixedStyle = true) {
                MiuixTopAppBar(
                    title = "",
                    navigationIcon = navigationIcon,
                    actions = actions,
                    color = resolvedColor,
                    scrollBehavior = miuixBehavior,
                )
            }
        }
    } else {
        if (isMochi) ProvideMochiScrollBlurProgress { scrollBehavior.collapsedFraction }
        MediumFlexibleTopAppBar(
            modifier = hazeState?.let { Modifier.responsiveHazeEffectFixedStyle(it) } ?: Modifier,
            title = { AppText(text = "", maxLines = 1) },
            navigationIcon = {
                // This M3 slot contributes 4dp itself. Complete Mochi's 16dp edge margin.
                TopBarNavigationButton(
                    onClick = onBackPressed,
                    modifier = if (isMochi) {
                        Modifier.padding(start = slotEdgePadding)
                    } else Modifier,
                )
            },
            actions = {
                Box(modifier = Modifier.padding(end = slotEdgePadding)) {
                    TopBarActionsRow {
                        BookInfoTopBarActions(
                            state = state,
                            onMenuAction = onMenuAction,
                        )
                    }
                }
            },
            scrollBehavior = (scrollBehavior as? M3GlassScrollBehavior)?.m3Behavior,
            colors = topBarColors,
        )
    }
}

@Composable
private fun rememberBookInfoColorTheme(
    book: BookInfoBookUi?,
    enabled: Boolean,
    usesDefaultCover: Boolean,
    followCoverColor: Boolean,
    defaultCover: String,
    defaultCoverDark: String,
    loadCoverOnlyOnWifi: Boolean,
): ThemeOverrideState? {
    if (
        book == null ||
        !enabled ||
        !followCoverColor
    ) {
        return null
    }

    val imageLoader = koinInject<ImageLoader>()
    val isNight = LegadoTheme.isDark
    val defaultCoverPaths =
        if (isNight) defaultCoverDark else defaultCover
    val coverPath = remember(
        book.name,
        book.author,
        book.coverPath,
        usesDefaultCover,
        isNight,
        defaultCoverPaths,
    ) {
        if (usesDefaultCover) {
            BookCoverModel.getRandomDefaultPath(
                seed = book.name,
                isNight = isNight,
            )
        } else {
            book.coverPath
        }
    } ?: return null
    val sourceOrigin = if (usesDefaultCover) null else book.origin
    val loadOnlyWifi = !usesDefaultCover && loadCoverOnlyOnWifi
    val requestKey = remember(coverPath, sourceOrigin, loadOnlyWifi) {
        listOf(coverPath, sourceOrigin, loadOnlyWifi)
    }

    val seedColor = rememberImageSeedColor(
        imageLoader = imageLoader,
        data = coverPath,
        requestKey = requestKey,
    ) {
        extras[CoverExtras.SourceOrigin] = sourceOrigin
        extras[CoverExtras.LoadOnlyWifi] = loadOnlyWifi
    }

    return rememberThemeOverride(seedColor)
}

private fun resolveBookInfoBackdropStyle(
    book: BookInfoBookUi,
    usesDefaultCover: Boolean,
    defaultCoverBackground: String,
    networkCoverBackground: String,
): BookInfoBackdropStyle {
    val backgroundMode = if (usesDefaultCover) {
        defaultCoverBackground
    } else {
        networkCoverBackground
    }
    return resolveBookInfoBackdropStyle(backgroundMode)
}

/** 详情页更多菜单的稳定 ID 前缀：`book_` + `BookInfoMenuAction.name`。 */
private const val MENU_PREFIX = "book_"

@Composable
private fun BookInfoTopBarActions(
    state: BookInfoUiState,
    onMenuAction: (BookInfoMenuAction) -> Unit,
) {
    // 未验证时只留返回：编辑/分享/更多都会导出真实书信息
    if (state.privateLocked) return
    if (state.inBookshelf) {
        TopBarActionButton(
            onClick = { onMenuAction(BookInfoMenuAction.Edit) },
            imageVector = Icons.Default.Edit,
            contentDescription = stringResource(R.string.edit)
        )
    }
    TopBarActionButton(
        onClick = { onMenuAction(BookInfoMenuAction.Share) },
        imageVector = Icons.Default.Share,
        contentDescription = stringResource(R.string.share)
    )
    BookInfoOverflowAction(
        state = state,
        onMenuAction = onMenuAction,
    )
}

@Composable
private fun BookInfoOverflowAction(
    state: BookInfoUiState,
    onMenuAction: (BookInfoMenuAction) -> Unit,
) {
    val book = state.book
    val source = state.bookSourceUi
    // 条件项保留原有顺序与可见性；ID = 前缀 + 枚举名，分派时无歧义还原成动作。
    TopBarActionMenu(
        groups = persistentListOf(
            AppActionGroup(
                id = "book_info_menu",
                actions = buildList {
                    if (source?.hasCustomButton == true) {
                        add(
                            AppAction(
                                id = "$MENU_PREFIX${BookInfoMenuAction.CustomButton.name}",
                                label = stringResource(R.string.custom_button),
                            )
                        )
                    }
                    if (state.inBookshelf) {
                        add(
                            AppAction(
                                id = "$MENU_PREFIX${BookInfoMenuAction.Edit.name}",
                                label = stringResource(R.string.edit),
                            )
                        )
                    }
                    add(
                        AppAction(
                            id = "$MENU_PREFIX${BookInfoMenuAction.Refresh.name}",
                            label = stringResource(R.string.refresh),
                        )
                    )
                    add(
                        AppAction(
                            id = "$MENU_PREFIX${BookInfoMenuAction.ReadRecord.name}",
                            label = stringResource(R.string.read_record),
                        )
                    )
                    if (state.inBookshelf && book != null) {
                        add(
                            AppAction(
                                id = "$MENU_PREFIX${BookInfoMenuAction.ToggleReadRecordDisabled.name}",
                                label = stringResource(R.string.book_disable_read_record),
                                checked = book.disableReadRecord,
                            )
                        )
                    }
                    if (book?.isLocal == true) {
                        add(
                            AppAction(
                                id = "$MENU_PREFIX${BookInfoMenuAction.SyncRemote.name}",
                                label = stringResource(R.string.re_sync_webdav),
                            )
                        )
                        add(
                            AppAction(
                                id = "$MENU_PREFIX${BookInfoMenuAction.Upload.name}",
                                label = stringResource(R.string.upload_to_remote),
                            )
                        )
                    }
                    if (source?.hasLogin == true) {
                        add(
                            AppAction(
                                id = "$MENU_PREFIX${BookInfoMenuAction.Login.name}",
                                label = stringResource(R.string.login),
                            )
                        )
                    }
                    if (source != null) {
                        add(
                            AppAction(
                                id = "$MENU_PREFIX${BookInfoMenuAction.SetSourceVariable.name}",
                                label = stringResource(R.string.set_source_variable),
                            )
                        )
                        add(
                            AppAction(
                                id = "$MENU_PREFIX${BookInfoMenuAction.SetBookVariable.name}",
                                label = stringResource(R.string.set_book_variable),
                            )
                        )
                        add(
                            AppAction(
                                id = "$MENU_PREFIX${BookInfoMenuAction.CopyBookUrl.name}",
                                label = stringResource(R.string.copy_book_url),
                            )
                        )
                        add(
                            AppAction(
                                id = "$MENU_PREFIX${BookInfoMenuAction.CopyTocUrl.name}",
                                label = stringResource(R.string.copy_toc_url),
                            )
                        )
                    }
                    add(
                        AppAction(
                            id = "$MENU_PREFIX${BookInfoMenuAction.Top.name}",
                            label = stringResource(R.string.to_top),
                        )
                    )
                    if (book?.isLocal == false) {
                        add(
                            AppAction(
                                id = "$MENU_PREFIX${BookInfoMenuAction.ToggleCanUpdate.name}",
                                label = stringResource(R.string.allow_update),
                                checked = book.canUpdate,
                            )
                        )
                    }
                    if (book?.isLocal == true && book.type and BookType.text > 0) {
                        add(
                            AppAction(
                                id = "$MENU_PREFIX${BookInfoMenuAction.ToggleSplitLongChapter.name}",
                                label = stringResource(R.string.split_long_chapter),
                                checked = book.splitLongChapter,
                            )
                        )
                    }
                    add(
                        AppAction(
                            id = "$MENU_PREFIX${BookInfoMenuAction.ToggleDeleteAlert.name}",
                            label = stringResource(R.string.delete_alert),
                            checked = state.deleteAlertEnabled,
                        )
                    )
                    add(
                        AppAction(
                            id = "$MENU_PREFIX${BookInfoMenuAction.ClearCache.name}",
                            label = stringResource(R.string.clear_cache),
                        )
                    )
                    add(
                        AppAction(
                            id = "$MENU_PREFIX${BookInfoMenuAction.ShowLog.name}",
                            label = stringResource(R.string.log),
                        )
                    )
                    add(
                        AppAction(
                            id = "$MENU_PREFIX${BookInfoMenuAction.TogglePrivate.name}",
                            label = stringResource(
                                if (state.bookPrivate) {
                                    R.string.private_unmark_book
                                } else {
                                    R.string.private_mark_book
                                }
                            ),
                            checked = state.bookPrivate,
                        )
                    )
                }.toImmutableList(),
            ),
        ),
        onAction = { id ->
            BookInfoMenuAction.entries
                .firstOrNull { id == "$MENU_PREFIX${it.name}" }
                ?.let(onMenuAction)
        },
    )
}

@Composable
private fun BookInfoBackdrop(
    book: BookInfoBookUi,
    style: BookInfoBackdropStyle,
    usesDefaultCover: Boolean,
    onNetworkCoverLoadError: (String?) -> Unit,
) {
    val backdropState = remember(
        book.name,
        book.author,
        book.coverPath,
        book.origin,
        usesDefaultCover,
        style,
    ) {
        BookInfoBackdropState(
            name = book.name,
            author = book.author,
            coverPath = if (usesDefaultCover) null else book.coverPath,
            sourceOrigin = if (usesDefaultCover) null else book.origin,
            style = style,
        )
    }
    val seedOverlay = lerp(
        LegadoTheme.colorScheme.secondaryContainer,
        LegadoTheme.seedColor,
        0.42f
    )
    Box(
        modifier = Modifier
            .fillMaxSize()
            .clearAndSetSemantics { }
    ) {
        Crossfade(
            targetState = backdropState,
            animationSpec = tween(800),
            label = "BackdropCrossfade"
        ) { currentBook ->
            if (currentBook.style.showCover) {
                BookCoverImage(
                    name = currentBook.name,
                    author = currentBook.author,
                    path = currentBook.coverPath,
                    sourceOrigin = currentBook.sourceOrigin,
                    memoryCacheKey = currentBook.coverPath?.let { "$it#book-info-backdrop" },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(480.dp)
                        .then(
                            if (currentBook.style.blurCover) {
                                Modifier.blur(24.dp)
                            } else {
                                Modifier
                            }
                        ),
                    contentScale = ContentScale.Crop,
                    showLoadingPlaceholder = false,
                    onError = { onNetworkCoverLoadError(currentBook.coverPath) },
                    requestBuilder = {
                        size(Size(384, 384))
                    }
                )
            }
        }
        if (style.applySeedOverlay) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(seedOverlay.copy(alpha = 0.34f))
            )
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colorStops = arrayOf(
                            0f to Color.Transparent,
                            0.20f to if (style.applySeedOverlay) {
                                seedOverlay.copy(alpha = 0.10f)
                            } else {
                                Color.Transparent
                            },
                            0.40f to if (style.applySeedOverlay) {
                                seedOverlay.copy(alpha = 0.18f)
                            } else {
                                LegadoTheme.colorScheme.surface.copy(alpha = 0.35f)
                            },
                            0.60f to LegadoTheme.colorScheme.surface.copy(alpha = 0.85f),
                            0.80f to LegadoTheme.colorScheme.surface,
                            1f to LegadoTheme.colorScheme.surface,
                        )
                    )
                )
        )
    }
}

private data class BookInfoBackdropState(
    val name: String,
    val author: String,
    val coverPath: String?,
    val sourceOrigin: String?,
    val style: BookInfoBackdropStyle,
)

/** 书名长按菜单的稳定 ID；声明与分派共用，避免字面量漂移。 */
private const val TITLE_MENU_SEARCH = "title_menu_search"
private const val TITLE_MENU_TOGGLE_EXPAND = "title_menu_toggle_expand"

@Composable
private fun bookInfoTitleMenuGroups(isTitleExpanded: Boolean): ImmutableList<AppActionGroup> =
    persistentListOf(
        AppActionGroup(
            id = "book_info_title_menu",
            actions = persistentListOf(
                AppAction(id = TITLE_MENU_SEARCH, label = stringResource(R.string.search)),
                AppAction(
                    id = TITLE_MENU_TOGGLE_EXPAND,
                    label = stringResource(
                        if (isTitleExpanded) R.string.collapse else R.string.expand
                    ),
                ),
            ),
        ),
    )

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BookInfoHeader(
    book: BookInfoBookUi,
    highlightedTags: List<HighlightedTag>,
    kindLabels: List<String>,
    groupNames: String?,
    onKindClick: (String, String) -> Unit,
    onCoverClick: () -> Unit,
    onCoverLongClick: () -> Unit,
    onAuthorClick: (Boolean, String?) -> Unit,
    onBookNameClick: (Boolean) -> Unit,
    onOriginClick: () -> Unit,
    onNetworkCoverLoadError: () -> Unit,
    usesDefaultCover: Boolean,
    applySeedOverlay: Boolean,
    sharedTransitionScope: SharedTransitionScope?,
    animatedVisibilityScope: AnimatedVisibilityScope?,
    sharedCoverKey: String?,
    // 未验证时就地脱敏：保留同一套布局与共享元素，只把封面模糊、文字换成占位条
    locked: Boolean = false,
) {
    val coverDescription = stringResource(R.string.a11y_book_cover_actions, book.name)
    val hiddenDescription = stringResource(R.string.private_hidden_label)
    val coverPath = if (usesDefaultCover) null else book.coverPath
    // “限制封面比例”设置开启（默认）时固定 5:7，与旧版一致；关闭后按原图比例自适应
    val allowCoverRatioAdapt =
        !LocalAppUiConfiguration.current.cover.restrictCoverRatio
    // 初始值优先取该封面已加载过的比例缓存，重进详情页不必先回弹 5:7 再等图重载
    val coverAspectRatioState = remember(allowCoverRatioAdapt, book.bookUrl, coverPath) {
        mutableFloatStateOf(
            if (allowCoverRatioAdapt) {
                cachedCoverAspectRatio(coverPath) ?: BOOK_INFO_COVER_DEFAULT_ASPECT_RATIO
            } else {
                BOOK_INFO_COVER_DEFAULT_ASPECT_RATIO
            }
        )
    }
    val coverHeightDp = bookInfoCoverHeightDp(
        if (allowCoverRatioAdapt) coverAspectRatioState.floatValue
        else BOOK_INFO_COVER_DEFAULT_ASPECT_RATIO
    )
    // 比例合法性已在 BookCoverImage 上报前校验，这里直接写入
    val onCoverImageAspectRatio: ((Float) -> Unit)? = if (allowCoverRatioAdapt) {
        { aspectRatio -> coverAspectRatioState.floatValue = aspectRatio }
    } else null
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        Color.Transparent,
                        if (applySeedOverlay) {
                            lerp(LegadoTheme.colorScheme.surface, LegadoTheme.seedColor, 0.08f)
                                .copy(alpha = 0.5f)
                        } else {
                            LegadoTheme.colorScheme.surface.copy(alpha = 0.5f)
                        },
                        LegadoTheme.colorScheme.surface,
                    )
                )
            )
            .padding(top = 16.dp, bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Box(
                    modifier = Modifier
                        .width(BOOK_INFO_COVER_WIDTH_DP.dp)
                        .height(coverHeightDp.dp)
                        .then(
                            // 脱敏时封面不可点：点开大图等于直接泄漏
                            if (locked) {
                                Modifier
                            } else {
                                Modifier.combinedClickable(
                                    onClick = onCoverClick,
                                    onLongClick = onCoverLongClick
                                )
                            }
                        )
                        .semantics {
                            role = Role.Button
                            contentDescription = if (locked) hiddenDescription else coverDescription
                        }
                ) {
                    if (locked) {
                        PrivateLockedCover(
                            name = null,
                            author = null,
                            path = coverPath,
                            sourceOrigin = if (usesDefaultCover) null else book.origin,
                            bookUrl = book.bookUrl,
                            modifier = Modifier.fillMaxSize(),
                            // 同一个 key + 同一个 scope：共享元素动画在脱敏态下依然连续
                            sharedCoverKey = sharedCoverKey,
                            sharedTransitionScope = sharedTransitionScope,
                            animatedVisibilityScope = animatedVisibilityScope,
                            onImageAspectRatio = onCoverImageAspectRatio,
                        )
                    } else {
                        CoilBookCover(
                            name = book.name,
                            author = book.author,
                            path = coverPath,
                            sourceOrigin = if (usesDefaultCover) null else book.origin,
                            // 传 bookUrl 供别名缓存键。详情页故意不设 preferCache：
                            // 在线时仍走完整链路拉新链接并刷新别名，保证封面换图后书架也能更新；
                            // 精确命中时同样不跑脚本。
                            bookUrl = book.bookUrl,
                            onError = onNetworkCoverLoadError,
                            modifier = Modifier.fillMaxSize(),
                            showLoadingPlaceholder = sharedCoverKey == null,
                            sharedTransitionScope = sharedTransitionScope,
                            animatedVisibilityScope = animatedVisibilityScope,
                            sharedCoverKey = sharedCoverKey,
                            onImageAspectRatio = onCoverImageAspectRatio,
                        )
                    }
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .align(Alignment.CenterVertically)
                        .padding(top = 8.dp, bottom = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (locked) {
                        // 书名 / 作者 / 来源全部换成占位条：不渲染任何真实字符串，也不响应点击
                        PrivateMaskLine(widthFraction = 0.72f, thickness = 20.dp)
                        PrivateMaskLine(
                            modifier = Modifier.padding(top = 6.dp),
                            widthFraction = 0.42f,
                            thickness = 12.dp
                        )
                        PrivateMaskLine(
                            modifier = Modifier.padding(top = 6.dp),
                            widthFraction = 0.3f,
                            thickness = 9.dp
                        )
                    } else {
                        var showTitleMenu by remember { mutableStateOf(false) }
                        var isTitleExpanded by rememberSaveable { mutableStateOf(false) }
                        Box {
                            AnimatedTextLine(
                                text = book.name,
                                style = LegadoTheme.typography.headlineSmall,
                                fontWeight = FontWeight.Bold,
                                maxLines = if (isTitleExpanded) Int.MAX_VALUE else 2,
                                modifier = Modifier.combinedClickable(
                                    onClick = { onBookNameClick(false) },
                                    onLongClick = { showTitleMenu = true }
                                )
                            )
                            // 长按节点在这层 Box 里由书名自己持有；受控弹层模式让入口只画菜单，
                            // 不包可点节点，长按 / 单击语义与锚点矩形都保持原样。
                            AppActionMenu(
                                groups = bookInfoTitleMenuGroups(isTitleExpanded),
                                onAction = { id ->
                                    when (id) {
                                        TITLE_MENU_SEARCH -> onBookNameClick(true)
                                        TITLE_MENU_TOGGLE_EXPAND ->
                                            isTitleExpanded = !isTitleExpanded
                                    }
                                },
                                modifier = Modifier.matchParentSize(),
                                embeddedExpanded = showTitleMenu,
                                onDismissRequest = { showTitleMenu = false },
                                trigger = {},
                            )
                        }
                        val authorLabels = remember(book.realAuthor) {
                            book.realAuthor.split(",", "，")
                                .map { it.trim() }
                                .filter { it.isNotBlank() }
                        }
                        if (authorLabels.size > 1) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                authorLabels.forEach { author ->
                                    AnimatedTextLine(
                                        text = author,
                                        style = LegadoTheme.typography.bodyLarge,
                                        color = LegadoTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.combinedClickable(
                                            onClick = { onAuthorClick(false, author) },
                                            onLongClick = { onAuthorClick(true, author) }
                                        )
                                    )
                                }
                            }
                        } else {
                            AnimatedTextLine(
                                text = stringResource(R.string.author_show, book.realAuthor),
                                style = LegadoTheme.typography.bodyLarge,
                                color = LegadoTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.combinedClickable(
                                    onClick = { onAuthorClick(false, null) },
                                    onLongClick = { onAuthorClick(true, null) }
                                )
                            )
                        }
                        AnimatedTextLine(
                            text = stringResource(R.string.origin_show, book.originName),
                            style = LegadoTheme.typography.labelMedium,
                            color = LegadoTheme.colorScheme.primary,
                            modifier = Modifier.clickable(onClick = onOriginClick)
                        )
                    }
                }
            }
            if (locked) {
                PrivateMaskLine(widthFraction = 0.5f, thickness = 24.dp)
            } else if (highlightedTags.isNotEmpty()) {
                HighlightTagRow(tags = highlightedTags)
            }
            if (locked) {
                PrivateMaskLine(
                    modifier = Modifier.padding(top = 2.dp),
                    widthFraction = 0.34f,
                    thickness = 20.dp
                )
            } else if (kindLabels.isNotEmpty() || !groupNames.isNullOrBlank()) {
                val kindListState = rememberLazyListState()
                LazyRow(
                    state = kindListState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .fadingEdge(kindListState),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    groupNames?.takeIf { it.isNotBlank() }?.let {
                        item(key = "group-$it") {
                            TextCard(
                                text = stringResource(R.string.group_s, it),
                                textStyle = LegadoTheme.typography.labelLargeEmphasized,
                                backgroundColor = LegadoTheme.colorScheme.surfaceContainer,
                                contentColor = LegadoTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    itemsIndexed(
                        items = kindLabels,
                        key = { index, label -> "kind-$index-$label" }
                    ) { _, label ->
                        val (labelText, labelUrl) = parseKindTagLabel(label)
                        TextCard(
                            text = labelText,
                            textStyle = LegadoTheme.typography.labelLargeEmphasized,
                            backgroundColor = LegadoTheme.colorScheme.surfaceContainer,
                            contentColor = LegadoTheme.colorScheme.onSurfaceVariant,
                            onClick = labelUrl?.let { url -> { onKindClick(labelText, url) } },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BookInfoActions(
    inBookshelf: Boolean,
    hasShelfDuplicates: Boolean,
    onShelfClick: () -> Unit,
    onTocClick: () -> Unit,
    onGroupClick: () -> Unit,
    onSourceClick: () -> Unit,
    onReadRecordClick: () -> Unit,
) {
    var awaitingShelfAddition by rememberSaveable { mutableStateOf(false) }
    var showShelfRemoveHint by rememberSaveable { mutableStateOf(false) }
    var showLongPressGroupHint by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(inBookshelf) {
        if (awaitingShelfAddition && inBookshelf) {
            awaitingShelfAddition = false
            showShelfRemoveHint = true
            delay(1000)
            showShelfRemoveHint = false
            showLongPressGroupHint = true
            delay(1000)
            showLongPressGroupHint = false
        } else if (!inBookshelf) {
            awaitingShelfAddition = false
            showShelfRemoveHint = false
            showLongPressGroupHint = false
        }
    }

    // 未入架但书架里已有同作品副本时，把书架按钮标成冲突态：点击会弹冲突 Sheet，
    // 提前告诉用户这一步要问「共存还是迁移」。
    // 已入架时按钮不高亮：可做的事情（副本 / 分组 / 删除）改由点击后的删除 Sheet 给出。
    val conflictHighlight = !inBookshelf && hasShelfDuplicates
    val shelfLabel = when {
        showShelfRemoveHint -> stringResource(R.string.click_to_remove)
        showLongPressGroupHint -> stringResource(R.string.long_press_group)
        inBookshelf -> stringResource(R.string.already_in_bookshelf)
        conflictHighlight -> stringResource(R.string.bookshelf_conflict_hint)
        else -> stringResource(R.string.add_to_bookshelf)
    }
    val shelfDescription = when {
        conflictHighlight -> stringResource(R.string.bookshelf_conflict_hint_desc)
        else -> shelfLabel
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(LegadoTheme.colorScheme.surface)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        BookInfoActionCard(
            modifier = Modifier.weight(1f),
            icon = when {
                conflictHighlight -> Icons.Default.Shuffle
                inBookshelf -> Icons.Outlined.Book
                else -> Icons.Default.BookmarkAdd
            },
            label = shelfLabel,
            contentDescription = shelfDescription,
            containerColor = if (conflictHighlight) {
                LegadoTheme.colorScheme.secondaryContainer
            } else {
                LegadoTheme.colorScheme.surfaceContainerLow
            },
            contentColor = if (conflictHighlight) {
                LegadoTheme.colorScheme.onSecondaryContainer
            } else {
                LegadoTheme.colorScheme.onSurface
            },
            onLongClick = onGroupClick,
            onClick = {
                if (!inBookshelf) {
                    awaitingShelfAddition = true
                } else {
                    awaitingShelfAddition = false
                    showShelfRemoveHint = false
                    showLongPressGroupHint = false
                }
                onShelfClick()
            },
        )
        BookInfoActionCard(
            modifier = Modifier.weight(1f),
            icon = Icons.AutoMirrored.Outlined.FormatListBulleted,
            label = stringResource(R.string.view_toc),
            onClick = onTocClick
        )
        BookInfoActionCard(
            modifier = Modifier.weight(1f),
            icon = Icons.Default.Code,
            label = stringResource(R.string.change_origin),
            onClick = onSourceClick
        )
        BookInfoActionCard(
            modifier = Modifier.weight(1f),
            icon = Icons.Default.Timeline,
            label = stringResource(R.string.read_record),
            onClick = onReadRecordClick
        )
    }
}

@Composable
private fun BookInfoActionCard(
    modifier: Modifier = Modifier,
    icon: ImageVector,
    label: String,
    contentDescription: String = label,
    containerColor: Color = LegadoTheme.colorScheme.surfaceContainerLow,
    contentColor: Color = LegadoTheme.colorScheme.onSurface,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit
) {
    GlassCard(
        modifier = modifier.semantics(mergeDescendants = true) {
            role = Role.Button
            // 描述与可见文案一致时交给文本节点朗读，避免同一名称念两遍；
            // 仅冲突提示等补充信息才覆盖。
            if (contentDescription != label) this.contentDescription = contentDescription
        },
        onLongClick = onLongClick,
        onClick = onClick,
        containerColor = containerColor,
        contentColor = contentColor,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            AppIcon(icon, null)
            AnimatedTextLine(
                text = label,
                style = LegadoTheme.typography.bodySmall,
                maxLines = 2,
            )
        }
    }
}

@Composable
private fun BookInfoSummary(
    book: BookInfoBookUi,
    tocLoadFailed: Boolean,
    onRemarkClick: () -> Unit,
    bookSource: BookSource?,
    onJumpToAnotherApp: (Uri) -> Unit,
    onIntroButtonClick: (name: String, click: String) -> Unit,
    onIntroImageClick: (click: String) -> Unit,
    onIntroImageLongClick: (source: String) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(LegadoTheme.colorScheme.surface)
            .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        AnimatedTextLine(
            text = stringResource(R.string.toc_s, book.durChapterTitle ?: stringResource(R.string.loading)),
            style = LegadoTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
        )
        AnimatedTextLine(
            text = stringResource(R.string.lasted_show, book.latestChapterTitle ?: ""),
            style = LegadoTheme.typography.bodyMedium,
            color = LegadoTheme.colorScheme.onSurfaceVariant,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AnimatedTextLine(
                text = stringResource(R.string.read_chapter_total, book.totalChapterNum),
                style = LegadoTheme.typography.labelMedium,
                color = LegadoTheme.colorScheme.primary,
                fontWeight = FontWeight.Bold,
            )
            AppText(
                text = "|",
                color = LegadoTheme.colorScheme.secondary
            )
            AnimatedTextLine(
                text = when {
                    book.durChapterIndex == 0 && book.durChapterPos == 0 -> stringResource(R.string.is_unread)
                    book.durChapterIndex + 1 == book.totalChapterNum && book.totalChapterNum > 0 -> "已读完"
                    else -> stringResource(R.string.read_chapter_index, book.durChapterIndex + 1)
                },
                style = LegadoTheme.typography.labelMedium,
                color = LegadoTheme.colorScheme.secondary,
            )
            if (tocLoadFailed) {
                AppText(
                    text = " · ",
                    color = LegadoTheme.colorScheme.secondary
                )
                AnimatedTextLine(
                    text = stringResource(R.string.error_load_toc),
                    style = LegadoTheme.typography.labelMedium,
                    color = LegadoTheme.colorScheme.error
                )
            }
        }
        Spacer(modifier = Modifier.height(4.dp))
        book.remark?.takeIf { it.isNotBlank() }?.let { remark ->
            GlassCard(
                modifier = Modifier.fillMaxWidth(),
                onClick = onRemarkClick,
                containerColor = LegadoTheme.colorScheme.surfaceContainerLow,
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    AnimatedTextLine(
                        text = remark,
                        style = LegadoTheme.typography.labelMediumEmphasized
                    )
                }
            }
        }
        Spacer(modifier = Modifier.height(4.dp))
        BookInfoIntro(
            intro = book.intro,
            baseUrl = book.bookUrl
                .takeIf { it.startsWith("http", true) }
                ?.substringBefore(","),
            bookSource = bookSource,
            onJumpToAnotherApp = onJumpToAnotherApp,
            onButtonClick = onIntroButtonClick,
            onImageClick = onIntroImageClick,
            onImageLongClick = onIntroImageLongClick,
        )
    }
}

/**
 * 上游书籍详情页的简介渲染：
 * - `<useweb>...<` 用 WebView 渲染（注入缓存/书源/Java 桥接 JS，处理 legado/yuedu 等 scheme）
 * - `<usehtml>...<` 用 HTML 渲染（含行内图片/链接/样式）
 * - `<md>...<` 用 Markdown 渲染
 * - 其余纯文本
 */
@Composable
private fun BookInfoIntro(
    intro: String?,
    baseUrl: String?,
    bookSource: BookSource?,
    onJumpToAnotherApp: (Uri) -> Unit,
    onButtonClick: (name: String, click: String) -> Unit,
    onImageClick: (click: String) -> Unit,
    onImageLongClick: (source: String) -> Unit,
) {
    val context = LocalContext.current
    val content = remember(intro) { parseBookInfoIntro(intro) }
    if (content == null) {
        AnimatedTextLine(
            text = stringResource(R.string.intro_show_null),
            style = LegadoTheme.typography.bodyMedium,
        )
        return
    }
    when (val c = content) {
        is BookInfoIntroContent.Web -> BookInfoWebIntro(
            html = c.html,
            baseUrl = baseUrl,
            bookSource = bookSource,
            onJumpToAnotherApp = onJumpToAnotherApp,
        )

        is BookInfoIntroContent.Html -> HtmlContent(
            html = c.html,
            interactive = true,
            onButtonClick = onButtonClick,
            onImageClick = onImageClick,
            onImageLongClick = onImageLongClick,
            imageModel = { imageUrl ->
                buildCoverImageRequest(
                    context = context,
                    data = imageUrl,
                    sourceOrigin = bookSource?.bookSourceUrl,
                    loadOnlyWifi = false,
                )
            },
        )

        is BookInfoIntroContent.Markdown -> MarkdownBlock(
            content = c.markdown,
            imageModel = { imageUrl ->
                buildCoverImageRequest(
                    context = context,
                    data = imageUrl,
                    sourceOrigin = bookSource?.bookSourceUrl,
                    loadOnlyWifi = false,
                )
            },
            onImageClick = onImageClick,
            onImageLongClick = onImageLongClick,
        )

        is BookInfoIntroContent.Plain -> AnimatedTextLine(
            text = c.text,
            style = LegadoTheme.typography.bodyMedium,
        )
    }
}

private sealed interface BookInfoIntroContent {
    data class Web(val html: String) : BookInfoIntroContent
    data class Html(val html: String) : BookInfoIntroContent
    data class Markdown(val markdown: String) : BookInfoIntroContent
    data class Plain(val text: String) : BookInfoIntroContent
}

/**
 * 解析简介前缀，与上游 showBookIntro 一致：
 * 前缀 `<useweb>`/`<usehtml>`/`<md>`（忽略大小写）后直到最后一个 `<` 之间的内容为待渲染文本；
 * 前缀残缺时按纯文本回退。
 */
private fun parseBookInfoIntro(intro: String?): BookInfoIntroContent? {
    if (intro.isNullOrBlank()) return null
    return when {
        intro.startsWith("<useweb>", ignoreCase = true) -> {
            val lastIndex = intro.lastIndexOf("<")
            if (lastIndex < 8) {
                BookInfoIntroContent.Plain(HtmlFormatter.formatDisplayText(intro))
            } else {
                BookInfoIntroContent.Web(intro.substring(8, lastIndex))
            }
        }

        intro.startsWith("<usehtml>", ignoreCase = true) -> {
            val lastIndex = intro.lastIndexOf("<")
            if (lastIndex < 9) {
                BookInfoIntroContent.Plain(HtmlFormatter.formatDisplayText(intro))
            } else {
                BookInfoIntroContent.Html(intro.substring(9, lastIndex))
            }
        }

        intro.startsWith("<md>", ignoreCase = true) -> {
            val lastIndex = intro.lastIndexOf("<")
            if (lastIndex < 4) {
                BookInfoIntroContent.Plain(HtmlFormatter.formatDisplayText(intro))
            } else {
                BookInfoIntroContent.Markdown(intro.substring(4, lastIndex))
            }
        }

        else -> BookInfoIntroContent.Plain(HtmlFormatter.formatDisplayText(intro))
    }
}

/**
 * `<useweb>` 简介：用 WebView 渲染，注入与上游一致的 JS 桥接
 * （WebCacheManager 缓存、书源对象、WebJsExtensions），
 * 并处理 legado/yuedu scheme（导入）与其他 scheme（确认后跳转）。
 *
 * WebView 经 [WebViewContainerCompose] 的 FrameLayout 间接挂载（#2468）。
 */
@Composable
private fun BookInfoWebIntro(
    html: String,
    baseUrl: String?,
    bookSource: BookSource?,
    onJumpToAnotherApp: (Uri) -> Unit,
) {
    val context = LocalContext.current
    // 初始高度先给一屏，否则 WebView 在 0 高度下不会被布局，也就无法测量内容高度
    // 分屏/折叠屏下物理屏高不等于容器高，初始占位高度按窗口容器算
    val pageHeight = with(LocalDensity.current) {
        LocalWindowInfo.current.containerSize.height.toDp()
    }.coerceAtLeast(320.dp)
    val textColor = LegadoTheme.colorScheme.onSurface
    val textColorHex = remember(textColor) {
        ColorUtils.intToString(textColor.toArgb())
    }
    val wrappedHtml = remember(html, textColorHex) {
        buildBookInfoWebIntroHtml(html, textColorHex)
    }
    val loadKey = remember(baseUrl, wrappedHtml) { "${baseUrl.orEmpty()}\n$wrappedHtml" }
    val contentHeightState = remember(loadKey) { mutableStateOf<Dp?>(null) }
    val loadedKeyState = remember { mutableStateOf<String?>(null) }
    val isCurrentLoad = { loadedKeyState.value == loadKey }
    val jumpToAnotherApp by rememberUpdatedState(onJumpToAnotherApp)
    // 首次测量立即收起整屏占位；后续内容变化（图片加载等）防抖后一次性提交，
    // 减少加载后的 resize 次数
    val pendingCssHeightState = remember(loadKey) { mutableStateOf<Float?>(null) }
    // evaluateJavascript 返回的是 CSS px，与 Compose dp 等值，不能再乘/除 density
    val onCssHeight: (Float) -> Unit = { cssHeight ->
        if (contentHeightState.value == null) {
            contentHeightState.value = cssHeight.dp
        } else {
            pendingCssHeightState.value = cssHeight
        }
    }
    LaunchedEffect(pendingCssHeightState.value) {
        val cssHeight = pendingCssHeightState.value ?: return@LaunchedEffect
        delay(400)
        val next = cssHeight.dp
        val current = contentHeightState.value
        if (current == null || abs(current.value - next.value) > 8f) {
            contentHeightState.value = next
        }
    }
    // 书源变化（关联书籍换源等）时整体重建：JavascriptInterface 绑定了源对象
    key(bookSource?.bookSourceUrl) {
        WebViewContainerCompose(
            modifier = Modifier
                .fillMaxWidth()
                .height(contentHeightState.value ?: pageHeight),
            createWebView = { context ->
                createBookInfoWebIntroWebView(context, bookSource)
            },
            update = { webView ->
                if (loadedKeyState.value != loadKey) {
                    loadedKeyState.value = loadKey
                    // client 与触摸监听持有本次加载的状态闭包，只在换载时重建，
                    // 不随每次重组重复创建
                    webView.webViewClient = buildBookInfoWebIntroClient(
                        context = context,
                        isCurrentLoad = isCurrentLoad,
                        onCssHeight = onCssHeight,
                        onJumpToAnotherApp = { jumpToAnotherApp(it) },
                    )
                    webView.setOnTouchListener { _, event ->
                        if (
                            event.action == MotionEvent.ACTION_UP ||
                            event.action == MotionEvent.ACTION_CANCEL
                        ) {
                            scheduleBookInfoWebIntroHeightMeasure(
                                webView = webView,
                                isCurrentLoad = isCurrentLoad,
                                onCssHeight = onCssHeight,
                                delays = bookInfoWebIntroTouchMeasureDelays,
                            )
                        }
                        false
                    }
                    webView.stopLoading()
                    webView.loadDataWithBaseURL(baseUrl, wrappedHtml, "text/html", "utf-8", baseUrl)
                }
            },
        )
    }
}

/**
 * 详情页 `<useweb>` 简介的 WebView：实例级配置（settings、JS 桥接、ChromeClient），
 * 随 [WebViewContainerCompose] 的 factory 创建。
 */
@SuppressLint("SetJavaScriptEnabled")
private fun createBookInfoWebIntroWebView(context: Context, bookSource: BookSource?): WebView =
    WebView(context).apply {
        setBackgroundColor(android.graphics.Color.TRANSPARENT)
        settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            loadsImagesAutomatically = true
            blockNetworkImage = false
            mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
            mediaPlaybackRequiresUserGesture = false
            builtInZoomControls = false
            displayZoomControls = false
            textZoom = 100
        }
        // useweb 简介可能是整页 HTML：禁用 overscroll 与滚动条，滚动交给外层 LazyColumn
        overScrollMode = View.OVER_SCROLL_NEVER
        isVerticalScrollBarEnabled = false
        webChromeClient = buildBookInfoWebChromeClient()
        addJavascriptInterface(WebCacheManager, WebJsExtensions.nameCache)
        bookSource?.let { source ->
            addJavascriptInterface(source as BaseSource, WebJsExtensions.nameSource)
            addJavascriptInterface(
                WebJsExtensions(source, null, this),
                WebJsExtensions.nameJava
            )
        }
    }

/**
 * `<useweb>` 简介的 HTML 外壳：透明背景 + viewport + 主题文字色。
 * 缺少 viewport 时 WebView 会按 980px 视口布局，简介排版会塌缩。
 */
private fun buildBookInfoWebIntroHtml(html: String, textColorHex: String): String = """
    <html>
    <head>
      <meta name="viewport" content="width=device-width, initial-scale=1">
      <style>
        html, body {
          background: transparent !important;
          color: $textColorHex;
          margin: 0;
          padding: 0;
          font-size: 14px;
          line-height: 1.7;
          word-break: break-word;
          -webkit-user-select: text !important;
          user-select: text !important;
        }
        body * {
          -webkit-user-select: text !important;
          user-select: text !important;
        }
        img, video, iframe {
          max-width: 100%;
          height: auto;
        }
      </style>
    </head>
    <body>$html</body>
    </html>
""".trimIndent()

// MissingOnRenderProcessGone：该规则按 Java PSI 查构造调用，看不到 Kotlin 匿名对象里的 override。
@SuppressLint("MissingOnRenderProcessGone")
private fun buildBookInfoWebIntroClient(
    context: Context,
    isCurrentLoad: () -> Boolean,
    onCssHeight: (Float) -> Unit,
    onJumpToAnotherApp: (Uri) -> Unit,
): WebViewClient = object : WebViewClient() {

    private val injectionString = WebJsExtensions.getInjectionString

    override fun shouldOverrideUrlLoading(
        view: WebView?,
        request: WebResourceRequest?,
    ): Boolean {
        val url = request?.url ?: return super.shouldOverrideUrlLoading(view, request)
        return when (url.scheme) {
            "http", "https" -> false
            "legado", "yuedu" -> {
                context.startActivity(
                    Intent(context, OnLineImportActivity::class.java).apply {
                        data = url
                    }
                )
                true
            }

            else -> {
                onJumpToAnotherApp(url)
                true
            }
        }
    }

    // 渲染进程被系统回收时默认会连带杀掉宿主进程
    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean =
        view.handleRenderProcessGone()

    override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
        super.onPageStarted(view, url, favicon)
        view?.let { runCatching { it.evaluateJavascript(injectionString, null) } }
    }

    override fun onPageFinished(view: WebView?, url: String?) {
        super.onPageFinished(view, url)
        val webView = view ?: return
        runCatching { webView.evaluateJavascript(injectionString, null) }
        scheduleBookInfoWebIntroHeightMeasure(
            webView = webView,
            isCurrentLoad = isCurrentLoad,
            onCssHeight = onCssHeight,
            delays = bookInfoWebIntroPageLoadMeasureDelays,
        )
    }
}

// MissingOnRenderProcessGone：onCreateWindow 里的弹窗 WebViewClient 已实现该回调，
// 但规则按 Java PSI 查构造调用，看不到 Kotlin 匿名对象里的 override。
@SuppressLint("SetJavaScriptEnabled", "MissingOnRenderProcessGone")
private fun buildBookInfoWebChromeClient(): WebChromeClient = object : WebChromeClient() {

    override fun onCreateWindow(
        view: WebView?,
        isDialog: Boolean,
        isUserGesture: Boolean,
        resultMsg: Message?,
    ): Boolean {
        val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
        val host = view ?: return false
        val popup = WebView(host.context).apply {
            settings.javaScriptEnabled = true
            webViewClient = object : WebViewClient() {
                override fun onRenderProcessGone(
                    view: WebView,
                    detail: RenderProcessGoneDetail,
                ): Boolean = view.handleRenderProcessGone()

                override fun shouldOverrideUrlLoading(
                    popupView: WebView?,
                    request: WebResourceRequest?,
                ): Boolean {
                    request?.url?.let { host.loadUrl(it.toString()) }
                    popupView?.post { popupView.destroy() }
                    return true
                }
            }
        }
        transport.webView = popup
        resultMsg.sendToTarget()
        return true
    }
}

private val bookInfoWebIntroPageLoadMeasureDelays = longArrayOf(0L, 120L, 360L, 720L, 1200L)

private val bookInfoWebIntroTouchMeasureDelays = longArrayOf(120L, 360L, 720L)

/**
 * 读取文档真实高度（CSS px）。只统计可见子元素底部，避免 useweb 页面把 body 撑满视口
 * 导致高度被拉到整屏。
 */
private val bookInfoWebIntroHeightJs = """
    (function() {
      var body = document.body;
      var doc = document.documentElement;
      var bottom = 0;
      if (body) {
        Array.prototype.forEach.call(body.children || [], function(el) {
          var style = window.getComputedStyle ? window.getComputedStyle(el) : null;
          if (style && (style.display === 'none' || style.visibility === 'hidden')) return;
          var rect = el.getBoundingClientRect ? el.getBoundingClientRect() : null;
          if (!rect) return;
          bottom = Math.max(bottom, rect.bottom + window.pageYOffset);
        });
      }
      var documentHeight = Math.max(
        body ? body.scrollHeight || 0 : 0,
        body ? body.offsetHeight || 0 : 0,
        doc ? doc.scrollHeight || 0 : 0,
        doc ? doc.offsetHeight || 0 : 0
      );
      return bottom > 1 ? bottom : documentHeight;
    })();
""".trimIndent()

private fun scheduleBookInfoWebIntroHeightMeasure(
    webView: WebView,
    isCurrentLoad: () -> Boolean,
    onCssHeight: (Float) -> Unit,
    delays: LongArray,
) {
    if (!isCurrentLoad()) return
    delays.forEach { delayMillis ->
        webView.postDelayed({
            if (!isCurrentLoad() || webView.handler == null || !webView.isAttachedToWindow) {
                return@postDelayed
            }
            runCatching {
                webView.evaluateJavascript(bookInfoWebIntroHeightJs) { result ->
                    if (!isCurrentLoad()) return@evaluateJavascript
                    val cssHeight = result?.trim()?.trim('"')?.toFloatOrNull()
                        ?: return@evaluateJavascript
                    if (cssHeight > 1f) {
                        onCssHeight(cssHeight)
                    }
                }
            }
        }, delayMillis)
    }
}
@Composable
private fun BookInfoDialogs(
    state: BookInfoUiState,
    onIntent: (BookInfoIntent) -> Unit,
) {
    val dialog = state.dialog
    var remarkText by remember(dialog) { mutableStateOf((dialog as? BookInfoDialog.EditRemark)?.remark.orEmpty()) }

    AppAlertDialog(
        data = dialog as? BookInfoDialog.EditRemark,
        onDismissRequest = { onIntent(BookInfoIntent.DismissDialog) },
        title = stringResource(R.string.edit_remark),
        confirmText = stringResource(android.R.string.ok),
        onConfirm = { onIntent(BookInfoIntent.UpdateRemark(remarkText)) },
        dismissText = stringResource(android.R.string.cancel),
        onDismiss = { onIntent(BookInfoIntent.DismissDialog) },
        content = {
            AppTextField(
                value = remarkText,
                onValueChange = { remarkText = it },
                label = stringResource(R.string.book_remark),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    )

    val unsupportedWebFile = dialog as? BookInfoDialog.UnsupportedWebFile
    AppAlertDialog(
        data = unsupportedWebFile,
        onDismissRequest = { onIntent(BookInfoIntent.DismissDialog) },
        title = stringResource(R.string.draw),
        text = unsupportedWebFile?.let {
            stringResource(
                R.string.file_not_supported,
                it.webFile.name
            )
        },
        confirmText = stringResource(R.string.open_fun),
        onConfirm = { onIntent(BookInfoIntent.OpenUnsupportedWebFile(it.webFile)) },
        dismissText = stringResource(android.R.string.cancel),
        onDismiss = { onIntent(BookInfoIntent.DismissDialog) },
    )

    AppAlertDialog(
        data = dialog as? BookInfoDialog.PhotoPreview,
        onDismissRequest = { onIntent(BookInfoIntent.DismissDialog) },
        title = stringResource(R.string.img_cover),
        confirmText = "保存到相册",
        onConfirm = { d ->
            onIntent(BookInfoIntent.SaveCover(d.path))
            onIntent(BookInfoIntent.DismissDialog)
        },
        dismissText = stringResource(android.R.string.cancel),
        onDismiss = { onIntent(BookInfoIntent.DismissDialog) },
        content = { d ->
            Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                CoilBookCover(
                    name = state.book?.name,
                    author = state.book?.author,
                    path = d.path,
                    sourceOrigin = state.book?.origin,
                    ignoreUseDefaultCover = true,
                    modifier = Modifier
                        .heightIn(max = 420.dp)
                        .fillMaxWidth(0.6f)
                )
            }
        }
    )

    AppAlertDialog(
        show = state.isBusy,
        onDismissRequest = {},
        content = {
            Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                AppCircularProgressIndicator()
            }
        }
    )

    AppLogSheet(show = state.showAppLogSheet, onDismissRequest = { onIntent(BookInfoIntent.DismissAppLogSheet) })
}

@Composable
private fun RelatedBooksBanner(
    title: String,
    books: ImmutableList<SearchBook>,
    onBookClick: (SearchBook, String?) -> Unit,
    onMoreClick: () -> Unit,
    showMore: Boolean = true,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 16.dp)
    ) {
        if (title.isNotBlank()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AppText(
                    text = title,
                    style = LegadoTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                if (showMore) {
                    SmallTonalButton(
                        onClick = onMoreClick,
                        icon = Icons.AutoMirrored.Filled.ArrowForward,
                        contentDescription = stringResource(R.string.a11y_related_books_more, title),
                    )
                }
            }
        }
        BannerModule(
            books = books.map { io.legado.app.ui.main.homepage.HomepageBookItemUi(book = it) }
                .toImmutableList(),
            onClick = onBookClick,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
        )
    }
}

@Composable
private fun BookInfoCharacters(
    characters: ImmutableList<BookInfoCharacterUi>,
    onCharacterClick: (String) -> Unit,
    onNetworkClick: () -> Unit,
    onViewAllClick: () -> Unit,
    onKnowledgeClick: () -> Unit,
    onEventsClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(LegadoTheme.colorScheme.surface)
            .padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AppText(
                text = stringResource(R.string.book_info_knowledge),
                style = LegadoTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
            )
            SmallTonalButton(
                onClick = onViewAllClick,
                icon = Icons.AutoMirrored.Outlined.FormatListBulleted,
                contentDescription = stringResource(R.string.book_characters),
            )
            Spacer(modifier = Modifier.width(4.dp))
            SmallTonalButton(
                onClick = onNetworkClick,
                icon = Icons.Default.Group,
                contentDescription = stringResource(R.string.character_network),
            )
            Spacer(modifier = Modifier.width(4.dp))
            SmallTonalButton(
                onClick = onKnowledgeClick,
                icon = Icons.Default.Book,
                contentDescription = stringResource(R.string.book_knowledge),
            )
            Spacer(modifier = Modifier.width(4.dp))
            SmallTonalButton(
                onClick = onEventsClick,
                icon = Icons.Default.Timeline,
                contentDescription = stringResource(R.string.plot_events),
            )
        }
        LazyRow(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(
                items = characters,
                key = { it.id },
            ) { character ->
                CharacterEntryCard(
                    character = character,
                    onClick = { onCharacterClick(character.id) },
                )
            }
        }
    }
}

@Composable
private fun CharacterEntryCard(
    character: BookInfoCharacterUi,
    onClick: () -> Unit,
) {
    val avatarLoadFailed = remember(character.avatarUri) { mutableStateOf(false) }
    val roleDisplayName = when (character.role) {
        io.legado.app.data.entities.BookCharacterProfile.ROLE_MALE_LEAD -> stringResource(R.string.role_male_lead)
        io.legado.app.data.entities.BookCharacterProfile.ROLE_FEMALE_LEAD -> stringResource(R.string.role_female_lead)
        io.legado.app.data.entities.BookCharacterProfile.ROLE_MALE_SUPPORTING -> stringResource(R.string.role_male_supporting)
        io.legado.app.data.entities.BookCharacterProfile.ROLE_FEMALE_SUPPORTING -> stringResource(R.string.role_female_supporting)
        else -> ""
    }

    GlassCard(
        modifier = Modifier.width(160.dp),
        onClick = onClick,
        containerColor = LegadoTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(LegadoTheme.colorScheme.surfaceContainerHighest),
                    contentAlignment = Alignment.Center,
                ) {
                    if (!character.avatarUri.isNullOrBlank() && !avatarLoadFailed.value) {
                        AsyncImage(
                            model = character.avatarUri,
                            contentDescription = null,
                            modifier = Modifier
                                .fillMaxSize()
                                .clip(CircleShape),
                            contentScale = ContentScale.Crop,
                            onError = { avatarLoadFailed.value = true },
                        )
                    } else {
                        AppIcon(
                            imageVector = Icons.Default.Person,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                            tint = LegadoTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(1.dp),
                ) {
                    AnimatedTextLine(
                        text = character.name,
                        style = LegadoTheme.typography.labelLarge,
                        maxLines = 1,
                    )
                    if (roleDisplayName.isNotBlank()) {
                        AnimatedTextLine(
                            text = roleDisplayName,
                            style = LegadoTheme.typography.labelSmall,
                            color = LegadoTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                }
            }
            if (character.tags.isNotBlank()) {
                AnimatedTextLine(
                    text = character.tags,
                    style = LegadoTheme.typography.labelSmall,
                    color = LegadoTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun BookInfoKnowledge(
    entries: ImmutableList<BookInfoKnowledgeUi>,
    onViewAllClick: () -> Unit,
) {
    if (entries.isEmpty()) return
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(LegadoTheme.colorScheme.surface)
            .padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AppText(
                text = stringResource(R.string.book_knowledge),
                style = LegadoTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
            )
            SmallTonalButton(
                onClick = onViewAllClick,
                icon = Icons.AutoMirrored.Filled.ArrowForward,
                contentDescription = stringResource(R.string.view_all),
            )
        }
        LazyRow(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(
                items = entries,
                key = { it.id },
            ) { entry ->
                KnowledgeInfoCard(
                    title = entry.title,
                    summary = entry.summary,
                )
            }
        }
    }
}

@Composable
private fun KnowledgeInfoCard(
    title: String,
    summary: String,
) {
    GlassCard(
        modifier = Modifier.width(140.dp),
        containerColor = LegadoTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            AnimatedTextLine(
                text = title,
                style = LegadoTheme.typography.titleSmall,
                maxLines = 1,
            )
            AnimatedTextLine(
                text = summary.ifBlank { stringResource(R.string.knowledge_content) },
                style = LegadoTheme.typography.bodySmall,
                color = LegadoTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
            )
        }
    }
}

@Composable
private fun BookInfoEvents(
    events: ImmutableList<BookInfoEventUi>,
    onViewAllClick: () -> Unit,
) {
    if (events.isEmpty()) return
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(LegadoTheme.colorScheme.surface)
            .padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AppText(
                text = stringResource(R.string.plot_events),
                style = LegadoTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
            )
            SmallTonalButton(
                onClick = onViewAllClick,
                icon = Icons.AutoMirrored.Filled.ArrowForward,
                contentDescription = stringResource(R.string.view_all),
            )
        }
        LazyRow(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(
                items = events,
                key = { it.id },
            ) { event ->
                EventInfoCard(
                    title = listOfNotNull(
                        event.characterName.takeIf { it.isNotBlank() },
                        event.chapterTitle.takeIf { it.isNotBlank() },
                    ).joinToString(" · ").ifBlank { stringResource(R.string.event_detail) },
                    content = event.content,
                )
            }
        }
    }
}

@Composable
private fun EventInfoCard(
    title: String,
    content: String,
) {
    GlassCard(
        modifier = Modifier.width(160.dp),
        containerColor = LegadoTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            AnimatedTextLine(
                text = title,
                style = LegadoTheme.typography.titleSmall,
                maxLines = 1,
            )
            AnimatedTextLine(
                text = content.ifBlank { stringResource(R.string.event_content) },
                style = LegadoTheme.typography.bodySmall,
                color = LegadoTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
            )
        }
    }
}

/**
 * kind 标签支持「显示名|链接」编码，链接必须是 http(s) 绝对地址或根相对路径；
 * 后半段不像链接时整段按普通文本展示，避免存量 kind 里合法的 `|` 被误拆或误跳转。
 */
internal fun parseKindTagLabel(label: String): Pair<String, String?> {
    val separator = label.indexOf('|')
    if (separator <= 0 || separator == label.lastIndex) return label to null
    val text = label.substring(0, separator)
    val url = label.substring(separator + 1).trim()
    val isLink = url.startsWith("http://", ignoreCase = true) ||
        url.startsWith("https://", ignoreCase = true) ||
        url.startsWith("/")
    return if (isLink) text to url else label to null
}
