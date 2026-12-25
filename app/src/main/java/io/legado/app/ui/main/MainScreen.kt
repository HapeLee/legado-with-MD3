package io.legado.app.ui.main

import android.content.Intent
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuOpen
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.WideNavigationRail
import androidx.compose.material3.WideNavigationRailItem
import androidx.compose.material3.WideNavigationRailItemDefaults
import androidx.compose.material3.WideNavigationRailValue
import androidx.compose.material3.contentColorFor
import androidx.compose.material3.rememberWideNavigationRailState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import io.legado.app.R
import io.legado.app.feature.explore.ExploreMainRoute
import io.legado.app.ui.book.readaloud.ReadAloudBarCapsuleEndPadding
import io.legado.app.ui.book.readaloud.ReadAloudBarCapsuleSize
import io.legado.app.ui.book.readaloud.ReadAloudBarCapsuleSlot
import io.legado.app.ui.book.readaloud.ReadAloudPlayerOverlayBus
import io.legado.app.ui.book.readaloud.morph.ReadAloudMorphState
import io.legado.app.ui.main.bookshelf.BookShelfItem
import io.legado.app.ui.main.bookshelf.BookshelfRouteScreen
import io.legado.app.ui.main.bookshelf.BookshelfViewModel
import io.legado.app.ui.main.home.HomeRouteScreen
import io.legado.app.ui.main.my.MyRouteScreen
import io.legado.app.ui.main.my.PrefClickEvent
import io.legado.app.ui.main.rss.RssRouteScreen
import io.legado.app.ui.theme.ComposeEngine
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.theme.LocalAppUiConfiguration
import io.legado.app.ui.theme.LocalBottomOverlayPadding
import io.legado.app.ui.theme.LocalMiuixBarBackdrop
import io.legado.app.ui.theme.ProvideAppContentColor
import io.legado.app.ui.widget.components.mochi.AppMochiNavigationBar
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import ui.feice.mochi.basic.MochiTabItem
import ui.feice.mochi.effect.glass.LocalMochiBackdrop
import ui.feice.mochi.effect.glass.rememberMochiBackdrop
import ui.feice.mochi.effect.glass.mochiBackdropSource
import top.yukonga.miuix.kmp.blur.layerBackdrop as miuixLayerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop as rememberMiuixLayerBackdrop
import top.yukonga.miuix.kmp.glass.GlassNavigationBar
import top.yukonga.miuix.kmp.glass.GlassNavigationBarDefaults
import top.yukonga.miuix.kmp.glass.GlassNavigationItem
import com.itos.coui.backdrop.couiBackdrop
import com.itos.coui.backdrop.rememberCouiBackdrop
import io.legado.app.ui.theme.ThemeResolver
import io.legado.app.ui.widget.components.AppScaffold
import io.legado.app.ui.widget.components.FloatingBottomBar
import io.legado.app.ui.widget.components.FloatingBottomBarItem
import io.legado.app.ui.widget.components.GlassDefaults
import io.legado.app.ui.widget.components.LocalTopBarInMotion
import io.legado.app.ui.widget.components.button.series.MediumTonalButton
import io.legado.app.ui.widget.components.coui.CouiFloatingNavigation
import io.legado.app.ui.widget.components.coui.LocalCouiFloatingNavigation
import io.legado.app.ui.widget.components.coui.rememberCouiCapsuleRenderer
import io.legado.app.ui.widget.components.icon.AppIcon
import io.legado.app.ui.widget.components.icon.AppIcons
import io.legado.app.ui.widget.components.menu.AppAction
import io.legado.app.ui.widget.components.menu.AppActionGroup
import io.legado.app.ui.widget.components.menu.AppActionMenu
import io.legado.app.ui.widget.components.navigation.AppNavigationBar
import io.legado.app.ui.widget.components.navigation.AppNavigationBarItem
import io.legado.app.ui.widget.components.navigation.NoOpMutableInteractionSource
import io.legado.app.ui.widget.components.pager.rememberPagerFlingPassThroughConnection
import io.legado.app.ui.widget.components.text.AppText
import io.legado.app.utils.sendToClip
import io.legado.app.utils.startActivityForBook
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel
import top.yukonga.miuix.kmp.basic.FloatingActionButton
import top.yukonga.miuix.kmp.basic.NavigationRailDefaults
import top.yukonga.miuix.kmp.basic.NavigationRailValue
import top.yukonga.miuix.kmp.basic.rememberNavigationRailState
import top.yukonga.miuix.kmp.basic.NavigationRail as MiuixNavigationRail
import top.yukonga.miuix.kmp.basic.NavigationRailItem as MiuixNavigationRailItem

private val MainNavigationTabMinWidth = 76.dp

@OptIn(
    ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class,
    ExperimentalFoundationApi::class, ExperimentalSharedTransitionApi::class
)
@Composable
fun MainScreen(
    mainUiState: MainUiState,
    onIntent: (MainUiIntent) -> Unit,
    effects: kotlinx.coroutines.flow.Flow<MainEffect>,
    useRail: Boolean,
    /** 听书胶囊的形变状态：胶囊要排在悬浮底栏同一行，需要把锚点上报给同一个进度源。 */
    readAloudMorph: ReadAloudMorphState?,
    homePlaybackCapsuleEnabled: Boolean,
    capsuleAnchorPreview: io.legado.app.domain.model.PlaybackCapsuleState?,
    onOpenSettings: () -> Unit,
    onNavigateToChat: () -> Unit,
    onNavigateToSearch: (String?) -> Unit,
    onNavigateToScopedSearch: (String) -> Unit,
    onNavigateToRemoteImport: () -> Unit,
    onNavigateToLocalImport: () -> Unit,
    onNavigateToCache: (Long) -> Unit,
    onNavigateToBookCacheManage: () -> Unit,
    onOpenBookshelfBook: (BookShelfItem, String?) -> Unit,
    onNavigateToBackupSettings: () -> Unit,
    onNavigateToBookInfo: (name: String, author: String, bookUrl: String, origin: String?, coverPath: String?, sharedCoverKey: String?) -> Unit,
    onNavigateToExploreShow: (title: String?, sourceUrl: String, exploreUrl: String?) -> Unit,
    onNavigateToSourceLogin: (type: io.legado.app.ui.login.SourceLoginType, sourceUrl: String) -> Unit,
    onNavigateToBookSourceManage: () -> Unit,
    onNavigateToReplaceRules: () -> Unit,
    onNavigateToBookSourceEdit: (String?) -> Unit,
    onNavigateToRssSourceManage: () -> Unit,
    onNavigateToRssSourceEdit: (String?) -> Unit,
    onNavigateToRssSort: (sourceUrl: String, sortUrl: String?, key: String?) -> Unit,
    onNavigateToRssRead: (
        title: String?,
        origin: String,
        link: String?,
        openUrl: String?,
        startPage: Boolean
    ) -> Unit,
    onNavigateToRssFavorites: () -> Unit,
    onNavigateToRuleSub: () -> Unit,
    onNavigateToReadRecord: () -> Unit,
    onNavigateToReadRecordOverview: () -> Unit,
    onNavigateToHighlightTagRule: () -> Unit,
    onNavigateToDictRule: () -> Unit,
    onNavigateToTxtTocRule: () -> Unit,
    onNavigateToAllBookmark: () -> Unit,
    onNavigateToAbout: () -> Unit,
    onMainDestinationChanged: () -> Unit = {},
    onNavigationRailWidthChanged: (androidx.compose.ui.unit.Dp) -> Unit = {},
    onHomeFullScreenOverlayVisibleChanged: (Boolean) -> Unit = {},
    sharedTransitionScope: SharedTransitionScope? = null,
    animatedVisibilityScope: AnimatedVisibilityScope? = null,
    readerRouteOnTop: Boolean = false,
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val coroutineScope = rememberCoroutineScope()

    LaunchedEffect(effects, context) {
        effects.collectLatest { effect ->
            when (effect) {
                is MainEffect.OpenUrl -> {
                    context.startActivity(
                        Intent(Intent.ACTION_VIEW, effect.url.toUri())
                    )
                }

                is MainEffect.CopyUrl -> context.sendToClip(effect.url)
                is MainEffect.StartActivity -> {
                    context.startActivity(Intent(context, effect.destination).apply {
                        effect.configTag?.let { putExtra("configTag", it) }
                    })
                }

                MainEffect.ExitApp -> (context as? ComponentActivity)?.finish()
                MainEffect.NavigateToReadRecord -> onNavigateToReadRecord()
                MainEffect.NavigateToHighlightTagRule -> onNavigateToHighlightTagRule()
                MainEffect.NavigateToAbout -> onNavigateToAbout()
            }
        }
    }

    val customSecondaryColor = if (LegadoTheme.isDark) {
        mainUiState.secondaryThemeColorNight.takeIf { it != 0 }
            ?: mainUiState.secondaryThemeColor
    } else {
        mainUiState.secondaryThemeColor
    }
    val floatingBarSurfaceColor = if (mainUiState.deepPersonalizationActive && customSecondaryColor != 0) {
        Color(customSecondaryColor)
    } else {
        LegadoTheme.colorScheme.surface
    }
    val destinations = mainUiState.destinations

    val initialPage = remember(destinations, mainUiState.defaultHomePage) {
        val index = destinations.indexOfFirst {
            it.route == mainUiState.defaultHomePage
        }
        if (index != -1) index else 0
    }
    val pagerState = rememberPagerState(initialPage = initialPage) { destinations.size }
    val inPaneSplit = LocalMainPaneSplit.current
    val paneWidthAnimating = LocalMainPaneWidthAnimating.current
    val snapPage = inPaneSplit || paneWidthAnimating
    val currentOnMainDestinationChanged by rememberUpdatedState(onMainDestinationChanged)
    val mainPagerBottomBarState = remember { MainPagerBottomBarState() }
    LaunchedEffect(pagerState, inPaneSplit) {
        if (inPaneSplit && pagerState.isScrollInProgress) {
            pagerState.scrollToPage(pagerState.targetPage)
        }
        snapshotFlow { pagerState.settledPage }.drop(1).collect {
            if (inPaneSplit) currentOnMainDestinationChanged()
            mainPagerBottomBarState.reveal()
        }
    }
    val pagerNestedScrollConnection = rememberPagerFlingPassThroughConnection(
        state = pagerState,
        orientation = Orientation.Horizontal,
    )
    // 只旁听页面滚动的纵向位移，仍把事件原样交给 pager 自己的 fling 连接。
    val bottomBarScrollConnection = remember(pagerNestedScrollConnection, mainPagerBottomBarState) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                mainPagerBottomBarState.onScroll(available.y)
                return pagerNestedScrollConnection.onPreScroll(available, source)
            }

            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource,
            ): Offset {
                mainPagerBottomBarState.onScroll(available.y)
                return pagerNestedScrollConnection.onPostScroll(consumed, available, source)
            }

            override suspend fun onPreFling(available: Velocity): Velocity =
                pagerNestedScrollConnection.onPreFling(available)

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity =
                pagerNestedScrollConnection.onPostFling(consumed, available)
        }
    }
    var bookshelfScrollToTopRequest by remember { mutableLongStateOf(0L) }
    fun requestBookshelfScrollToTop() {
        bookshelfScrollToTopRequest++
    }

    fun handleMainDestinationClick(index: Int, destination: MainDestination) {
        // 平板双栏时，左侧主页标签就是退出右侧子页（搜索等）的入口；
        // 重复点击当前标签也必须能退出搜索，而不是只在切换标签时生效。
        val current = pagerState.currentPage == index && pagerState.targetPage == index &&
                pagerState.currentPageOffsetFraction == 0f
        if (snapPage && !current) pagerState.requestScrollToPage(index)
        if (inPaneSplit) currentOnMainDestinationChanged()
        if (current && destination == MainDestination.Bookshelf) {
            requestBookshelfScrollToTop()
        } else if (!snapPage && !current) {
            coroutineScope.launch { pagerState.animateScrollToPage(index) }
        }
    }
    LaunchedEffect(destinations) {
        if (destinations.isNotEmpty() && pagerState.currentPage !in destinations.indices) {
            pagerState.scrollToPage(destinations.lastIndex)
        }
    }
    val labelVisibilityMode = mainUiState.labelVisibilityMode
    val isUnlabeled = labelVisibilityMode == "unlabeled"
    val engine = LegadoTheme.composeEngine
    val isCoui = engine == ComposeEngine.Coui
    // 横划顶栏只在 Oxygen 引擎下接管：它取 OxygenX 的配色、排版与收拢动画。
    val usePagerTopBar = engine == ComposeEngine.Oxygen && mainUiState.usePagerTopBar
    val showMainBottomNavigation = mainUiState.showBottomView && !usePagerTopBar
    val shelfShellOverlay = Modifier.shelfShellSharedTransitionOverlay(
        sharedTransitionScope = sharedTransitionScope,
        animatedVisibilityScope = animatedVisibilityScope,
        readerRouteOnTop = readerRouteOnTop,
    )
    val mainBarOverlay = if (
        usePagerTopBar || destinations.getOrNull(pagerState.currentPage) == MainDestination.Bookshelf
    ) {
        shelfShellOverlay
    } else {
        Modifier
    }
    val mainPagerTopBarHost = remember { MainPagerTopBarHost() }
    val mainPagerTopBarAppBarState = rememberMainPagerTopBarAppBarState(usePagerTopBar)
    // 横划顶栏隐藏底栏后内容要自己延伸到导航栏后面，底部的可滚动留白由各页补。
    val navigationBarsBottom = WindowInsets.navigationBars
        .asPaddingValues()
        .calculateBottomPadding()
    val useFloatingBottomBar =
        shouldUseHomePlaybackCapsule(
            onMainRoute = true, showBottomView = showMainBottomNavigation,
            useFloatingBottomBar = ThemeResolver.useFloatingBottomBar(engine, mainUiState.useFloatingBottomBar),
            useRail = useRail,
        )
    val useLiquidGlass = useFloatingBottomBar && engine != ComposeEngine.Oxygen &&
            mainUiState.useFloatingBottomBarLiquidGlass &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
    var floatingFooterHeight by remember { mutableStateOf(0.dp) }
    val alwaysShowLabel = labelVisibilityMode == "labeled"
    val showLabel = !isUnlabeled
    val isMochi = engine == ComposeEngine.Mochi
    val themeSettings = LocalAppUiConfiguration.current.theme
    val isEInkTheme = themeSettings.isEInkAppTheme
    val useMiuixGlassNavigation = engine == ComposeEngine.Miuix && useLiquidGlass &&
        themeSettings.useHyperOs4Components
    val mochiPageBackdrop = if (isMochi && useLiquidGlass) rememberMochiBackdrop(LegadoTheme.colorScheme.background) else null
    val pageBackground = LegadoTheme.colorScheme.background
    val couiNavigation = if (isCoui && useLiquidGlass &&
        pageBackground.alpha == 1f && ThemeResolver.isCouiSupported()
    ) {
        val renderer = rememberCouiCapsuleRenderer()
        if (renderer != null) {
            val pageBackdrop = rememberCouiBackdrop {
                drawRect(pageBackground)
                drawContent()
            }
            remember(pageBackdrop, renderer) { CouiFloatingNavigation(pageBackdrop, renderer) }
        } else null
    } else null
    val miuixPageBackdrop = if (engine == ComposeEngine.Miuix && useLiquidGlass) {
        rememberMiuixLayerBackdrop(backgroundColor = floatingBarSurfaceColor)
    } else null
    val floatingBarBackdrop = if (engine == ComposeEngine.Material && useLiquidGlass) {
        rememberLayerBackdrop {
            drawRect(floatingBarSurfaceColor)
            drawContent()
        }
    } else null
    val mochiTabs = if (isMochi) destinations.map { destination ->
        val label = stringResource(destination.labelId)
        val iconPath = mainUiState.customIconPath(destination)
        val selectedPath = mainUiState.selectedCustomIconPath(destination).ifEmpty { iconPath }
        MochiTabItem(
            label = label,
            selectedIcon = { tint -> ProvideAppContentColor(tint) {
                NavigationIcon(destination, true, selectedPath, tint = tint)
            } },
            icon = { tint -> ProvideAppContentColor(tint) {
                NavigationIcon(destination, false, iconPath, tint = tint)
            } },
        )
    }.toImmutableList() else persistentListOf()
    val onMochiTabSelect: (Int) -> Unit = { index ->
        destinations.getOrNull(index)?.let { handleMainDestinationClick(index, it) }
    }

    val navState = rememberWideNavigationRailState(
        initialValue = if (mainUiState.navExtended)
            WideNavigationRailValue.Expanded
        else
            WideNavigationRailValue.Collapsed
    )
    var homeFullScreenOverlayVisible by remember { mutableStateOf(false) }
    val currentOnHomeOverlayChanged by rememberUpdatedState(onHomeFullScreenOverlayVisibleChanged)
    LaunchedEffect(destinations) {
        if (MainDestination.Home !in destinations) {
            homeFullScreenOverlayVisible = false
        }
    }
    LaunchedEffect(homeFullScreenOverlayVisible) {
        currentOnHomeOverlayChanged(homeFullScreenOverlayVisible)
    }

    // 平板模式（侧栏）下在主壳统一避让顶部系统栏，再消费掉顶部 inset，避免
    // 各页面顶栏按各自引擎处理 inset 时出现重复留白或个别引擎漏掉状态栏的情况。
    // 双栏左窗格本身已经按顶部系统栏下移且消费了 inset，不需要再叠加一次。
    // 单栏恢复时直接读取原始系统栏高度而不是依赖可被父布局消费的 Padding：退出搜索后
    // 主页可能复用双栏时的布局节点，残留的 inset 消费会让顶栏跳回状态栏下方与图标重叠。
    val tabletTopStatusBarGuard = if (useRail && !homeFullScreenOverlayVisible && !inPaneSplit) {
        val topInset = with(density) {
            mainAdaptiveInsets.getTop(this).coerceAtLeast(0).toDp()
        }
        Modifier
            .padding(top = topInset)
            .consumeWindowInsets(mainAdaptiveInsets.only(WindowInsetsSides.Top))
    } else if (useRail && !homeFullScreenOverlayVisible) {
        Modifier.windowInsetsPadding(mainAdaptiveInsets.only(WindowInsetsSides.Top))
    } else {
        Modifier
    }
    Row(
        modifier = Modifier
            .fillMaxSize()
            .then(tabletTopStatusBarGuard)
            .windowInsetsPadding(mainAdaptiveInsets.only(WindowInsetsSides.Horizontal))
    ) {
        if (useRail && showMainBottomNavigation && !homeFullScreenOverlayVisible) {
            if (LegadoTheme.composeEngine == ComposeEngine.Miuix) {
                val miuixNavState = rememberNavigationRailState(
                    initialValue = if (mainUiState.navExtended) {
                        NavigationRailValue.Expanded
                    } else {
                        NavigationRailValue.Collapsed
                    }
                )
                LaunchedEffect(miuixNavState.currentValue) {
                    onIntent(MainUiIntent.SetNavigationRailExpanded(miuixNavState.isExpanded))
                }
                MiuixNavigationRail(
                    modifier = Modifier.onSizeChanged {
                        onNavigationRailWidthChanged(with(density) { it.width.toDp() })
                    },
                    state = miuixNavState,
                    header = {
                        FloatingActionButton(
                            modifier = Modifier
                                .align(Alignment.Start)
                                .padding(start = NavigationRailDefaults.ExpandedItemHorizontalMargin)
                                .then(
                                    if (isEInkTheme) {
                                        Modifier.border(
                                            width = 1.5.dp,
                                            color = LegadoTheme.colorScheme.onSurface,
                                            shape = CircleShape,
                                        )
                                    } else Modifier
                                ),
                            containerColor = if (isEInkTheme) {
                                LegadoTheme.colorScheme.surface
                            } else {
                                LegadoTheme.colorScheme.primary
                            },
                            onClick = { onNavigateToSearch(null) },
                        ) {
                            AppIcon(
                                Icons.Default.Search,
                                contentDescription = null,
                                tint = if (isEInkTheme) LegadoTheme.colorScheme.onSurface else Color.White
                            )
                        }
                    }
                ) {
                    destinations.forEachIndexed { index, destination ->
                        val selected = pagerState.targetPage == index
                        var showGroupMenu by remember { mutableStateOf(false) }
                        val haptic = LocalHapticFeedback.current
                        val destinationLabel = stringResource(destination.labelId)
                        Box {
                            // 标签文本由 MiuixNavigationRailItem 自行渲染并随合并语义读出；
                            // 这里再写 contentDescription 会让 TalkBack 把同一名称念两遍。
                            MiuixNavigationRailItem(
                                modifier = Modifier.semantics(mergeDescendants = true) {}
                                    .then(
                                        if (destination == MainDestination.Bookshelf) {
                                            Modifier.combinedClickable(
                                                interactionSource = remember { MutableInteractionSource() },
                                                indication = null,
                                                onClick = {
                                                    handleMainDestinationClick(
                                                        index,
                                                        destination
                                                    )
                                                },
                                                onLongClick = {
                                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                    showGroupMenu = true
                                                }
                                            )
                                        } else Modifier
                                    ),
                                selected = selected,
                                onClick = { handleMainDestinationClick(index, destination) },
                                icon = AppIcons.mainDestination(destination, selected),
                                label = destinationLabel,
                            )
                            if (destination == MainDestination.Bookshelf && showGroupMenu) {
                                BookshelfRailGroupMenuRoute(
                                    scope = coroutineScope,
                                    modifier = Modifier.matchParentSize(),
                                    onDismissRequest = { showGroupMenu = false },
                                    onBeforeSelectGroup = {
                                        if (pagerState.currentPage != index) {
                                            pagerState.scrollToPage(index)
                                        }
                                    }
                                )
                            }
                        }
                    }
                }
            } else WideNavigationRail(
                modifier = Modifier.onSizeChanged {
                    onNavigationRailWidthChanged(with(density) { it.width.toDp() })
                },
                state = navState,
                header = {
                    val expanded = navState.targetValue == WideNavigationRailValue.Expanded

                    Column {
                        MediumTonalButton(
                            modifier = Modifier.padding(start = 24.dp),
                            onClick = {
                                coroutineScope.launch {
                                    val targetExpanded = !expanded
                                    if (targetExpanded) navState.expand()
                                    else navState.collapse()
                                    onIntent(MainUiIntent.SetNavigationRailExpanded(targetExpanded))
                                }
                            },
                            icon = if (expanded) {
                                Icons.AutoMirrored.Filled.MenuOpen
                            } else {
                                Icons.Default.Menu
                            },
                            contentDescription = stringResource(
                                if (expanded) R.string.collapse else R.string.expand
                            ),
                        )

                        Spacer(modifier = Modifier.height(8.dp))

                        ExtendedFloatingActionButton(
                            modifier = Modifier
                                .padding(start = 20.dp)
                                .then(
                                    if (isEInkTheme) {
                                        Modifier.border(
                                            width = 1.5.dp,
                                            color = LegadoTheme.colorScheme.onSurface,
                                            shape = FloatingActionButtonDefaults.extendedFabShape,
                                        )
                                    } else Modifier
                                ),
                            onClick = { onNavigateToSearch(null) },
                            expanded = expanded,
                            containerColor = if (isEInkTheme) {
                                LegadoTheme.colorScheme.surface
                            } else {
                                FloatingActionButtonDefaults.containerColor
                            },
                            contentColor = if (isEInkTheme) {
                                LegadoTheme.colorScheme.onSurface
                            } else {
                                contentColorFor(FloatingActionButtonDefaults.containerColor)
                            },
                            elevation = if (isEInkTheme) {
                                FloatingActionButtonDefaults.elevation(
                                    defaultElevation = 0.dp,
                                    pressedElevation = 0.dp,
                                    focusedElevation = 0.dp,
                                    hoveredElevation = 0.dp,
                                )
                            } else {
                                FloatingActionButtonDefaults.elevation()
                            },
                            icon = {
                                AppIcon(
                                    Icons.Default.Search,
                                    contentDescription = null,
                                    tint = if (isEInkTheme) {
                                        LegadoTheme.colorScheme.onSurface
                                    } else {
                                        Color.Unspecified
                                    },
                                )
                            },
                            text = { AppText(stringResource(R.string.search)) }
                        )
                    }
                }
            ) {
                destinations.forEachIndexed { index, destination ->
                    val selected = pagerState.targetPage == index
                    var showGroupMenu by remember { mutableStateOf(false) }
                    val haptic = LocalHapticFeedback.current
                    val destinationLabel = stringResource(destination.labelId)
                    val railExpanded = navState.targetValue == WideNavigationRailValue.Expanded
                    val eInkOutlineColor = LegadoTheme.colorScheme.onSurface

                    // 同 Miuix rail：标签文本已由 label 槽渲染，重复描述会被朗读两遍。
                    WideNavigationRailItem(
                        modifier = Modifier
                            .semantics(mergeDescendants = true) {}
                            .eInkExpandedRailIndicatorOutline(
                                enabled = isEInkTheme && selected && railExpanded,
                                outlineColor = eInkOutlineColor,
                            ),
                        railExpanded = railExpanded,
                        selected = selected,
                        interactionSource = if (LocalAppUiConfiguration.current.appShell.eInkGlobalMode) {
                            NoOpMutableInteractionSource
                        } else {
                            null
                        },
                        colors = if (isEInkTheme) {
                            WideNavigationRailItemDefaults.colors(
                                selectedIndicatorColor = Color.Transparent,
                                selectedIconColor = eInkOutlineColor,
                                selectedTextColorTopIconPosition = eInkOutlineColor,
                                selectedTextColorStartIconPosition = eInkOutlineColor,
                                unselectedIconColor = eInkOutlineColor,
                                unselectedTextColor = eInkOutlineColor,
                            )
                        } else {
                            WideNavigationRailItemDefaults.colors()
                        },
                        onClick = {
                            handleMainDestinationClick(index, destination)
                        },
                        icon = {
                            EInkRailCollapsedIconIndicator(
                                showOutline = isEInkTheme && selected && !railExpanded,
                                outlineColor = eInkOutlineColor,
                            ) {
                                NavigationIcon(
                                    destination = destination,
                                    selected = selected,
                                    customIconPath = mainUiState.customIconPath(destination),
                                    modifier = if (destination == MainDestination.Bookshelf) {
                                        Modifier.combinedClickable(
                                            interactionSource = remember { MutableInteractionSource() },
                                            indication = null,
                                            onClick = {
                                                handleMainDestinationClick(index, destination)
                                            },
                                            onLongClick = {
                                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                showGroupMenu = true
                                            }
                                        )
                                    } else Modifier
                                )

                                if (destination == MainDestination.Bookshelf && showGroupMenu) {
                                    BookshelfRailGroupMenuRoute(
                                        scope = coroutineScope,
                                        modifier = Modifier.matchParentSize(),
                                        onDismissRequest = { showGroupMenu = false },
                                        onBeforeSelectGroup = {
                                            if (pagerState.currentPage != index) {
                                                pagerState.scrollToPage(index)
                                            }
                                        }
                                    )
                                }
                            }
                        },
                        label = if (labelVisibilityMode != "unlabeled") {
                            { AppText(stringResource(destination.labelId)) }
                        } else null
                    )
                }
            }
        }

        AppScaffold(
            modifier = if (mainPagerTopBarAppBarState != null) {
                Modifier
                    .weight(1f)
                    .nestedScroll(mainPagerTopBarAppBarState.nestedScrollConnection)
            } else {
                Modifier.weight(1f)
            },
            topBar = {
                if (usePagerTopBar && !homeFullScreenOverlayVisible) {
                    MainPagerTopBar(
                        pagerState = pagerState,
                        titles = destinations.map { stringResource(it.labelId) }.toImmutableList(),
                        host = mainPagerTopBarHost,
                        appBarState = mainPagerTopBarAppBarState,
                        modifier = mainBarOverlay,
                    )
                }
            },
            bottomBar = if (!useRail && showMainBottomNavigation && !useFloatingBottomBar && !homeFullScreenOverlayVisible) {
                {
                    if (isMochi) AppMochiNavigationBar(
                        mochiTabs, pagerState.targetPage, onMochiTabSelect,
                        modifier = mainBarOverlay,
                        showLabel = showLabel, alwaysShowLabel = alwaysShowLabel,
                    ) else {
                        AppNavigationBar(
                            modifier = mainBarOverlay,
                            showLabel = showLabel,
                            alwaysShowLabel = alwaysShowLabel
                        ) {
                            destinations.forEachIndexed { index, destination ->
                                val selected = pagerState.targetPage == index
                                val customIconPath = mainUiState.customIconPath(destination)
                                val selectedCustomIconPath =
                                    mainUiState.selectedCustomIconPath(destination)
                                val destinationLabel = stringResource(destination.labelId)
                                // 标签可见时交给合并的文本节点朗读；只有标签被隐藏
                                // （unlabeled / 未选中不带标签）时才用 contentDescription 兜底，
                                // 否则 TalkBack 会把同一名称念两遍。
                                val labelShown = labelVisibilityMode != "unlabeled" &&
                                        showLabel && (alwaysShowLabel || selected)
                                AppNavigationBarItem(
                                    modifier = Modifier.semantics(mergeDescendants = true) {
                                        role = Role.Tab
                                        this.selected = selected
                                        if (!labelShown) contentDescription = destinationLabel
                                    },
                                    selected = selected,
                                    onClick = {
                                        handleMainDestinationClick(index, destination)
                                    },
                                    labelString = stringResource(destination.labelId),
                                    iconVector = AppIcons.mainDestination(destination, selected),
                                    m3Icon = {
                                        NavigationIcon(
                                            destination = destination,
                                            selected = selected,
                                            customIconPath = if (selected) {
                                                selectedCustomIconPath.ifEmpty { customIconPath }
                                            } else customIconPath,
                                        )
                                    },
                                    m3IndicatorColor = GlassDefaults.glassColor(
                                        noBlurColor = LegadoTheme.colorScheme.secondaryContainer,
                                        blurAlpha = GlassDefaults.ThickBlurAlpha
                                    ),
                                    m3ShowLabel = showLabel,
                                    m3AlwaysShowLabel = alwaysShowLabel,
                                    useCustomIcon =
                                        customIconPath.isNotEmpty() || selectedCustomIconPath.isNotEmpty(),
                                )
                            }
                        }
                    }
                }
            } else null,
            // Floating content draws to the window edge; only scrollable content's end padding
            // reserves the measured overlay (including the system inset it actually handles).
            contentWindowInsets =
                if (useFloatingBottomBar || usePagerTopBar) WindowInsets(0)
                else mainAdaptiveInsets.only(WindowInsetsSides.Bottom)
        ) { padding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .consumeWindowInsets(padding)
            ) {
                Box(
                    modifier = Modifier.mochiBackdropSource(mochiPageBackdrop).then(
                        when {
                            floatingBarBackdrop != null -> Modifier.layerBackdrop(floatingBarBackdrop)
                            miuixPageBackdrop != null -> Modifier.miuixLayerBackdrop(miuixPageBackdrop)
                            couiNavigation != null -> Modifier.couiBackdrop(couiNavigation.backdrop)
                            else -> Modifier
                        },
                    ),
                ) {
                    HorizontalPager(
                        state = pagerState,
                        pageNestedScrollConnection = bottomBarScrollConnection,
                        modifier = Modifier
                            .fillMaxSize()
                            .then(
                                with(sharedTransitionScope) {
                                    if (this != null) Modifier.skipToLookaheadSize() else Modifier
                                }
                            ),
                        userScrollEnabled = !homeFullScreenOverlayVisible,
                        beyondViewportPageCount = 4,
                    ) { page ->
                        val destination = destinations.getOrNull(page) ?: return@HorizontalPager
                        // 保留 Pager 的完整布局和已访问页。横划顶栏需要预先注册所有页的槽位。
                        var mounted by remember(destination) { mutableStateOf(false) }
                        if (!mounted) {
                            val entering by remember(pagerState, page) {
                                derivedStateOf {
                                    page == pagerState.targetPage ||
                                        kotlin.math.abs(pagerState.currentPage - page + pagerState.currentPageOffsetFraction) < 1f
                                }
                            }
                            if (!usePagerTopBar && !entering) {
                                Spacer(Modifier.fillMaxSize())
                                return@HorizontalPager
                            }
                            SideEffect { mounted = true }
                        }
                        val pageLifecycleOwner = rememberMainPageLifecycleOwner(
                            isActive = page == pagerState.currentPage
                        )
                        CompositionLocalProvider(
                            LocalLifecycleOwner provides pageLifecycleOwner,
                            LocalBottomOverlayPadding provides when {
                                useFloatingBottomBar && !homeFullScreenOverlayVisible -> floatingFooterHeight + 12.dp
                                // 内容已铺到导航栏下，列表至少要让出导航栏高度。
                                usePagerTopBar -> navigationBarsBottom
                                else -> 0.dp
                            },
                            LocalMainPageIndex provides page,
                            LocalTopBarInMotion provides (paneWidthAnimating || pagerState.isScrollInProgress),
                            LocalMainPagerTopBarHost provides
                                if (usePagerTopBar) mainPagerTopBarHost else null,
                            LocalMainPagerBottomBarState provides
                                if (usePagerTopBar) mainPagerBottomBarState else null,
                        ) {
                            when (destination) {
                            MainDestination.Home -> HomeRouteScreen(
                                onOpenBook = { book ->
                                    context.startActivityForBook(book)
                                },
                                onNavigateToBookInfo = { name, author, bookUrl, origin, coverPath, sharedCoverKey ->
                                    onNavigateToBookInfo(
                                        name ?: "",
                                        author ?: "",
                                        bookUrl,
                                        origin,
                                        coverPath,
                                        sharedCoverKey,
                                    )
                                },
                                onOpenExploreShow = onNavigateToExploreShow,
                                onOpenBackupSettings = onNavigateToBackupSettings,
                                onNavigateToReadRecord = onNavigateToReadRecord,
                                onNavigateToReadRecordOverview = onNavigateToReadRecordOverview,
                                onFullScreenOverlayVisibleChange = { homeFullScreenOverlayVisible = it },
                                sharedTransitionScope = sharedTransitionScope,
                                animatedVisibilityScope = animatedVisibilityScope,
                            )

                            MainDestination.Bookshelf -> BookshelfRouteScreen(
                                scrollToTopRequest = bookshelfScrollToTopRequest,
                                onScrollToTopRequestHandled = { handledRequest ->
                                    if (bookshelfScrollToTopRequest == handledRequest) {
                                        bookshelfScrollToTopRequest = 0L
                                    }
                                },
                                onBookClick = { book, sharedCoverKey ->
                                    onOpenBookshelfBook(book, sharedCoverKey)
                                },
                                onBookLongClick = { book, sharedCoverKey ->
                                    onNavigateToBookInfo(
                                        book.name,
                                        book.author,
                                        book.bookUrl,
                                        book.origin,
                                        book.getDisplayCover(),
                                        sharedCoverKey
                                    )
                                },
                                onNavigateToSearch = { query -> onNavigateToSearch(query) },
                                onNavigateToRemoteImport = onNavigateToRemoteImport,
                                onNavigateToLocalImport = onNavigateToLocalImport,
                                onNavigateToCache = onNavigateToCache,
                                onNavigateToSettings = onOpenSettings,
                                sharedTransitionScope = sharedTransitionScope,
                                animatedVisibilityScope = animatedVisibilityScope,
                                readerRouteOnTop = readerRouteOnTop,
                            )

                                MainDestination.Explore -> ExploreMainRoute(
                                onOpenExploreShow = onNavigateToExploreShow,
                                    onBookClick = { book, sharedCoverKey ->
                                        onNavigateToBookInfo(
                                            book.name,
                                            book.author,
                                            book.bookUrl,
                                            book.origin,
                                            book.coverUrl,
                                            sharedCoverKey,
                                        )
                                    },
                                onOpenLogin = { sourceUrl ->
                                    onNavigateToSourceLogin(
                                        io.legado.app.ui.login.SourceLoginType.BookSource,
                                        sourceUrl,
                                    )
                                },
                                onOpenEdit = onNavigateToBookSourceEdit,
                                onOpenSearch = onNavigateToScopedSearch,
                            )
                            MainDestination.Rss -> RssRouteScreen(
                                onOpenSort = { sourceUrl, sortUrl, key ->
                                    onNavigateToRssSort(sourceUrl, sortUrl, key)
                                },
                                onOpenRead = { title, origin, link, openUrl, startPage ->
                                    onNavigateToRssRead(title, origin, link, openUrl, startPage)
                                },
                                onOpenFavorites = onNavigateToRssFavorites,
                                onOpenRuleSub = onNavigateToRuleSub,
                                onOpenLogin = { sourceUrl ->
                                    onNavigateToSourceLogin(
                                        io.legado.app.ui.login.SourceLoginType.RssSource,
                                        sourceUrl,
                                    )
                                },
                                onOpenSourceEdit = onNavigateToRssSourceEdit,
                                onOpenSourceManage = onNavigateToRssSourceManage,
                            )
                            MainDestination.My -> MyRouteScreen(
                                onOpenSettings = onOpenSettings,
                                onNavigateToChat = onNavigateToChat,
                                onNavigate = { event ->
                                    when (event) {
                                        PrefClickEvent.OpenBookCacheManage -> onNavigateToBookCacheManage()
                                        PrefClickEvent.OpenBookSourceManage -> onNavigateToBookSourceManage()
                                        PrefClickEvent.OpenReplaceRules -> onNavigateToReplaceRules()
                                        PrefClickEvent.OpenReadRecord -> onNavigateToReadRecord()
                                        PrefClickEvent.OpenDictRule -> onNavigateToDictRule()
                                        PrefClickEvent.OpenTxtTocRule -> onNavigateToTxtTocRule()
                                        PrefClickEvent.OpenAllBookmark -> onNavigateToAllBookmark()
                                        else -> onIntent(MainUiIntent.HandlePreferenceClick(event))
                                    }
                                }
                            )
                        }
                        }
                    }
                }

                if (useFloatingBottomBar && !homeFullScreenOverlayVisible) {
                    var readAloudCapsuleShown by remember { mutableStateOf(false) }
                    var playbackControlsExpanded by rememberSaveable { mutableStateOf(false) }
                    val expansion by animateFloatAsState(
                        targetValue = if (playbackControlsExpanded && readAloudCapsuleShown) 1f else 0f,
                        animationSpec = spring(
                            dampingRatio = 1f,
                            stiffness = 260f,
                            visibilityThreshold = 0.0001f
                        ),
                        label = "homePlaybackControls",
                    )
                    CompositionLocalProvider(
                        LocalMochiBackdrop provides mochiPageBackdrop,
                        LocalMiuixBarBackdrop provides miuixPageBackdrop,
                        LocalCouiFloatingNavigation provides couiNavigation,
                    ) {
                        FloatingNavigationContainer(
                            modifier = Modifier.align(Alignment.BottomCenter).then(mainBarOverlay),
                            onHeightChanged = { floatingFooterHeight = it },
                        ) {
                            val gap = ReadAloudBarCapsuleEndPadding
                            val capsuleReserve by animateDpAsState(
                                targetValue = if (readAloudCapsuleShown) ReadAloudBarCapsuleSize + gap else 0.dp,
                                // 入场前立即留出空间；退场后逐步归还，避免停播时导航宽度跳变。
                                animationSpec = if (readAloudCapsuleShown) snap() else spring(
                                    dampingRatio = 1f,
                                    stiffness = 260f
                                ),
                                label = "homePlaybackReserve",
                            )
                            val navigationAvailableWidth =
                                (maxWidth - capsuleReserve).coerceAtLeast(0.dp)
                            // 保留原导航项的自然宽度和居中位置，不把没有胶囊的底栏拉满。
                            val normalNavigationWidth = (if (isCoui) {
                                78.dp * destinations.size + 16.dp
                            } else {
                                MainNavigationTabMinWidth * destinations.size + 8.dp
                            }).coerceAtMost(navigationAvailableWidth)
                            val navigationStartInset =
                                (navigationAvailableWidth - normalNavigationWidth) / 2
                            val expandedCapsuleWidth = (maxWidth - ReadAloudBarCapsuleSize - gap)
                                .coerceAtLeast(ReadAloudBarCapsuleSize)
                            val capsuleWidth = ReadAloudBarCapsuleSize +
                                    (expandedCapsuleWidth - ReadAloudBarCapsuleSize) * expansion
                            val navigationWidth = normalNavigationWidth +
                                    (ReadAloudBarCapsuleSize.coerceAtMost(maxWidth) - normalNavigationWidth) * expansion
                            val hasCustomIcons = destinations.any { destination ->
                                mainUiState.customIconPath(destination).isNotEmpty() ||
                                    mainUiState.selectedCustomIconPath(destination).isNotEmpty()
                            }
                            if (isMochi && !playbackControlsExpanded && expansion <= 0f) {
                                AppMochiNavigationBar(
                                    mochiTabs, pagerState.targetPage, onMochiTabSelect,
                                    Modifier.align(Alignment.BottomStart)
                                        .offset(x = navigationStartInset).width(navigationWidth),
                                    showLabel = showLabel, alwaysShowLabel = alwaysShowLabel,
                                    floating = true, glass = useLiquidGlass,
                                )
                            } else if (useMiuixGlassNavigation && !hasCustomIcons &&
                                !playbackControlsExpanded && expansion <= 0f
                            ) {
                                val selectedIndex = pagerState.targetPage
                                GlassNavigationBar(
                                    items = destinations.mapIndexed { index, destination ->
                                        val label = stringResource(destination.labelId)
                                        val selected = selectedIndex == index
                                        GlassNavigationItem(
                                            icon = AppIcons.mainDestination(destination, selected),
                                            label = label.takeIf { showLabel && (alwaysShowLabel || selected) },
                                            contentDescription = label,
                                        )
                                    },
                                    selectedIndex = selectedIndex,
                                    onSelect = { index ->
                                        destinations.getOrNull(index)?.let { handleMainDestinationClick(index, it) }
                                    },
                                    backdrop = miuixPageBackdrop,
                                    modifier = Modifier.align(Alignment.BottomStart)
                                        .offset(x = navigationStartInset).width(navigationWidth),
                                    defaultWindowInsetsPadding = false,
                                    height = 64.dp,
                                    alpha = themeSettings.bottomBarBlurAlpha.coerceIn(0, 100) / 100f,
                                    material = GlassNavigationBarDefaults.material().copy(
                                        blurRadius = themeSettings.bottomBarBlurRadius.coerceAtLeast(0).dp,
                                    ),
                                    selectedColor = LegadoTheme.colorScheme.primary,
                                )
                            } else FloatingBottomBar(
                                modifier = Modifier
                                    .align(Alignment.BottomStart)
                                    .offset {
                                        IntOffset(
                                            x = (navigationStartInset * (1f - expansion)).roundToPx(),
                                            y = if (isCoui && readAloudCapsuleShown) {
                                                (-4.dp * (1f - expansion)).roundToPx()
                                            } else 0,
                                        )
                                    }
                                    .width(navigationWidth),
                                compactProgress = expansion,
                                expandedWidth = normalNavigationWidth,
                                onRestoreNavigation = { playbackControlsExpanded = false },
                                selectedIndex = { pagerState.targetPage },
                                onSelected = { index ->
                                    destinations.getOrNull(index)?.let { destination ->
                                        handleMainDestinationClick(index, destination)
                                    }
                                },
                                onReselected = { index ->
                                    destinations.getOrNull(index)?.let { destination ->
                                        handleMainDestinationClick(index, destination)
                                    }
                                },
                                backdrop = floatingBarBackdrop,
                                tabsCount = destinations.size,
                                isBlurEnabled = useLiquidGlass,
                                hasCustomIcons = hasCustomIcons,
                            ) {
                                destinations.forEachIndexed { index, destination ->
                                    val selected = pagerState.targetPage == index
                                    val customIconPath = mainUiState.customIconPath(destination)
                                    val selectedCustomIconPath =
                                        mainUiState.selectedCustomIconPath(destination)
                                    val destinationLabel = stringResource(destination.labelId)
                                    val tint = if (isCoui) {
                                        (if (LegadoTheme.isDark) Color.White else Color.Black)
                                            .copy(alpha = if (selected) 230f / 255f else 184f / 255f)
                                    } else Color.Unspecified
                                    FloatingBottomBarItem(
                                        enabled = !playbackControlsExpanded && expansion <= 0.05f,
                                        selected = selected,
                                        onClick = {
                                            handleMainDestinationClick(index, destination)
                                        },
                                        modifier = Modifier
                                            .defaultMinSize(
                                                minWidth = if (isCoui) 48.dp else MainNavigationTabMinWidth
                                            )
                                            .semantics(mergeDescendants = true) {
                                                contentDescription = destinationLabel
                                            }
                                    ) {
                                        NavigationIcon(
                                            destination = destination,
                                            customIconPath = if (selected) {
                                                selectedCustomIconPath.ifEmpty { customIconPath }
                                            } else customIconPath,
                                            selected = selected,
                                            tint = tint,
                                            useCouiIcons = isCoui,
                                        )
                                        if (
                                            showLabel && (alwaysShowLabel || selected)
                                        ) {
                                            AppText(
                                                text = destinationLabel,
                                                color = tint,
                                                style = if (isCoui) LegadoTheme.typography.labelSmall.copy(
                                                    fontSize = 10.sp,
                                                    lineHeight = 12.sp,
                                                    fontWeight = FontWeight.Medium,
                                                ) else LegadoTheme.typography.labelSmall,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                            }
                            // 打开听书播放页：与阅读器共用同一条全局请求通道。
                            ReadAloudBarCapsuleSlot(
                                enabled = homePlaybackCapsuleEnabled,
                                onOpenPlayer = { ReadAloudPlayerOverlayBus.request(it) },
                                morph = readAloudMorph,
                                anchorPreview = capsuleAnchorPreview,
                                // 与悬浮底栏共用同一份 backdrop，液态玻璃开关一致。
                                backdrop = floatingBarBackdrop,
                                isBlurEnabled = useLiquidGlass,
                                controlsExpanded = playbackControlsExpanded,
                                expansion = expansion,
                                width = capsuleWidth,
                                expandedWidth = expandedCapsuleWidth,
                                onControlsExpandedChange = { playbackControlsExpanded = it },
                                onOccupiedWidthChanged = { readAloudCapsuleShown = it > 0 },
                                modifier = Modifier.align(Alignment.BottomEnd),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun rememberMainPageLifecycleOwner(isActive: Boolean): LifecycleOwner {
    val parentLifecycle = LocalLifecycleOwner.current.lifecycle
    val currentActive by rememberUpdatedState(isActive)
    val owner = remember(parentLifecycle) { MainPageLifecycleOwner() }

    DisposableEffect(parentLifecycle) {
        val observer = LifecycleEventObserver { _, _ ->
            owner.update(parentLifecycle.currentState, currentActive)
        }
        parentLifecycle.addObserver(observer)
        owner.update(parentLifecycle.currentState, currentActive)
        onDispose {
            parentLifecycle.removeObserver(observer)
            owner.destroy()
        }
    }

    LaunchedEffect(isActive, parentLifecycle) {
        owner.update(parentLifecycle.currentState, isActive)
    }

    return owner
}

private class MainPageLifecycleOwner : LifecycleOwner {

    private val registry = LifecycleRegistry(this)

    override val lifecycle: Lifecycle = registry

    fun update(parentState: Lifecycle.State, isActive: Boolean) {
        registry.currentState = when {
            parentState == Lifecycle.State.DESTROYED -> Lifecycle.State.DESTROYED
            parentState == Lifecycle.State.INITIALIZED -> Lifecycle.State.INITIALIZED
            parentState == Lifecycle.State.CREATED -> Lifecycle.State.CREATED
            isActive -> parentState
            else -> Lifecycle.State.STARTED
        }
    }

    fun destroy() {
        registry.currentState = Lifecycle.State.DESTROYED
    }
}

@Composable
private fun BookshelfRailGroupMenuRoute(
    scope: CoroutineScope,
    modifier: Modifier = Modifier,
    onDismissRequest: () -> Unit,
    onBeforeSelectGroup: suspend () -> Unit,
    viewModel: BookshelfViewModel = koinViewModel()
) {
    val groupState by viewModel.groupSelectorState.collectAsStateWithLifecycle()
    BookshelfRailGroupMenu(
        state = groupState,
        scope = scope,
        modifier = modifier,
        onDismissRequest = onDismissRequest,
        onSelectGroup = { groupId ->
            onBeforeSelectGroup()
            viewModel.onIntent(
                io.legado.app.ui.main.bookshelf.BookshelfIntent.ChangeGroup(groupId)
            )
        },
    )
}

private const val BookshelfRailGroupMenuIdPrefix = "group:"

/**
 * 书架图标长按弹出的分组菜单（窄底栏与宽导轨两处共用）。
 *
 * 受控模式：开合完全由调用方那次长按写入的 `showGroupMenu` 持有——两处入口都用
 * `if (… && showGroupMenu)` 决定是否组合本组件，所以这里不再接收 `expanded`，
 * 恒以 `embeddedExpanded = true` 渲染弹层；关闭经 `onDismissRequest` 回到调用方。
 * 锚点取两处各自给定的 `Modifier.matchParentSize()` 容器（导航项）；当前分组用
 * `AppAction.selected` 表达，替代原来的 `trailingIcon = Check`。
 *
 * 两处 `showGroupMenu` 是互斥布局分支（Miuix 底栏 / 宽导轨）内的局部状态，
 * 与 `BookshelfScreen` 的 `BookshelfOverlay.GroupMenu` 无关，不合并到 ViewModel。
 *
 * 选中项的 `ChangeGroup` 必须跑在调用方 [scope] 上：各引擎受控弹层都先 `onDismissRequest`
 * 再 `onAction`，页面随即把本组件移出组合，若用 `rememberCoroutineScope()` 自己的 scope，
 * 那个协程会在 `onBeforeSelectGroup()` 挂起（`scrollToPage`）时被一起取消，分组就白点了。
 */
@Composable
private fun BookshelfRailGroupMenu(
    state: io.legado.app.ui.main.bookshelf.BookshelfGroupSelectorState,
    scope: CoroutineScope,
    modifier: Modifier = Modifier,
    onDismissRequest: () -> Unit,
    onSelectGroup: suspend (Long) -> Unit,
) {
    val groups = state.groups
    AppActionMenu(
        groups = persistentListOf(
            AppActionGroup(
                id = "bookshelf_rail_groups",
                actions = groups.map { group ->
                    AppAction(
                        id = "$BookshelfRailGroupMenuIdPrefix${group.groupId}",
                        label = group.groupName,
                        selected = state.selectedGroupId == group.groupId,
                    )
                }.toImmutableList(),
            ),
        ),
        onAction = { id ->
            val groupId = id.removePrefix(BookshelfRailGroupMenuIdPrefix).toLongOrNull()
            if (groupId != null) {
                scope.launch { onSelectGroup(groupId) }
            }
        },
        modifier = modifier,
        embeddedExpanded = true,
        onDismissRequest = onDismissRequest,
        trigger = {},
    )
}

@Composable
private fun NavigationIcon(
    destination: MainDestination,
    selected: Boolean,
    customIconPath: String,
    modifier: Modifier = Modifier,
    tint: Color = Color.Unspecified,
    useCouiIcons: Boolean = false,
) {
    if (customIconPath.isNotEmpty()) {
        AsyncImage(
            model = customIconPath,
            contentDescription = null,
            modifier = modifier.size(if (useCouiIcons) 24.dp else 40.dp)
        )
    } else {
        AppIcon(
            AppIcons.mainDestination(destination, selected),
            contentDescription = null,
            modifier = if (useCouiIcons) modifier.size(24.dp) else modifier,
            tint = tint,
        )
    }
}

private val EInkRailOutlineStrokeWidth = 1.5.dp
// 与 Material 3 WideNavigationRailItem 内部胶囊指示器尺寸对齐：
// 展开态左侧缩进 20dp、高度 56dp；收起态围绕图标 56dp x 32dp。
// M3 当前未暴露 selectedIndicator 描边参数，因此仅在电纸书主题下补绘外圈描边。
private val EInkRailExpandedStartInset = 20.dp
private val EInkRailExpandedIndicatorHeight = 56.dp
private val EInkRailCollapsedIndicatorWidth = 56.dp
private val EInkRailCollapsedIndicatorHeight = 32.dp

private fun Modifier.eInkExpandedRailIndicatorOutline(
    enabled: Boolean,
    outlineColor: Color,
): Modifier = if (!enabled) {
    this
} else {
    drawBehind {
        val strokeWidth = EInkRailOutlineStrokeWidth.toPx()
        val startInset = EInkRailExpandedStartInset.toPx()
        val halfStroke = strokeWidth / 2f
        val indicatorHeight = EInkRailExpandedIndicatorHeight.toPx()
            .coerceAtMost(size.height - strokeWidth)
        val indicatorWidth = (size.width - startInset - halfStroke).coerceAtLeast(0f)
        val top = (size.height - indicatorHeight) / 2f
        drawRoundRect(
            color = outlineColor,
            topLeft = Offset(startInset, top),
            size = Size(indicatorWidth, indicatorHeight),
            cornerRadius = CornerRadius(indicatorHeight / 2f, indicatorHeight / 2f),
            style = Stroke(width = strokeWidth),
        )
    }
}

@Composable
private fun EInkRailCollapsedIconIndicator(
    showOutline: Boolean,
    outlineColor: Color,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(
        modifier = if (showOutline) {
            Modifier.drawBehind {
                val strokeWidth = EInkRailOutlineStrokeWidth.toPx()
                val w = EInkRailCollapsedIndicatorWidth.toPx()
                val h = EInkRailCollapsedIndicatorHeight.toPx()
                drawRoundRect(
                    color = outlineColor,
                    topLeft = Offset((size.width - w) / 2f, (size.height - h) / 2f),
                    size = Size(w, h),
                    cornerRadius = CornerRadius(h / 2f, h / 2f),
                    style = Stroke(width = strokeWidth),
                )
            }
        } else {
            Modifier
        },
        contentAlignment = Alignment.Center,
        content = content,
    )
}
