package io.legado.app.ui.main

import android.app.Activity
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.metadata
import androidx.navigation3.ui.LocalNavAnimatedContentScope
import androidx.navigation3.ui.NavDisplay
import io.legado.app.R
import io.legado.app.constant.BookType
import io.legado.app.core.ui.morph.BookCoverMorphAnchors
import io.legado.app.core.ui.morph.isAnchorVisibleInScreen
import io.legado.app.core.ui.player.PlayerMorphAppearance
import io.legado.app.core.ui.player.PlayerMorphHost
import io.legado.app.domain.model.AiChatReadingContext
import io.legado.app.domain.model.BookSearchScope
import io.legado.app.domain.model.PlaybackCapsuleSource
import io.legado.app.domain.model.PlaybackCapsuleState
import io.legado.app.domain.model.settings.AppUiConfiguration
import io.legado.app.feature.reader.platform.ReaderPerfTrace
import io.legado.app.model.AudioPlay
import io.legado.app.model.Download
import io.legado.app.model.ReadAloudSessionStore
import io.legado.app.model.ReadBook
import io.legado.app.feature.about.ThirdPartyLicensesScreen
import io.legado.app.model.SourceCallBack
import io.legado.app.service.AudioPlayService
import io.legado.app.ui.about.AboutEffect
import io.legado.app.ui.about.AboutScreen
import io.legado.app.ui.about.AboutViewModel
import io.legado.app.ui.ai.chat.AiChatRouteScreen
import io.legado.app.ui.book.audio.AudioPlayEffect
import io.legado.app.ui.book.audio.AudioPlayIntent
import io.legado.app.ui.book.audio.AudioPlayScreenContent
import io.legado.app.ui.book.audio.AudioPlayViewModel
import io.legado.app.ui.book.bookmark.AllBookmarkRouteScreen
import io.legado.app.ui.book.cache.manage.BookCacheManageRouteScreen
import io.legado.app.ui.book.cache.manage.CacheMaintenanceRouteScreen
import io.legado.app.ui.book.explore.ExploreShowIntent
import io.legado.app.ui.book.explore.ExploreShowRouteScreen
import io.legado.app.ui.book.explore.ExploreShowViewModel
import io.legado.app.ui.book.import.local.ImportBookRouteScreen
import io.legado.app.ui.book.import.remote.RemoteBookRouteScreen
import io.legado.app.ui.book.info.BookInfoRouteScreen
import io.legado.app.ui.book.info.BookInfoViewModel
import io.legado.app.ui.book.info.edit.BookInfoEditScreen
import io.legado.app.ui.book.info.edit.BookInfoEditViewModel
import io.legado.app.ui.book.knowledge.BookCharacterDetailScreen
import io.legado.app.ui.book.knowledge.BookCharacterDetailViewModel
import io.legado.app.ui.book.knowledge.BookCharacterListScreen
import io.legado.app.ui.book.knowledge.BookCharacterListViewModel
import io.legado.app.ui.book.knowledge.BookCharacterNetworkScreen
import io.legado.app.ui.book.knowledge.BookCharacterNetworkViewModel
import io.legado.app.ui.book.knowledge.BookEventDetailScreen
import io.legado.app.ui.book.knowledge.BookEventDetailViewModel
import io.legado.app.ui.book.knowledge.BookEventListScreen
import io.legado.app.ui.book.knowledge.BookEventListViewModel
import io.legado.app.ui.book.knowledge.BookKnowledgeDetailScreen
import io.legado.app.ui.book.knowledge.BookKnowledgeDetailViewModel
import io.legado.app.ui.book.knowledge.BookKnowledgeListScreen
import io.legado.app.ui.book.knowledge.BookKnowledgeListViewModel
import io.legado.app.ui.book.knowledge.CharacterAvatarCropDialog
import io.legado.app.ui.book.knowledge.CharacterAvatarSourceSheet
import io.legado.app.ui.book.knowledge.CharacterDetailIntent
import io.legado.app.ui.book.knowledge.deleteCharacterAvatar
import io.legado.app.ui.book.knowledge.saveCharacterAvatar
import io.legado.app.ui.book.manage.BookshelfManageRouteScreen
import io.legado.app.ui.book.manga.MangaReaderIntent
import io.legado.app.ui.book.manga.MangaReaderRouteScreen
import io.legado.app.ui.book.manga.MangaReaderViewModel
import io.legado.app.ui.book.read.ReadBookController
import io.legado.app.ui.book.read.ReadBookInitRequest
import io.legado.app.ui.book.read.ReadBookIntent
import io.legado.app.ui.book.read.ReadBookRouteScreen
import io.legado.app.ui.book.read.ReadBookViewModel
import io.legado.app.ui.book.read.ReaderSessionViewModel
import io.legado.app.ui.book.readRecord.ReadRecordOverviewRouteScreen
import io.legado.app.ui.book.readRecord.ReadRecordRouteScreen
import io.legado.app.ui.book.readaloud.ReadAloudPlayerOverlayBus
import io.legado.app.ui.book.readaloud.cache.TtsCacheRouteScreen
import io.legado.app.ui.book.readaloud.cast.BgmPoolRouteScreen
import io.legado.app.ui.book.readaloud.cast.CastCapsuleStyleRouteScreen
import io.legado.app.ui.book.readaloud.cast.MultiRoleRecognitionRouteScreen
import io.legado.app.ui.book.readaloud.cast.MultiRoleRuleRouteScreen
import io.legado.app.ui.book.readaloud.cast.RegexCastRuleRouteScreen
import io.legado.app.ui.book.readaloud.cast.VoiceEffectRouteScreen
import io.legado.app.ui.book.readaloud.cast.VoicePoolRouteScreen
import io.legado.app.ui.book.readaloud.casting.BookVoiceCastingScreen
import io.legado.app.ui.book.readaloud.casting.BookVoiceCastingViewModel
import io.legado.app.ui.book.readaloud.cloudtts.CloudTtsEffect
import io.legado.app.ui.book.readaloud.cloudtts.CloudTtsIntent
import io.legado.app.ui.book.readaloud.cloudtts.CloudTtsScreen
import io.legado.app.ui.book.readaloud.cloudtts.CloudTtsViewModel
import io.legado.app.ui.book.readaloud.morph.ReadAloudMorphState
import io.legado.app.ui.book.readaloud.player.rememberPlayerThemeOverride
import io.legado.app.ui.book.search.SearchIntent
import io.legado.app.ui.book.search.SearchRouteScreen
import io.legado.app.ui.book.search.SearchViewModel
import io.legado.app.ui.book.searchContent.SearchContentRouteScreen
import io.legado.app.ui.book.searchContent.SearchContentViewModel
import io.legado.app.ui.book.source.debug.BookSourceDebugRoute
import io.legado.app.ui.book.source.debug.BookSourceDebugViewModel
import io.legado.app.ui.book.source.edit.BookSourceEditRoute
import io.legado.app.ui.book.source.edit.BookSourceEditIntent
import io.legado.app.ui.book.source.edit.BookSourceEditViewModel
import io.legado.app.ui.book.source.manage.BookSourceRouteScreen
import io.legado.app.ui.book.toc.TocIntent
import io.legado.app.ui.book.toc.TocRouteScreen
import io.legado.app.ui.book.toc.TocViewModel
import io.legado.app.ui.book.toc.rule.TxtRuleRouteScreen
import io.legado.app.ui.book.toc.rule.preview.TxtTocRulePreviewRouteScreen
import io.legado.app.ui.book.video.VideoPlayerScreen
import io.legado.app.ui.browser.WebViewModel
import io.legado.app.ui.browser.WebViewRouteScreen
import io.legado.app.ui.config.ConfigNavScreen
import io.legado.app.feature.settings.search.SettingsSearchRouteScreen
import io.legado.app.feature.settings.search.SettingsSearchCatalog
import io.legado.app.feature.settings.search.SettingsSearchPage
import io.legado.app.feature.settings.search.SettingsSearchTargetScope
import io.legado.app.feature.settings.reading.ReadSetting
import io.legado.app.feature.settings.manga.MangaConfigRouteScreen
import io.legado.app.feature.manga.translation.MangaTranslationGlobalSettingsContent
import io.legado.app.feature.manga.translation.MangaTranslationIntent
import io.legado.app.feature.manga.translation.MangaTranslationViewModel
import io.legado.app.ui.config.ai.AiConfigRouteScreen
import io.legado.app.ui.config.ai.AiModelEditRouteScreen
import io.legado.app.ui.config.ai.AiProviderEditRouteScreen
import io.legado.app.ui.config.ai.prompt.AiPromptConfigRouteScreen
import io.legado.app.ui.config.ai.summary.AiSummaryConfigRouteScreen
import io.legado.app.ui.config.backupConfig.BackupConfigRouteScreen
import io.legado.app.ui.config.coverConfig.CoverAlbumManageRouteScreen
import io.legado.app.ui.config.coverConfig.CoverConfigRouteScreen
import io.legado.app.ui.config.bubble.BubbleConfigRouteScreen
import io.legado.app.ui.config.customTheme.CustomThemeRouteScreen
import io.legado.app.ui.config.downloadCacheConfig.DownloadCacheConfigRouteScreen
import io.legado.app.ui.config.labConfig.LabConfigRouteScreen
import io.legado.app.ui.config.otherConfig.OtherConfigRouteScreen
import io.legado.app.ui.config.privateConfig.PrivateConfigRouteScreen
import io.legado.app.ui.config.readConfig.ReadConfigRouteScreen
import io.legado.app.ui.config.themeConfig.ThemeConfigRouteScreen
import io.legado.app.ui.config.themeManage.ThemeManageRouteScreen
import io.legado.app.ui.config.translation.TranslationConfigRouteScreen
import io.legado.app.ui.dict.rule.DictRuleRouteScreen
import io.legado.app.ui.highlightTagRule.HighlightTagRuleRouteScreen
import io.legado.app.ui.login.SourceLoginIntent
import io.legado.app.ui.login.SourceLoginRoute
import io.legado.app.ui.login.SourceLoginType
import io.legado.app.ui.login.SourceLoginViewModel
import io.legado.app.ui.main.my.MyRouteScreen
import io.legado.app.ui.main.my.PrefClickEvent
import io.legado.app.ui.replace.ReplaceRuleRouteScreen
import io.legado.app.ui.replace.edit.ReplaceEditRouteScreen
import io.legado.app.ui.replace.edit.ReplaceEditViewModel
import io.legado.app.ui.rss.article.MainRouteRssSort
import io.legado.app.ui.rss.article.RssSortRouteScreen
import io.legado.app.ui.rss.favorites.RssFavoritesRouteScreen
import io.legado.app.data.entities.RssArticle
import io.legado.app.ui.rss.read.MainRouteRssRead
import io.legado.app.ui.rss.read.RssReadRouteScreen
import io.legado.app.ui.rss.source.debug.RssSourceDebugRoute
import io.legado.app.ui.rss.source.debug.RssSourceDebugViewModel
import io.legado.app.ui.rss.source.edit.RssSourceEditRoute
import io.legado.app.ui.rss.source.edit.RssSourceEditViewModel
import io.legado.app.ui.rss.source.manage.RssSourceRouteScreen
import io.legado.app.ui.rss.subscription.RuleSubRouteScreen
import io.legado.app.ui.widget.components.changeSource.ChangeSourceSheet
import io.legado.app.ui.widget.components.privacy.PrivateReadGate
import io.legado.app.ui.widget.components.privacy.PrivateVerifyGate
import io.legado.app.utils.openUrl
import io.legado.app.utils.sendToClip
import io.legado.app.utils.startActivityForBook
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.androidx.compose.koinViewModel
import org.koin.core.parameter.parametersOf

/** 阅读和漫画共用同一段转场，包括预测返回；没有匹配封面时仍正常交叉淡入淡出。 */
private fun readerEntryMetadata(predictiveBackEnabled: Boolean) = metadata {
    val enter = fadeIn(animationSpec = tween(ReaderTransitionMillis))
    val exit = fadeOut(animationSpec = tween(ReaderTransitionMillis))
    put(NavDisplay.TransitionKey) { enter togetherWith exit }
    put(NavDisplay.PopTransitionKey) { enter togetherWith exit }
    if (predictiveBackEnabled) {
        put(NavDisplay.PredictivePopTransitionKey) { _ -> enter togetherWith exit }
    }
}


/** 详情页更快一档：它是「打开一本书」的第二段，下面还压着阅读页。 */
private fun bookInfoEntryMetadata(predictiveBackEnabled: Boolean) = metadata {
    put(NavDisplay.TransitionKey) {
        fadeIn(animationSpec = tween(300)) togetherWith fadeOut(animationSpec = tween(300))
    }
    put(NavDisplay.PopTransitionKey) {
        fadeIn(animationSpec = tween(300)) togetherWith fadeOut(animationSpec = tween(300))
    }
    if (predictiveBackEnabled) {
        put(NavDisplay.PredictivePopTransitionKey) { _ ->
            fadeIn(animationSpec = tween(300)) togetherWith fadeOut(animationSpec = tween(300))
        }
    }
}

/** Keep parent overlays composed while the destination owns its presentation. */
private fun modalOverlayEntryMetadata(): Map<String, Any> =
    ModalOverlaySceneStrategy.modalOverlay() + metadata {
        put(NavDisplay.TransitionKey) { EnterTransition.None togetherWith ExitTransition.None }
        put(NavDisplay.PopTransitionKey) { EnterTransition.None togetherWith ExitTransition.None }
        put(NavDisplay.PredictivePopTransitionKey) { _ ->
            EnterTransition.None togetherWith ExitTransition.None
        }
    }

/**
 * 听书播放弹层「经典控制」的目标判定：栈顶是阅读界面时把请求交给它，
 * 否则新开阅读界面。抽成纯函数以便单测覆盖这条分支。
 *
 * 播放弹层不在导航栈上，所以判据是「当前顶层」而不是「上一站」。
 */
internal fun isReaderOnTop(backStack: List<NavKey>): Boolean =
    backStack.lastOrNull() is MainRouteReadBook

@Composable
private fun ConsumeBookPageResult(
    route: NavKey,
    isTop: Boolean,
    tracker: MainNavRouteTracker,
    onResult: suspend (BookPageResult) -> Unit,
) {
    val results by tracker.bookPageResults.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current
    val result = results[route]
    LaunchedEffect(route, isTop, result, lifecycleOwner) {
        if (isTop && result != null) {
            lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                if (tracker.currentRoute == route && tracker.bookPageResults.value[route] == result) {
                    onResult(result)
                    tracker.takeBookPageResult(route)
                }
            }
        }
    }
}

private fun MainActivity.exitReaderGate(backStack: MutableList<NavKey>, route: NavKey) {
    if (backStack.size > 1) {
        MainNavigator.navigateBack(this, backStack, navRouteTracker, fromRoute = route)
    } else {
        backStack.clear()
        backStack.add(MainRouteHome)
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
fun MainActivity.mainEntryProvider(
    backStack: MutableList<NavKey>,
    configuration: AppUiConfiguration,
    showMangaUi: Boolean,
    useRail: Boolean,
    sharedTransitionScope: SharedTransitionScope,
    readerTransitionState: ReaderSharedTransitionState,
    navigateToRoute: (NavKey) -> Unit,
    panesEnabled: Boolean,
    onNavigationRailWidthChanged: (androidx.compose.ui.unit.Dp) -> Unit,
    onHomeFullScreenOverlayVisibleChanged: (Boolean) -> Unit = {},
    onNavigateBack: () -> Unit,
    /**
     * 「胶囊 ↔ 听书播放页」的形变状态。
     *
     * 主界面要把听书胶囊排在悬浮底栏同一行里，需要把胶囊的锚点上报给同一个进度源，
     * 所以这里透传（其余目的地不用）。
     */
    readAloudMorph: ReadAloudMorphState?,
    homePlaybackCapsuleEnabled: Boolean,
    capsuleAnchorPreview: io.legado.app.domain.model.PlaybackCapsuleState?,
) = mainPaneEntryProvider(backStack, panesEnabled, navRouteTracker, navigateToRoute) {
    entry<MainRouteToc> { route ->
        // VM 提到 entry 里，是为了让「规则列表选好的规则」能从这里回灌（SaveTocRegex）。
        val tocViewModel = koinViewModel<TocViewModel>()
        ConsumeBookPageResult(route, backStack.lastOrNull() == route, navRouteTracker) { result ->
            when (result) {
                is BookPageResult.TxtTocRuleChosen -> {
                    tocViewModel.onIntent(TocIntent.SaveTocRegex(result.rule))
                }

                else -> Unit
            }
        }
        TocRouteScreen(
            viewModel = tocViewModel,
            bookUrl = route.bookUrl,
            initialPage = route.initialPage,
            onBackClick = { closeBookPage(backStack, route) },
            onChapterClick = { index ->
                closeBookPage(backStack, route, BookPageResult.ChapterSelected(index, 0))
            },
            onBookmarkClick = { index, position ->
                closeBookPage(backStack, route, BookPageResult.ChapterSelected(index, position))
            },
            onOpenReplaceRule = { editor ->
                onNavigateToRoute(editor?.let { MainRouteReplaceEdit(it) } ?: MainRouteReplaceRules(
                    route.bookUrl
                ))
            },
            onPickLocalTocRule = { regex ->
                onNavigateToRoute(
                    MainRouteTxtTocRule(
                        initialRule = regex,
                        pickForBookUrl = route.bookUrl,
                    )
                )
            },
        )
    }
    entry<MainRouteBookInfoEdit> { route ->
        val viewModel = koinViewModel<BookInfoEditViewModel>()
        LaunchedEffect(route.bookUrl) { viewModel.loadBook(route.bookUrl) }
        BookInfoEditScreen(
            viewModel = viewModel,
            onBack = { closeBookPage(backStack, route) },
            onSave = {
                viewModel.save {
                    closeBookPage(
                        backStack,
                        route,
                        BookPageResult.InfoEdited
                    )
                }
            },
            onOpenCharacterList = { onNavigateToRoute(MainRouteBookCharacterList(it)) },
            onOpenCharacterNetwork = { onNavigateToRoute(MainRouteBookCharacterNetwork(it)) },
            onOpenKnowledgeList = { onNavigateToRoute(MainRouteBookKnowledgeList(it)) },
            onOpenEventList = { onNavigateToRoute(MainRouteBookEventList(it)) },
        )
    }
    entry<MainRouteReplaceRules> { route ->
        ReplaceRuleRouteScreen(
            bookUrl = route.bookUrl,
            onBackClick = { closeBookPage(backStack, route) },
            onNavigateToEdit = { onNavigateToRoute(MainRouteReplaceEdit(it)) },
        )
    }
    entry<MainRouteReplaceEdit> { route ->
        val viewModel =
            koinViewModel<ReplaceEditViewModel>(key = "replace_edit_${route.editor.sessionId}") {
                parametersOf(route.editor)
            }
        ReplaceEditRouteScreen(
            viewModel = viewModel,
            onBack = { closeBookPage(backStack, route) },
            onSaveSuccess = { closeBookPage(backStack, route) },
        )
    }
    entry<MainRouteWebView> { route ->
        val viewModel = koinViewModel<WebViewModel>(
            key = "WebView:${route.url}:${route.sourceOrigin}:${route.sourceVerificationEnable}",
        )
        val browserIntent = remember(route) {
            Intent().apply {
                putExtra("title", route.title)
                putExtra("url", route.url)
                putExtra("sourceOrigin", route.sourceOrigin)
                putExtra("sourceName", route.sourceName)
                route.sourceType?.let { putExtra("sourceType", it) }
                putExtra("sourceVerificationEnable", route.sourceVerificationEnable)
                putExtra("refetchAfterSuccess", route.refetchAfterSuccess)
                putExtra("html", route.html)
            }
        }
        WebViewRouteScreen(
            intent = browserIntent,
            viewModel = viewModel,
            onFinish = onNavigateBack,
            onImportBookSource = { importUrl ->
                onNavigateToRoute(MainRouteBookSourceManage(importUrl))
            },
        )
    }
    entry<MainRouteSourceLogin>(
        metadata = ModalOverlaySceneStrategy.modalOverlay(),
    ) { route ->
        DisposableEffect(route) {
            MainActivity.hasActiveSourceLoginRoute = true
            onDispose {
                MainActivity.hasActiveSourceLoginRoute = false
            }
        }
        val viewModel = koinViewModel<SourceLoginViewModel>(
            key = "SourceLogin:${route.type}:${route.sourceKey}:${route.bookUrl}",
        )
        SourceLoginRoute(
            request = SourceLoginIntent.Initialize(route.type, route.sourceKey, route.bookUrl),
            viewModel = viewModel,
            host = this@mainEntryProvider,
            onBack = onNavigateBack,
        )
    }
    entry<MainRouteBookSourceManage> { route ->
        BookSourceRouteScreen(
            initialImportUrl = route.importUrl,
            closeAfterImport = route.importUrl != null,
            onImportClosed = onNavigateBack,
            onBackClick = onNavigateBack,
            onAddSource = { onNavigateToRoute(MainRouteBookSourceEdit()) },
            onEditSource = { onNavigateToRoute(MainRouteBookSourceEdit(it)) },
            onLoginSource = {
                onNavigateToRoute(MainRouteSourceLogin(SourceLoginType.BookSource, it))
            },
            onSearchSource = { sourceName, sourceUrl ->
                val scopeRaw = BookSearchScope.encodeSource(sourceName, sourceUrl)
                onNavigateToRoute(MainRouteSearch(null, scopeRaw))
            },
            onDebugSource = { sourceUrl ->
                onNavigateToRoute(MainRouteBookSourceDebug(sourceUrl))
            },
        )
    }
    entry<MainRouteBookSourceEdit> { route ->
        val viewModel = koinViewModel<BookSourceEditViewModel>(
            key = "BookSourceEdit:${route.sourceUrl.orEmpty()}",
        )
        BookSourceEditRoute(
            sourceUrl = route.sourceUrl,
            viewModel = viewModel,
            onBack = { savedSourceUrl ->
                if (backStack.size == 1) {
                    savedSourceUrl?.let {
                        this@mainEntryProvider.setResult(
                            android.app.Activity.RESULT_OK,
                            Intent().putExtra("origin", it),
                        )
                    }
                    this@mainEntryProvider.finish()
                } else closeBookPage(
                    backStack,
                    route,
                    savedSourceUrl?.let { BookPageResult.SourceEdited(it) },
                )
            },
            onLogin = {
                onNavigateToRoute(MainRouteSourceLogin(SourceLoginType.BookSource, it))
            },
            onDebug = { onNavigateToRoute(MainRouteBookSourceDebug(it)) },
            onSearch = { onNavigateToRoute(MainRouteSearch(null, it.toString())) },
        )
    }
    entry<MainRouteBookSourceEditOverlay>(
        metadata = ModalOverlaySceneStrategy.pageSlide(onBack = onNavigateBack),
    ) { route ->
        val viewModel = koinViewModel<BookSourceEditViewModel>(
            key = "BookSourceEditOverlay:${route.sourceUrl.orEmpty()}",
        )
        LocalPageSlideBack.current?.let { back ->
            DisposableEffect(back, viewModel) {
                back.value = { viewModel.onIntent(BookSourceEditIntent.RequestBack) }
                onDispose { back.value = null }
            }
        }
        BookSourceEditRoute(
            sourceUrl = route.sourceUrl,
            viewModel = viewModel,
            onBack = { savedSourceUrl ->
                if (backStack.size > 1) {
                    closeBookPage(
                        backStack,
                        route,
                        savedSourceUrl?.let { BookPageResult.SourceEdited(it) },
                    )
                } else {
                    onNavigateBack()
                }
            },
            onLogin = {
                onNavigateToRoute(MainRouteSourceLogin(SourceLoginType.BookSource, it))
            },
            onDebug = { onNavigateToRoute(MainRouteBookSourceDebug(it)) },
            onSearch = { onNavigateToRoute(MainRouteSearch(null, it.toString())) },
        )
    }
    entry<MainRouteRssSourceManage> {
        RssSourceRouteScreen(
            onBackClick = onNavigateBack,
            onEditSource = { onNavigateToRoute(MainRouteRssSourceEdit(it.sourceUrl)) },
            onAddSource = { onNavigateToRoute(MainRouteRssSourceEdit()) },
        )
    }
    entry<MainRouteRssSourceEdit> { route ->
        val viewModel = koinViewModel<RssSourceEditViewModel>(
            key = "RssSourceEdit:${route.sourceUrl.orEmpty()}",
        )
        RssSourceEditRoute(
            sourceUrl = route.sourceUrl,
            viewModel = viewModel,
            onBack = { savedSourceUrl ->
                if (backStack.size == 1) {
                    savedSourceUrl?.let {
                        this@mainEntryProvider.setResult(
                            android.app.Activity.RESULT_OK,
                            Intent().putExtra("origin", it),
                        )
                    }
                    this@mainEntryProvider.finish()
                } else onNavigateBack()
            },
            onLogin = {
                onNavigateToRoute(MainRouteSourceLogin(SourceLoginType.RssSource, it))
            },
            onDebug = { onNavigateToRoute(MainRouteRssSourceDebug(it)) },
        )
    }
    entry<MainRouteBookSourceDebug> { route ->
        val viewModel = koinViewModel<BookSourceDebugViewModel>(
            key = "BookSourceDebug:${route.sourceUrl.orEmpty()}",
        )
        BookSourceDebugRoute(route.sourceUrl, viewModel, onNavigateBack)
    }
    entry<MainRouteRssSourceDebug> { route ->
        val viewModel = koinViewModel<RssSourceDebugViewModel>(
            key = "RssSourceDebug:${route.sourceUrl.orEmpty()}",
        )
        RssSourceDebugRoute(route.sourceUrl, viewModel, onNavigateBack)
    }
    entry<MainRouteHome> {
        val mainViewModel = koinViewModel<MainViewModel>()
        val mainUiState by mainViewModel.uiState.collectAsStateWithLifecycle()
        val navBackStack by navRouteTracker.backStack.collectAsStateWithLifecycle()
        val topRoute = navBackStack.lastOrNull()
        val readerRouteOnTop = topRoute is MainRouteReadBook || topRoute is MainRouteReadManga
        // 出栈后阅读页已不在栈顶，但退场动画可能仍在进行。
        val readerInSharedTransition = readerRouteOnTop || readerTransitionState.isActive
        MainScreen(
            mainUiState = mainUiState,
            onIntent = mainViewModel::onIntent,
            effects = mainViewModel.effects,
            useRail = useRail,
            readAloudMorph = readAloudMorph,
            homePlaybackCapsuleEnabled = homePlaybackCapsuleEnabled,
            capsuleAnchorPreview = capsuleAnchorPreview,
            onNavigationRailWidthChanged = onNavigationRailWidthChanged,
            onHomeFullScreenOverlayVisibleChanged = onHomeFullScreenOverlayVisibleChanged,
            onMainDestinationChanged = {
                if (panesEnabled) onNavigateToRoute(MainRouteHome)
            },
            onOpenSettings = {
                onNavigateToRoute(MainRouteSettings)
            },
            onNavigateToChat = {
                onNavigateToRoute(MainRouteAiChat())
            },
            onNavigateToSearch = { key ->
                onNavigateToRoute(
                    MainRouteSearch(
                        key = key?.trim()?.takeIf { it.isNotEmpty() }
                    )
                )
            },
            onNavigateToScopedSearch = { scopeRaw ->
                onNavigateToRoute(MainRouteSearch(key = null, scopeRaw = scopeRaw))
            },
            onNavigateToRemoteImport = {
                onNavigateToRoute(MainRouteImportRemote)
            },
            onNavigateToLocalImport = {
                onNavigateToRoute(MainRouteImportLocal)
            },
            onNavigateToCache = { groupId ->
                onNavigateToRoute(MainRouteCache(groupId))
            },
            onNavigateToBookCacheManage = {
                onNavigateToRoute(MainRouteBookCacheManage)
            },
            onOpenBookshelfBook = { book, sharedCoverKey ->
                if (book.isVideo) {
                    onNavigateToRoute(
                        // 播放页是全屏画面，没有可共享的封面元素
                        MainRouteVideoPlay(bookUrl = book.bookUrl)
                    )
                } else if (book.isAudio) {
                    onNavigateToRoute(
                        MainRouteAudioPlay(
                            bookUrl = book.bookUrl,
                            sharedCoverKey = sharedCoverKey
                        )
                    )
                } else if (book.shouldOpenMangaReader(showMangaUi)) {
                    onNavigateToRoute(
                        MainRouteReadManga(
                            bookUrl = book.bookUrl,
                            sharedCoverKey = sharedCoverKey
                        )
                    )
                } else {
                    onNavigateToRoute(
                        MainRouteReadBook(
                            bookUrl = book.bookUrl,
                            sharedCoverKey = sharedCoverKey,
                        )
                    )
                }
            },
            onNavigateToBackupSettings = {
                onNavigateToRoute(MainRouteSettingsBackup)
            },
            onNavigateToBookInfo = { name, author, bookUrl, origin, coverPath, sharedCoverKey ->
                onNavigateToRoute(
                    MainRouteBookInfo(
                        name = name,
                        author = author,
                        bookUrl = bookUrl,
                        origin = origin,
                        coverPath = coverPath,
                        sharedCoverKey = sharedCoverKey
                    )
                )
            },
            onNavigateToExploreShow = { title, sourceUrl, exploreUrl ->
                onNavigateToRoute(
                    MainRouteExploreShow(
                        title = title,
                        sourceUrl = sourceUrl,
                        exploreUrl = exploreUrl
                    )
                )
            },
            onNavigateToSourceLogin = { type, sourceUrl ->
                onNavigateToRoute(MainRouteSourceLogin(type, sourceUrl))
            },
            onNavigateToBookSourceManage = {
                onNavigateToRoute(MainRouteBookSourceManage())
            },
            onNavigateToReplaceRules = { onNavigateToRoute(MainRouteReplaceRules()) },
            onNavigateToBookSourceEdit = {
                onNavigateToRoute(MainRouteBookSourceEdit(it))
            },
            onNavigateToRssSourceManage = {
                onNavigateToRoute(MainRouteRssSourceManage)
            },
            onNavigateToRssSourceEdit = {
                onNavigateToRoute(MainRouteRssSourceEdit(it))
            },
            onNavigateToRssSort = { sourceUrl, sortUrl, key ->
                onNavigateToRoute(
                    MainRouteRssSort(
                        sourceUrl = sourceUrl,
                        sortUrl = sortUrl,
                        key = key
                    )
                )
            },
            onNavigateToRssRead = { title, origin, link, openUrl, startPage ->
                onNavigateToRoute(
                    MainRouteRssRead(
                        title = title,
                        origin = origin,
                        link = link,
                        openUrl = openUrl,
                        startPage = startPage
                    )
                )
            },
            onNavigateToRssFavorites = {
                onNavigateToRoute(MainRouteRssFavorites)
            },
            onNavigateToRuleSub = {
                onNavigateToRoute(MainRouteRuleSub)
            },
            onNavigateToReadRecord = {
                onNavigateToRoute(MainRouteReadRecord)
            },
            onNavigateToReadRecordOverview = {
                onNavigateToRoute(MainRouteReadRecordOverview)
            },
            onNavigateToHighlightTagRule = {
                onNavigateToRoute(MainRouteHighlightTagRule)
            },
            onNavigateToDictRule = {
                onNavigateToRoute(MainRouteDictRule)
            },
            onNavigateToTxtTocRule = {
                onNavigateToRoute(MainRouteTxtTocRule())
            },
            onNavigateToAllBookmark = {
                onNavigateToRoute(MainRouteAllBookmark)
            },
            onNavigateToAbout = {
                onNavigateToRoute(MainRouteAbout)
            },
            sharedTransitionScope = sharedTransitionScope,
            animatedVisibilityScope = LocalNavAnimatedContentScope.current,
            readerInSharedTransition = readerInSharedTransition,
        )
    }

    entry<MainRouteSettings> {
        ConfigNavScreen(
            onBackClick = { onNavigateBack() },
            onNavigateToOther = { pushRoute(MainRouteSettingsOther) },
            onNavigateToRead = { pushRoute(MainRouteSettingsRead) },
            onNavigateToManga = { pushRoute(MainRouteSettingsManga()) },
            // 朗读规则 hub：入口从「我的」移到设置，页面标题与这里统一叫「朗读设置」
            onNavigateToReadAloud = { pushRoute(MainRouteMultiRoleRule) },
            onNavigateToCover = { pushRoute(MainRouteSettingsCover) },
            onNavigateToTheme = { pushRoute(MainRouteSettingsTheme) },
            onNavigateToBackup = { pushRoute(MainRouteSettingsBackup) },
            onNavigateToAi = { pushRoute(MainRouteSettingsAi) },
            onNavigateToDownloadCache = { pushRoute(MainRouteSettingsDownloadCache) },
            onNavigateToTranslation = { pushRoute(MainRouteSettingsTranslation) },
            onNavigateToLab = { pushRoute(MainRouteSettingsLabConfig) },
            onNavigateToPrivate = { pushRoute(MainRouteSettingsPrivate) },
            onNavigateToBubble = { pushRoute(MainRouteSettingsBubble) },
            onSearchSettings = { pushRoute(MainRouteSettingsSearch) },
        )
    }

    entry<MainRouteSettingsSearch> {
        SettingsSearchRouteScreen(
            onBackClick = { onNavigateBack() },
            onOpenSetting = { id ->
                if (ReadSetting.fromId(id) != null) pushRoute(MainRouteSettingsReadTarget(id))
                else pushRoute(MainRouteSettingsTarget(id))
            },
        )
    }

    entry<MainRouteSettingsTarget> { route ->
        val item = SettingsSearchCatalog.find(route.settingId)
        if (item != null) SettingsSearchTargetScope(item) {
            SettingsDestinationContent(item.page, onNavigateBack)
        } else SettingsSearchRouteScreen(
            onBackClick = onNavigateBack,
            onOpenSetting = { id ->
                if (ReadSetting.fromId(id) != null) pushRoute(MainRouteSettingsReadTarget(id))
                else pushRoute(MainRouteSettingsTarget(id))
            },
        )
    }

    entry<MainRouteSettingsReadTarget> { route ->
        ReadConfigRouteScreen(
            onBackClick = { onNavigateBack() },
            focusSettingId = route.settingId,
        )
    }

    entry<MainRouteSettingsOther> {
        SettingsDestinationContent(SettingsSearchPage.Other, onNavigateBack)
    }

    entry<MainRouteSettingsRead> {
        SettingsDestinationContent(SettingsSearchPage.Reading, onNavigateBack)
    }

    entry<MainRouteSettingsManga> { route ->
        SettingsDestinationContent(
            SettingsSearchPage.Manga,
            onNavigateBack,
            startAtMangaTranslation = route.openTranslation,
        )
    }

    entry<MainRouteSettingsCover> {
        SettingsDestinationContent(SettingsSearchPage.Cover, onNavigateBack)
    }

    entry<MainRouteSettingsCoverAlbums> {
        CoverAlbumManageRouteScreen(onBackClick = { onNavigateBack() })
    }

    entry<MainRouteSettingsTheme> {
        SettingsDestinationContent(SettingsSearchPage.Theme, onNavigateBack, useNavigationRail = useRail)
    }

    entry<MainRouteSettingsBackup> {
        SettingsDestinationContent(SettingsSearchPage.Backup, onNavigateBack)
    }

    entry<MainRouteSettingsAi> {
        SettingsDestinationContent(SettingsSearchPage.Ai, onNavigateBack)
    }

    entry<MainRouteSettingsAiSummary> {
        SettingsDestinationContent(SettingsSearchPage.AiSummary, onNavigateBack)
    }

    entry<MainRouteSettingsAiPrompt> {
        SettingsDestinationContent(SettingsSearchPage.AiPrompt, onNavigateBack)
    }

    entry<MainRouteSettingsAiProviderEdit> { route ->
        AiProviderEditRouteScreen(
            providerId = route.providerId,
            onBackClick = { onNavigateBack() }
        )
    }

    entry<MainRouteAiChat> { route ->
        val readingContext = remember(route) {
            route.bookUrl?.takeIf { it.isNotBlank() }?.let { bookUrl ->
                AiChatReadingContext(
                    bookUrl = bookUrl,
                    bookName = route.bookName.orEmpty(),
                    bookAuthor = route.bookAuthor.orEmpty(),
                    chapterIndex = route.chapterIndex,
                    chapterTitle = route.chapterTitle.orEmpty()
                )
            }
        }
        AiChatRouteScreen(
            readingContext = readingContext,
            onBackClick = { onNavigateBack() },
            onOpenBookInfo = { book ->
                onNavigateToRoute(
                    MainRouteBookInfo(
                        name = book.name,
                        author = book.author,
                        bookUrl = book.bookUrl,
                        origin = book.origin,
                        coverPath = book.coverPath
                    )
                )
            }
        )
    }

    entry<MainRouteSettingsAiModelEdit> { route ->
        AiModelEditRouteScreen(
            providerId = route.providerId,
            modelProfileId = route.modelProfileId,
            onBackClick = { onNavigateBack() }
        )
    }

    entry<MainRouteSettingsDownloadCache> {
        SettingsDestinationContent(SettingsSearchPage.Download, onNavigateBack)
    }

    entry<MainRouteSettingsTranslation> {
        SettingsDestinationContent(SettingsSearchPage.Translation, onNavigateBack)
    }

    entry<MainRouteSettingsLabConfig> {
        SettingsDestinationContent(SettingsSearchPage.Lab, onNavigateBack)
    }

    entry<MainRouteSettingsPrivate> {
        SettingsDestinationContent(SettingsSearchPage.Private, onNavigateBack)
    }

    entry<MainRouteSettingsCustomTheme> {
        SettingsDestinationContent(SettingsSearchPage.CustomTheme, onNavigateBack)
    }

    entry<MainRouteSettingsThemeManage> {
        SettingsDestinationContent(SettingsSearchPage.ThemeManage, onNavigateBack)
    }

    entry<MainRouteSettingsBubble> {
        SettingsDestinationContent(SettingsSearchPage.Bubble, onNavigateBack)
    }

    entry<MainRouteImportLocal> {
        ImportBookRouteScreen(
            onBackClick = { onNavigateBack() }
        )
    }

    entry<MainRouteImportRemote> {
        RemoteBookRouteScreen(
            onBackClick = { onNavigateBack() }
        )
    }

    entry<MainRouteCache> { route ->
        BookshelfManageRouteScreen(
            groupId = route.groupId,
            onBackClick = { onNavigateBack() },
            onOpenBookInfo = { name, author, bookUrl ->
                onNavigateToRoute(
                    MainRouteBookInfo(
                        name = name,
                        author = author,
                        bookUrl = bookUrl
                    )
                )
            }
        )
    }

    entry<MainRouteBookCacheManage> {
        BookCacheManageRouteScreen(
            onBackClick = { onNavigateBack() }
        )
    }

    entry<MainRouteCacheMaintenance> {
        CacheMaintenanceRouteScreen(
            onBackClick = { onNavigateBack() },
            onOpenLocalBook = { onNavigateToRoute(MainRouteReadBook(bookUrl = it)) },
            onOpenPasswordSettings = { onNavigateToRoute(MainRouteSettingsPrivate) },
            onOpenRecoveredChapter = {
                onNavigateToRoute(MainRouteReadBook(
                    bookUrl = it.bookUrl, recoveredChapter = it.target, recoveredDigest = it.digest,
                    chapterIndex = it.target.index, chapterPos = 0, chapterChanged = true,
                ))
            },
        )
    }

    entry<MainRouteReadBook>(
        metadata = readerEntryMetadata(configuration.appShell.predictiveBackEnabled)
    ) { route ->
        // A legacy reading intent can carry a book URL or request the last-read book.
        // Resolve it before composing the text reader so it never starts a manga as text.
        var routeChecked by rememberSaveable(route) { mutableStateOf(false) }
        val isTopRoute = backStack.lastOrNull() == route
        LaunchedEffect(route, isTopRoute) {
            if (!isTopRoute || routeChecked) return@LaunchedEffect
            val book = if (route.bookUrl.isNullOrEmpty()) {
                bookRepository.getLastReadBookForReader()
            } else {
                bookRepository.getBook(route.bookUrl)
            }
            if (!MainNavigator.redirectLocalManga(backStack, route, book, navRouteTracker)) {
                routeChecked = true
            }
        }
        if (!routeChecked) return@entry

        PrivateReadGate(
            bookUrl = route.bookUrl,
            onExit = { exitReaderGate(backStack, route) },
            onOpenLocalPasswordSettings = { onNavigateToRoute(MainRouteSettingsPrivate) },
        ) {
            TrackReaderSharedTransition(readerTransitionState, route)
            ReaderPerfTrace.marker("nav.entry.begin")
            val readBookViewModel = koinViewModel<ReadBookViewModel>(
                key = "ReadBook:${route.bookUrl ?: "last-read"}"
            )
            ReaderPerfTrace.marker("nav.book-vm.ready")
            val readerSessionViewModel = koinViewModel<ReaderSessionViewModel>(
                key = "ReaderSession:${route.bookUrl ?: "last-read"}"
            )
            ReaderPerfTrace.marker("nav.viewmodels.ready")
            val controller = remember(readBookViewModel, readerSessionViewModel) {
                ReadBookController(
                    this@mainEntryProvider,
                    readBookViewModel,
                    readerSessionViewModel,
                    // 画布在首次组合就会请求分页，本路由要开哪本书必须随构造就位：
                    // 那期间 ReadBook 单例里可能还是上一本书的章节。
                    routeBookUrl = route.bookUrl,
                    canControlSystemBars = ::isForegroundReadBookHost,
                )
            }
            ReaderPerfTrace.marker("nav.controller.ready")
            val lifecycleOwner = LocalLifecycleOwner.current
            val initRequest = remember(route) {
                ReadBookInitRequest(
                    bookUrl = route.bookUrl,
                    inBookshelf = route.inBookshelf,
                    chapterChanged = route.chapterChanged,
                    recoveredChapter = route.recoveredChapter,
                    recoveredDigest = route.recoveredDigest,
                    chapterIndex = route.chapterIndex,
                    chapterPos = route.chapterPos,
                )
            }
            val effectsReady = remember(readBookViewModel) { CompletableDeferred<Unit>() }
            ConsumeBookPageResult(
                route,
                backStack.lastOrNull() == route,
                navRouteTracker
            ) { result ->
                effectsReady.await()
                when (result) {
                    is BookPageResult.ChapterSelected -> readBookViewModel.onIntent(
                        ReadBookIntent.OpenChapterResult(result.index, result.position)
                    )

                    is BookPageResult.TxtTocRuleChosen -> readBookViewModel.onIntent(
                        ReadBookIntent.TocRegexResult(result.rule)
                    )

                    is BookPageResult.SourceEdited -> readBookViewModel.onIntent(
                        ReadBookIntent.SourceEditResult(result.sourceUrl)
                    )
                    BookPageResult.RulesClosed -> readBookViewModel.onIntent(ReadBookIntent.ReplaceRuleResult)
                    else -> Unit
                }
            }
            val bookInfoResults by navRouteTracker.bookInfoResults.collectAsStateWithLifecycle()
            LaunchedEffect(bookInfoResults[route], backStack.lastOrNull()) {
                if (backStack.lastOrNull() == route && bookInfoResults.containsKey(route)) {
                    effectsReady.await()
                    navRouteTracker.takeBookInfoResult(route)?.let { deleted ->
                        readBookViewModel.onIntent(ReadBookIntent.BookInfoResult(deleted))
                    }
                }
            }
            val readerResumeState = remember(controller, lifecycleOwner) { booleanArrayOf(false) }
            val collectorReady = remember(readBookViewModel) { booleanArrayOf(false) }
            // 是否跟随朗读位置：用户手动翻页/跳章后为 false，此时回阅读界面不回拉可见页。
            val readAloudSessionStore: ReadAloudSessionStore = org.koin.compose.koinInject()
            val readAloudFollow = remember(readBookViewModel) { booleanArrayOf(true) }
            LaunchedEffect(readAloudSessionStore) {
                readAloudSessionStore.state
                    .map { it.followReadAloudPosition }
                    .distinctUntilChanged()
                    .collect { readAloudFollow[0] = it }
            }
            fun resumeReader() {
                if (readerResumeState[0]) return
                readerResumeState[0] = true
                controller.onResume()
                readBookViewModel.onIntent(ReadBookIntent.OnResume)
                // 回到阅读界面时把可见页对齐到当前朗读位置：朗读期间用户可能进听书页跳段/跳章，
                // 服务驱动的是内部页游标，可见页需要显式回位，否则停在离开时那一页。
                // 只在跟随状态下做（用户手动翻页脱离后不回拉），语义与「回到朗读位置」一致。
                if (ReadBook.isCurrentBookReadAloud && readAloudFollow[0]) {
                    readBookViewModel.onIntent(ReadBookIntent.BackToSpeakingPosition)
                }
            }

            fun pauseReader() {
                if (!readerResumeState[0]) return
                readerResumeState[0] = false
                readBookViewModel.onIntent(ReadBookIntent.OnPause)
                controller.onPause()
            }

            ReadBookRouteScreen(
                viewModel = readBookViewModel,
                readerSessionViewModel = readerSessionViewModel,
                host = controller,
                controller = controller,
                sharedTransitionScope = sharedTransitionScope.takeIf {
                    configuration.appShell.readerSharedElementEnabled
                },
                animatedVisibilityScope = LocalNavAnimatedContentScope.current,
                sharedCoverKey = route.sharedCoverKey,
                isTopRoute = (backStack.lastOrNull() as? MainRouteReadBook)?.let {
                    route.bookUrl == null || it.bookUrl == route.bookUrl
                } ?: false,
                onEffectsReady = { effectsReady.complete(Unit) },
                onOpenToc = { bookUrl, page -> onNavigateToRoute(MainRouteToc(bookUrl, page)) },
                onOpenTocRulePreview = { bookUrl, tocRegex ->
                    onNavigateToRoute(
                        MainRouteTxtTocRulePreview(bookUrl = bookUrl, currentTocRegex = tocRegex)
                    )
                },
                onOpenReplaceRule = { bookUrl, editor ->
                    onNavigateToRoute(editor?.let { MainRouteReplaceEdit(it) }
                        ?: MainRouteReplaceRules(bookUrl))
                },
                onOpenBookInfo = { name, author, bookUrl ->
                    onNavigateToRoute(
                        MainRouteBookInfo(
                            name, author, bookUrl,
                            openRequestId = System.nanoTime(),
                        )
                    )
                },
                onOpenSearch = { word, bookUrl, autoFocus ->
                    onNavigateToRoute(
                        MainRouteSearchContent(
                            bookUrl = bookUrl,
                            searchWord = word,
                            searchResultIndex = readBookViewModel.uiState.value.searchResultIndex,
                            autoFocus = autoFocus,
                        )
                    )
                },
                onOpenVoiceCasting = { bookUrl ->
                    onNavigateToRoute(MainRouteBookVoiceCasting(bookUrl))
                },
                onOpenAiChat = { bookUrl, bookName, bookAuthor, chapterIndex, chapterTitle ->
                    onNavigateToRoute(
                        MainRouteAiChat(
                            bookUrl = bookUrl,
                            bookName = bookName,
                            bookAuthor = bookAuthor,
                            chapterIndex = chapterIndex,
                            chapterTitle = chapterTitle,
                        )
                    )
                },
                onOpenReadAloudSubPage = { page ->
                    onNavigateToRoute(page.toMainRoute())
                },
                onOpenTtsEnginesAndVoices = {
                    onNavigateToRoute(MainRouteCloudTtsEngines(route.bookUrl))
                },
                onOpenTtsCache = {
                    onNavigateToRoute(MainRouteTtsCache)
                },
                onOpenSourceEdit = { sourceUrl ->
                    onNavigateToRoute(MainRouteBookSourceEditOverlay(sourceUrl))
                },
                // 阅读页里的「气泡管理」：push 设置子页，返回回到阅读界面（不要用 startActivity）
                onOpenBubbleManage = {
                    onNavigateToRoute(MainRouteSettingsBubble)
                },
                onNavigateBack = {
                    MainNavigator.navigateBack(
                        this@mainEntryProvider,
                        backStack,
                        navRouteTracker,
                        fromRoute = route,
                    )
                },
            )

            DisposableEffect(route, controller) {
                registerReadBookHost(route, controller)
                onDispose {
                    unregisterReadBookHost(route, controller)
                    navRouteTracker.onBackStackChanged(backStack)
                    setupSystemBar()
                }
            }

            DisposableEffect(controller, lifecycleOwner, route.readAloud) {
                controller.onClose = { onNavigateBack() }
                controller.onStartContentLoadFinish = {
                    if (route.readAloud) {
                        io.legado.app.model.ReadBook.readAloud()
                    }
                }

                val lifecycleObserver = LifecycleEventObserver { _, event ->
                    when (event) {
                        Lifecycle.Event.ON_RESUME -> {
                            if (collectorReady[0]) resumeReader()
                        }

                        Lifecycle.Event.ON_PAUSE -> pauseReader()
                        else -> Unit
                    }
                }
                lifecycleOwner.lifecycle.addObserver(lifecycleObserver)
                onDispose {
                    pauseReader()
                    readBookViewModel.onIntent(ReadBookIntent.OnDispose)
                    lifecycleOwner.lifecycle.removeObserver(lifecycleObserver)
                    controller.onClose = null
                    controller.clearTts()
                }
            }

            LaunchedEffect(route, readBookViewModel, lifecycleOwner) {
                // Resolving the book and applying its read style do not depend on launcher effects.
                // Start that I/O immediately; initData still waits below because it can emit effects.
                val initialBook = readBookViewModel.initReadBookConfig(initRequest)
                effectsReady.await()
                collectorReady[0] = true
                readBookViewModel.initData(initRequest, initialBook) {
                    readBookViewModel.markJustInitData()
                    controller.onRouteInitialized()
                    if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                        resumeReader()
                    }
                }
            }
        }
    }

    entry<MainRouteReadManga>(
        metadata = readerEntryMetadata(configuration.appShell.predictiveBackEnabled)
    ) { route ->
        PrivateReadGate(
            bookUrl = route.bookUrl,
            onExit = { exitReaderGate(backStack, route) },
            onOpenLocalPasswordSettings = { onNavigateToRoute(MainRouteSettingsPrivate) },
        ) {
            TrackReaderSharedTransition(readerTransitionState, route)
            val mangaViewModel = koinViewModel<MangaReaderViewModel>(
                key = "ReadManga:${route.bookUrl ?: "last-read"}",
            )
            ConsumeBookPageResult(route, backStack.lastOrNull() == route, navRouteTracker) { result ->
                when (result) {
                    is BookPageResult.ChapterSelected ->
                        mangaViewModel.onIntent(
                            MangaReaderIntent.OpenChapter(
                                result.index,
                                result.position
                            )
                        )

                    BookPageResult.BookDeleted -> MainNavigator.navigateBack(
                        this@mainEntryProvider, backStack, navRouteTracker, fromRoute = route,
                    )

                    else -> Unit
                }
            }
            MangaReaderRouteScreen(
                bookUrl = route.bookUrl,
                inBookshelf = route.inBookshelf,
                chapterChanged = route.chapterChanged,
                openRequestId = route.openRequestId,
                viewModel = mangaViewModel,
                onOpenMangaTranslationSettings = { pushRoute(MainRouteSettingsManga(openTranslation = true)) },
                onOpenToc = { bookUrl, page -> onNavigateToRoute(MainRouteToc(bookUrl, page)) },
                restoreSystemBarsVisible = configuration.appShell.showStatusBar,
                sharedTransitionScope = sharedTransitionScope.takeIf {
                    configuration.appShell.readerSharedElementEnabled
                },
                animatedVisibilityScope = LocalNavAnimatedContentScope.current,
                sharedCoverKey = route.sharedCoverKey,
                isTopRoute = backStack.lastOrNull() == route,
                onFinish = {
                    MainNavigator.navigateBack(
                        this@mainEntryProvider,
                        backStack,
                        navRouteTracker,
                        fromRoute = route,
                    )
                },
                onOpenBookInfo = { name, author, bookUrl ->
                    onNavigateToRoute(
                        MainRouteBookInfo(
                            name, author, bookUrl,
                            openRequestId = System.nanoTime(),
                        )
                    )
                },
                onOpenSourceLogin = { sourceUrl ->
                    onNavigateToRoute(MainRouteSourceLogin(SourceLoginType.BookSource, sourceUrl))
                },
                onOpenSourceEdit = { sourceUrl ->
                    onNavigateToRoute(MainRouteBookSourceEditOverlay(sourceUrl))
                },
                onOpenWebView = { title, url, sourceOrigin, sourceName, sourceType ->
                    onNavigateToRoute(
                        MainRouteWebView(title, url, sourceOrigin, sourceName, sourceType)
                    )
                },
            )
        }
    }

    entry<MainRouteVideoPlay> { route ->
        val bookUrl = route.bookUrl
        val rssArticle = route.rssLink?.let { link ->
            RssArticle(
                origin = route.rssOrigin.orEmpty(),
                sort = route.rssSort.orEmpty(),
                title = route.rssTitle.orEmpty(),
                link = link,
                type = 2,
            )
        }
        if (bookUrl == null && rssArticle == null) {
            LaunchedEffect(Unit) { onNavigateBack() }
        } else {
            // 播放页是栈底时（深链、恢复的栈）不能落到 navigateBack 的 finish() 分支：
            // 那会让「按返回」直接退出应用回到桌面。与朗读播放页入口保持一致，回落到主页。
            val exitVideoRoute: () -> Unit = {
                if (backStack.size > 1) {
                    MainNavigator.navigateBack(
                        this@mainEntryProvider,
                        backStack,
                        navRouteTracker,
                        fromRoute = route,
                    )
                } else {
                    backStack.clear()
                    backStack.add(MainRouteHome)
                }
            }
            // 与阅读器入口一致：未授权时播放器不会被组合，也就不会初始化或显示书名/章节名
            PrivateReadGate(
                bookUrl = bookUrl ?: rssArticle!!.link,
                onExit = exitVideoRoute,
                onOpenLocalPasswordSettings = {
                    onNavigateToRoute(MainRouteSettingsPrivate)
                },
            ) {
                VideoPlayerScreen(
                    bookUrl = bookUrl,
                    rssArticle = rssArticle,
                    onBack = exitVideoRoute,
                    onOpenSourceLogin = { sourceUrl ->
                        onNavigateToRoute(
                            MainRouteSourceLogin(SourceLoginType.BookSource, sourceUrl)
                        )
                    },
                    onOpenSourceEdit = { sourceUrl ->
                        onNavigateToRoute(MainRouteBookSourceEditOverlay(sourceUrl))
                    },
                )
            }
        }
    }

    entry<MainRouteReadAloudPlayer>(metadata = modalOverlayEntryMetadata()) {
        LaunchedEffect(Unit) {
            ReadAloudPlayerOverlayBus.request(PlaybackCapsuleState(source = PlaybackCapsuleSource.ReadAloud))
            if (backStack.size > 1) onNavigateBack() else backStack[0] = MainRouteHome
        }
    }

    // 兼容已保存的导航栈。新入口在 MainActivity 直接打开同窗口播放浮层。
    entry<MainRouteAudioPlay>(metadata = modalOverlayEntryMetadata()) { route ->
        LaunchedEffect(route) {
            ReadAloudPlayerOverlayBus.request(
                PlaybackCapsuleState(
                    source = PlaybackCapsuleSource.AudioBook,
                    bookUrl = route.bookUrl.orEmpty(),
                    inBookshelf = route.inBookshelf,
                )
            )
            if (backStack.size > 1) onNavigateBack() else backStack[0] = MainRouteHome
        }
    }

    entry<MainRouteSearchContent>(
        metadata = modalOverlayEntryMetadata()
    ) { route ->
        val viewModel = koinViewModel<SearchContentViewModel>(
            key = "SearchContent:${route.bookUrl}",
            parameters = { parametersOf(route) }
        )
        SearchContentRouteScreen(
            viewModel = viewModel,
            isTopRoute = backStack.lastOrNull() == route,
            autoFocus = route.autoFocus,
            onBack = { if (backStack.lastOrNull() == route) onNavigateBack() },
        )
    }

    entry<MainRouteSearch>(
        metadata = ListDetailSceneStrategy.dynamicPairKey() +
            ListDetailSceneStrategy.containerPane()
    ) { route ->
        val searchViewModel = koinViewModel<SearchViewModel>()

        LaunchedEffect(route.key, route.scopeRaw, searchViewModel) {
            searchViewModel.onIntent(
                SearchIntent.Initialize(
                    key = route.key,
                    scopeRaw = route.scopeRaw
                )
            )
        }

        val searchIsTop = backStack.lastOrNull() == route
        val searchOpenedInSplitPane =
            panesEnabled && backStack.size >= 2 && searchIsTop
        SearchRouteScreen(
            viewModel = searchViewModel,
            // 退出动画期间该 entry 仍会短暂参与组合，此时不能再把焦点/键盘拉回来。
            autoFocusEnabled = searchIsTop,
            autoFocusDelayMillis = if (searchOpenedInSplitPane) {
                PANE_EXPAND_DURATION_MILLIS + 40L
            } else 0L,
            onBack = { if (route in backStack) onNavigateBack() },
            onOpenBookInfo = { name, author, bookUrl, origin, coverPath, sharedCoverKey ->
                onNavigateToRoute(
                    MainRouteBookInfo(
                        name = name,
                        author = author,
                        bookUrl = bookUrl,
                        origin = origin,
                        coverPath = coverPath,
                        sharedCoverKey = sharedCoverKey
                    )
                )
            },
            onOpenSourceManage = {
                onNavigateToRoute(MainRouteBookSourceManage())
            },
            sharedTransitionScope = sharedTransitionScope,
            animatedVisibilityScope = LocalNavAnimatedContentScope.current,
        )
    }

    entry<MainRouteRssSort> { route ->
        RssSortRouteScreen(
            sourceUrl = route.sourceUrl,
            initialSortUrl = route.sortUrl,
            initialSearchKey = route.key,
            onBackClick = { onNavigateBack() },
            onSearch = { key ->
                onNavigateToRoute(
                    MainRouteRssSort(
                        sourceUrl = route.sourceUrl,
                        key = key
                    )
                )
            },
            onOpenRead = { title, origin, link, openUrl ->
                if (link?.contains("@js:") == true) {
                    onNavigateToRoute(
                        MainRouteRssSort(
                            sourceUrl = origin,
                            sortUrl = link
                        )
                    )
                } else {
                    onNavigateToRoute(
                        MainRouteRssRead(
                            title = title,
                            origin = origin,
                            link = link,
                            openUrl = openUrl
                        )
                    )
                }
            },
            onOpenVideoPlayer = { article ->
                onNavigateToRoute(
                    MainRouteVideoPlay(
                        rssOrigin = article.origin,
                        rssLink = article.link,
                        rssSort = article.sort,
                        rssTitle = article.title,
                    )
                )
            },
            onEditSource = { onNavigateToRoute(MainRouteRssSourceEdit(it)) },
            onLogin = {
                onNavigateToRoute(MainRouteSourceLogin(SourceLoginType.RssSource, it))
            },
        )
    }

    // 与内置浏览器一致：不覆盖宿主转场，交由 NavDisplay 的全局 transitionSpec 结算。
    entry<MainRouteRssRead> { route ->
        RssReadRouteScreen(
            title = route.title,
            origin = route.origin,
            link = route.link,
            openUrl = route.openUrl,
            startPage = route.startPage,
            onBackClick = { onNavigateBack() },
            onOpenArticles = { sortUrl, targetOrigin ->
                onNavigateToRoute(
                    MainRouteRssSort(
                        sourceUrl = targetOrigin ?: route.origin,
                        sortUrl = sortUrl
                    )
                )
            },
            onOpenVideoPlayer = { article ->
                onNavigateToRoute(
                    MainRouteVideoPlay(
                        rssOrigin = article.origin,
                        rssLink = article.link,
                        rssSort = article.sort,
                        rssTitle = article.title,
                    )
                )
            },
            onFullscreenChanged = { fullscreen ->
                updateRssReadFullscreen(route, fullscreen)
            },
        )
    }

    entry<MainRouteRssFavorites> {
        RssFavoritesRouteScreen(
            onBackClick = { onNavigateBack() },
            onOpenRead = { title, origin, link, openUrl ->
                onNavigateToRoute(
                    MainRouteRssRead(
                        title = title,
                        origin = origin,
                        link = link,
                        openUrl = openUrl
                    )
                )
            }
        )
    }

    entry<MainRouteRuleSub> {
        RuleSubRouteScreen(
            onBackClick = { onNavigateBack() },
            onImportBookSource = {
                onNavigateToRoute(MainRouteBookSourceManage(it))
            },
        )
    }

    entry<MainRouteReadRecord> {
        ReadRecordRouteScreen(
            onBackClick = { onNavigateBack() },
            onBookClick = { name, author ->
                lifecycleScope.launch {
                    val book = withContext(IO) {
                        io.legado.app.data.appDb.bookDao.getBook(name, author)
                    }
                    if (book != null) this@mainEntryProvider.startActivityForBook(book)
                    else {
                        onNavigateToRoute(MainRouteSearch(key = name))
                    }
                }
            },
            onSummaryClick = {
                onNavigateToRoute(MainRouteReadRecordOverview)
            }
        )
    }

    entry<MainRouteReadRecordOverview> {
        ReadRecordOverviewRouteScreen(
            onBackClick = { onNavigateBack() },
            onBookClick = { name, author ->
                lifecycleScope.launch {
                    val book = withContext(IO) {
                        io.legado.app.data.appDb.bookDao.getBook(name, author)
                    }
                    if (book != null) this@mainEntryProvider.startActivityForBook(book)
                    else {
                        onNavigateToRoute(MainRouteSearch(key = name))
                    }
                }
            }
        )
    }

    entry<MainRouteBookInfo>(
        metadata = bookInfoEntryMetadata(configuration.appShell.predictiveBackEnabled)
    ) { route ->
        val bookInfoViewModel = koinViewModel<BookInfoViewModel>(key = "BookInfo:${route.bookUrl}")
        ConsumeBookPageResult(route, backStack.lastOrNull() == route, navRouteTracker) { result ->
            when (result) {
                is BookPageResult.ChapterSelected -> bookInfoViewModel.onTocResult(
                    Triple(result.index, result.position, false)
                )

                BookPageResult.TocCancelled -> bookInfoViewModel.onTocResult(null)
                BookPageResult.InfoEdited -> bookInfoViewModel.onInfoEdited()
                else -> Unit
            }
        }
        BookInfoRouteScreen(
            bookUrl = route.bookUrl,
            name = route.name,
            author = route.author,
            origin = route.origin,
            coverPath = route.coverPath,
            viewModel = bookInfoViewModel,
            onOpenToc = { onNavigateToRoute(MainRouteToc(it)) },
            onOpenInfoEdit = { onNavigateToRoute(MainRouteBookInfoEdit(it)) },
            onBack = {
                MainNavigator.navigateBack(
                    this@mainEntryProvider,
                    backStack,
                    navRouteTracker,
                    fromRoute = route,
                )
            },
            onFinish = { resultCode, _ ->
                val parent = backStack.getOrNull(backStack.lastIndex - 1)
                val popped = MainNavigator.navigateBack(
                    this@mainEntryProvider,
                    backStack,
                    navRouteTracker,
                    fromRoute = route,
                )
                if (popped) {
                    if (parent is MainRouteReadBook) {
                        navRouteTracker.reportBookInfoResult(
                            parent,
                            resultCode == Activity.RESULT_OK
                        )
                    } else if (parent is MainRouteReadManga && resultCode == Activity.RESULT_OK) {
                        navRouteTracker.reportBookPageResult(parent, BookPageResult.BookDeleted)
                    }
                }
                popped
            },
            onOpenSearch = { keyword ->
                onNavigateToRoute(MainRouteSearch(key = keyword))
            },
            onOpenBookSourceEdit = { sourceUrl ->
                onNavigateToRoute(MainRouteBookSourceEdit(sourceUrl))
            },
            onOpenSourceLogin = { sourceUrl ->
                onNavigateToRoute(MainRouteSourceLogin(SourceLoginType.BookSource, sourceUrl))
            },
            // 私密内容需要本地密码：直接把人送到私密设置页，而不是只弹一句提示
            onOpenSettings = {
                onNavigateToRoute(MainRouteSettingsPrivate)
            },
            onOpenReader = { bookUrl, inBookshelf, chapterChanged ->
                onNavigateToRoute(
                    MainRouteReadBook(
                        bookUrl = bookUrl,
                        inBookshelf = inBookshelf,
                        chapterChanged = chapterChanged,
                        // 与详情页封面登记在同一个 key 上，封面才能从详情页继续飞进阅读页。
                        sharedCoverKey = route.sharedCoverKey ?: bookCoverSharedElementKey(bookUrl),
                    )
                )
            },
            onOpenRecoveredChapter = {
                onNavigateToRoute(MainRouteReadBook(
                    bookUrl = it.bookUrl, recoveredChapter = it.target, recoveredDigest = it.digest,
                    chapterIndex = it.target.index, chapterPos = 0, chapterChanged = true,
                ))
            },
            onOpenMangaReader = { bookUrl, inBookshelf, chapterChanged ->
                onNavigateToRoute(
                    MainRouteReadManga(
                        bookUrl = bookUrl,
                        inBookshelf = inBookshelf,
                        chapterChanged = chapterChanged,
                        openRequestId = System.nanoTime(),
                        sharedCoverKey = route.sharedCoverKey ?: bookCoverSharedElementKey(bookUrl),
                    )
                )
            },
            onOpenAudioPlay = { bookUrl, inBookshelf ->
                onNavigateToRoute(
                    MainRouteAudioPlay(
                        bookUrl = bookUrl,
                        inBookshelf = inBookshelf,
                        sharedCoverKey = bookInfoCoverSharedElementKey(
                            bookUrl,
                            route.openRequestId
                        ),
                    )
                )
            },
            onOpenVideoPlayer = { bookUrl, inBookshelf ->
                onNavigateToRoute(
                    MainRouteVideoPlay(
                        bookUrl = bookUrl,
                        inBookshelf = inBookshelf,
                    )
                )
            },
            onNavigateToBookInfo = { name, author, bookUrl, origin, coverPath ->
                onNavigateToRoute(MainRouteBookInfo(name, author, bookUrl, origin, coverPath))
            },
            onNavigateToExploreShow = { title, sourceUrl, exploreUrl, usePageParamFallback ->
                onNavigateToRoute(MainRouteExploreShow(title, sourceUrl, exploreUrl, usePageParamFallback))
            },
            onOpenCharacterDetail = { bookUrl, characterId ->
                onNavigateToRoute(MainRouteBookCharacterDetail(bookUrl, characterId))
            },
            onOpenCharacterNetwork = { bookUrl ->
                onNavigateToRoute(MainRouteBookCharacterNetwork(bookUrl))
            },
            onOpenCharacterList = { bookUrl ->
                onNavigateToRoute(MainRouteBookCharacterList(bookUrl))
            },
            onOpenKnowledgeList = { bookUrl ->
                onNavigateToRoute(MainRouteBookKnowledgeList(bookUrl))
            },
            onOpenEventList = { bookUrl ->
                onNavigateToRoute(MainRouteBookEventList(bookUrl))
            },
            sharedTransitionScope = sharedTransitionScope,
            animatedVisibilityScope = LocalNavAnimatedContentScope.current,
            sharedCoverKey = route.sharedCoverKey ?: bookCoverSharedElementKey(route.bookUrl),
        )
    }

    entry<MainRouteBookCharacterDetail> { route ->
        val context = LocalContext.current
        val scope = rememberCoroutineScope()
        var pendingAvatarUri by rememberSaveable { mutableStateOf<String?>(null) }
        val viewModel = koinViewModel<BookCharacterDetailViewModel>(
            key = "BookCharacterDetail:${route.bookUrl}:${route.characterId.orEmpty()}",
            parameters = { parametersOf(route.bookUrl, route.characterId) }
        )
        val state = viewModel.uiState.collectAsStateWithLifecycle().value
        val imagePicker = rememberLauncherForActivityResult(
            contract = ActivityResultContracts.OpenDocument()
        ) { uri ->
            pendingAvatarUri = uri?.toString()
        }
        var showAvatarSource by remember { mutableStateOf(false) }
        BookCharacterDetailScreen(
            state = state,
            onIntent = viewModel::onIntent,
            effects = viewModel.effects,
            onBack = { onNavigateBack() },
            onPickAvatar = { showAvatarSource = true },
        )
        // 头像有两种来源（本地文件 / 图片链接），选择器同时提供「编辑当前头像」重进裁剪。
        CharacterAvatarSourceSheet(
            show = showAvatarSource,
            onDismissRequest = { showAvatarSource = false },
            onPickLocal = {
                showAvatarSource = false
                imagePicker.launch(arrayOf("image/*"))
            },
            onUrl = { url ->
                showAvatarSource = false
                // 旧头像文件由 ViewModel 在落库成功后再删（见 save 的 avatarChanged 分支）：
                // 在这里删的话，用户不保存就退出，档案里留的是个已被删掉的地址。
                viewModel.onIntent(CharacterDetailIntent.SetAvatarUri(url))
            },
            hasAvatar = state.avatarUri.isNotBlank(),
            onEditAvatar = {
                showAvatarSource = false
                pendingAvatarUri = state.avatarUri
            },
        )
        CharacterAvatarCropDialog(
            sourceUri = pendingAvatarUri?.let(Uri::parse),
            onDismissRequest = { pendingAvatarUri = null },
            onConfirm = { crop ->
                val sourceUri =
                    pendingAvatarUri?.let(Uri::parse) ?: return@CharacterAvatarCropDialog
                pendingAvatarUri = null
                scope.launch {
                    runCatching {
                        withContext(IO) {
                            saveCharacterAvatar(context, sourceUri, crop)
                        }
                    }.onSuccess { avatarUri ->
                        deleteCharacterAvatar(context, state.avatarUri)
                        viewModel.onIntent(CharacterDetailIntent.SetAvatarUri(avatarUri))
                    }.onFailure {
                        context.toastOnUi(
                            it.localizedMessage ?: context.getString(R.string.save_failed)
                        )
                    }
                }
            },
        )
    }

    entry<MainRouteBookCharacterNetwork> { route ->
        val viewModel = koinViewModel<BookCharacterNetworkViewModel>(
            key = "BookCharacterNetwork:${route.bookUrl}",
            parameters = { parametersOf(route.bookUrl) }
        )
        BookCharacterNetworkScreen(
            state = viewModel.uiState.collectAsStateWithLifecycle().value,
            onIntent = viewModel::onIntent,
            effects = viewModel.effects,
            onBack = { onNavigateBack() },
            onOpenCharacterDetail = { characterId ->
                onNavigateToRoute(MainRouteBookCharacterDetail(route.bookUrl, characterId))
            },
            onRefresh = viewModel::refresh,
        )
    }

    entry<MainRouteBookCharacterList> { route ->
        val viewModel = koinViewModel<BookCharacterListViewModel>(
            key = "CharacterList:${route.bookUrl}",
            parameters = { parametersOf(route.bookUrl) }
        )
        BookCharacterListScreen(
            state = viewModel.uiState.collectAsStateWithLifecycle().value,
            onIntent = viewModel::onIntent,
            effects = viewModel.effects,
            onBack = { onNavigateBack() },
            onOpenDetail = { characterId ->
                onNavigateToRoute(MainRouteBookCharacterDetail(route.bookUrl, characterId))
            },
            onRefresh = viewModel::refresh,
        )
    }

    entry<MainRouteBookVoiceCasting> { route ->
        val viewModel = koinViewModel<BookVoiceCastingViewModel>(
            key = "BookVoiceCasting:${route.bookUrl}",
            parameters = { parametersOf(route.bookUrl) },
        )
        BookVoiceCastingScreen(
            state = viewModel.uiState.collectAsStateWithLifecycle().value,
            onIntent = viewModel::onIntent,
            effects = viewModel.effects,
            onBack = { onNavigateBack() },
            onManageCloudTts = { onNavigateToRoute(MainRouteCloudTtsEngines(route.bookUrl)) },
            onOpenCharacterDetail = { characterId ->
                onNavigateToRoute(MainRouteBookCharacterDetail(route.bookUrl, characterId))
            },
        )
    }

    entry<MainRouteCloudTtsEngines> { route ->
        val viewModel = koinViewModel<CloudTtsViewModel>()
        LaunchedEffect(route.bookUrl) {
            viewModel.onIntent(CloudTtsIntent.SetBookContext(route.bookUrl))
        }
        val context = LocalContext.current
        val importLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.OpenDocument()
        ) { uri -> uri?.let { viewModel.onIntent(CloudTtsIntent.ImportHttpTtsFileSelected(it)) } }
        val exportLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.CreateDocument("application/json")
        ) { uri -> uri?.let { viewModel.onIntent(CloudTtsIntent.ExportHttpTtsFileSelected(it)) } }
        LaunchedEffect(viewModel) {
            viewModel.effects.collectLatest { effect ->
                when (effect) {
                    CloudTtsEffect.OpenHttpTtsImportPicker -> importLauncher.launch(
                        arrayOf("application/json", "text/plain")
                    )

                    CloudTtsEffect.OpenHttpTtsExportPicker -> exportLauncher.launch("httpTTS.json")
                    is CloudTtsEffect.OpenHttpTtsLogin -> onNavigateToRoute(
                        MainRouteSourceLogin(
                            type = SourceLoginType.HttpTts,
                            sourceKey = effect.engineId.toString(),
                        )
                    )

                    else -> Unit
                }
            }
        }
        CloudTtsScreen(
            state = viewModel.uiState.collectAsStateWithLifecycle().value,
            onIntent = viewModel::onIntent,
            effects = viewModel.effects,
            onBack = { onNavigateBack() },
        )
    }

    entry<MainRouteTtsCache> {
        TtsCacheRouteScreen(
            onBackClick = { onNavigateBack() },
        )
    }

    entry<MainRouteBookKnowledgeList> { route ->
        val viewModel = koinViewModel<BookKnowledgeListViewModel>(
            key = "KnowledgeList:${route.bookUrl}",
            parameters = { parametersOf(route.bookUrl) }
        )
        BookKnowledgeListScreen(
            state = viewModel.uiState.collectAsStateWithLifecycle().value,
            onIntent = viewModel::onIntent,
            effects = viewModel.effects,
            onBack = { onNavigateBack() },
            onOpenDetail = { entryId ->
                onNavigateToRoute(MainRouteBookKnowledgeDetail(route.bookUrl, entryId))
            },
            onRefresh = viewModel::refresh,
        )
    }

    entry<MainRouteBookKnowledgeDetail> { route ->
        val viewModel = koinViewModel<BookKnowledgeDetailViewModel>(
            key = "KnowledgeDetail:${route.bookUrl}:${route.entryId.orEmpty()}",
            parameters = { parametersOf(route.bookUrl, route.entryId) }
        )
        BookKnowledgeDetailScreen(
            state = viewModel.uiState.collectAsStateWithLifecycle().value,
            onIntent = viewModel::onIntent,
            effects = viewModel.effects,
            onBack = { onNavigateBack() },
        )
    }

    entry<MainRouteBookEventList> { route ->
        val viewModel = koinViewModel<BookEventListViewModel>(
            key = "EventList:${route.bookUrl}",
            parameters = { parametersOf(route.bookUrl) }
        )
        BookEventListScreen(
            state = viewModel.uiState.collectAsStateWithLifecycle().value,
            onIntent = viewModel::onIntent,
            effects = viewModel.effects,
            onBack = { onNavigateBack() },
            onOpenDetail = { eventId ->
                onNavigateToRoute(MainRouteBookEventDetail(route.bookUrl, eventId))
            },
            onRefresh = viewModel::refresh,
        )
    }

    entry<MainRouteBookEventDetail> { route ->
        val viewModel = koinViewModel<BookEventDetailViewModel>(
            key = "EventDetail:${route.bookUrl}:${route.eventId.orEmpty()}",
            parameters = { parametersOf(route.bookUrl, route.eventId) }
        )
        BookEventDetailScreen(
            state = viewModel.uiState.collectAsStateWithLifecycle().value,
            onIntent = viewModel::onIntent,
            effects = viewModel.effects,
            onBack = { onNavigateBack() },
        )
    }

    entry<MainRouteExploreShow> { route ->
        val exploreViewModel = koinViewModel<ExploreShowViewModel>()

        LaunchedEffect(route.sourceUrl, route.exploreUrl, route.usePageParamFallback, exploreViewModel) {
            exploreViewModel.onIntent(
                ExploreShowIntent.InitData(route.sourceUrl, route.exploreUrl, route.usePageParamFallback)
            )
        }

        ExploreShowRouteScreen(
            viewModel = exploreViewModel,
            title = route.title ?: "探索",
            onBack = { onNavigateBack() },
            onBookClick = { book, sharedCoverKey ->
                onNavigateToRoute(
                    MainRouteBookInfo(
                        name = book.name,
                        author = book.author,
                        bookUrl = book.bookUrl,
                        origin = book.origin,
                        coverPath = book.coverUrl,
                        sharedCoverKey = sharedCoverKey
                    )
                )
            },
            sharedTransitionScope = sharedTransitionScope,
            animatedVisibilityScope = LocalNavAnimatedContentScope.current,
        )
    }

    entry<MainRouteHighlightTagRule> {
        HighlightTagRuleRouteScreen(
            onBackClick = { onNavigateBack() }
        )
    }

    // 以下三个原先各自是一个薄壳 Activity（只为 setContent 而存在）。改成普通目的地后，
    // 宽窗口下能与首页并排成右栏，也回到 NavDisplay 的统一转场里。

    entry<MainRouteDictRule> {
        DictRuleRouteScreen(onBackClick = { onNavigateBack() })
    }

    entry<MainRouteTxtTocRule> { route ->
        TxtRuleRouteScreen(
            initialRule = route.initialRule,
            // 选择模式：为打开它的目录页挑一条规则，选中即回传并退出。
            onPickRule = route.pickForBookUrl?.let {
                { rule ->
                    closeBookPage(backStack, route, BookPageResult.TxtTocRuleChosen(rule))
                }
            },
            onBackClick = { onNavigateBack() },
        )
    }

    entry<MainRouteTxtTocRulePreview> { route ->
        TxtTocRulePreviewRouteScreen(
            bookUrl = route.bookUrl,
            currentTocRegex = route.currentTocRegex,
            onBack = { onNavigateBack() },
            onApplyRule = { rule ->
                closeBookPage(backStack, route, BookPageResult.TxtTocRuleChosen(rule))
            },
            onOpenManagePage = { onNavigateToRoute(MainRouteTxtTocRule()) },
        )
    }

    entry<MainRouteAllBookmark> {
        AllBookmarkRouteScreen(onBack = { onNavigateBack() })
    }

    entry<MainRouteMultiRoleRule> {
        SettingsDestinationContent(SettingsSearchPage.ReadAloud, onNavigateBack)
    }

    entry<MainRouteCastCapsuleStyle> {
        CastCapsuleStyleRouteScreen(
            onBackClick = { onNavigateBack() },
        )
    }

    entry<MainRouteVoicePool> {
        VoicePoolRouteScreen(
            onBackClick = { onNavigateBack() }
        )
    }

    entry<MainRouteBgmPool> {
        BgmPoolRouteScreen(
            onBackClick = { onNavigateBack() }
        )
    }

    entry<MainRouteVoiceEffect> {
        VoiceEffectRouteScreen(
            onBackClick = { onNavigateBack() },
        )
    }

    entry<MainRouteMultiRoleRecognition> {
        MultiRoleRecognitionRouteScreen(
            onBackClick = { onNavigateBack() }
        )
    }

    entry<MainRouteRegexCastRule> {
        RegexCastRuleRouteScreen(
            onBackClick = { onNavigateBack() },
        )
    }

    entry<MainRouteAbout> {
        val viewModel = koinViewModel<AboutViewModel>()
        val context = LocalContext.current
        LaunchedEffect(viewModel) {
            viewModel.effects.collectLatest { effect ->
                when (effect) {
                    is AboutEffect.OpenUrl -> context.openUrl(effect.url)
                    is AboutEffect.ShowToast -> context.toastOnUi(effect.message)
                    is AboutEffect.StartDownload -> Download.start(
                        context,
                        effect.url,
                        effect.fileName
                    )
                }
            }
        }
        AboutScreen(
            state = viewModel.uiState.collectAsStateWithLifecycle().value,
            onIntent = viewModel::onIntent,
            onOpenLicenses = { onNavigateToRoute(MainRouteThirdPartyLicenses) },
            onBack = { onNavigateBack() },
        )
    }

    entry<MainRouteThirdPartyLicenses> {
        ThirdPartyLicensesScreen(onBack = { onNavigateBack() })
    }
}

/** 有声书的 Android 宿主动作；播放页与听书页共用同窗口形变组件。 */
@Composable
internal fun MainActivity.AudioPlayerMorphOverlay(
    bookUrl: String,
    inBookshelf: Boolean,
    morph: ReadAloudMorphState,
    visible: Boolean,
    awaitCapsuleAnchor: Boolean,
    predictiveBackEnabled: Boolean,
    onDismiss: () -> Unit,
) {
    // 浮层关闭后释放页面 VM；播放服务和会话继续保留，重新打开会重新同步书籍。
    val playerStoreOwner = remember {
        object : ViewModelStoreOwner {
            override val viewModelStore = ViewModelStore()
        }
    }
    DisposableEffect(playerStoreOwner) {
        onDispose { playerStoreOwner.viewModelStore.clear() }
    }
    val audioPlayViewModel = koinViewModel<AudioPlayViewModel>(
        key = "AudioPlay:${bookUrl}",
        viewModelStoreOwner = playerStoreOwner,
    )
    val lifecycleOwner = LocalLifecycleOwner.current
    val uiState by audioPlayViewModel.uiState.collectAsStateWithLifecycle()
    var showAudioChangeSource by remember { mutableStateOf(false) }
    val sourceEditResult = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        if (it.resultCode == Activity.RESULT_OK) {
            audioPlayViewModel.onIntent(AudioPlayIntent.SourceEdited)
        }
    }

    fun copyAudioPlayUrl() {
        AudioPlay.book?.let {
            SourceCallBack.callBackBtn(
                this@AudioPlayerMorphOverlay,
                SourceCallBack.CLICK_COPY_PLAY_URL,
                AudioPlay.bookSource,
                it,
                AudioPlay.durChapter,
                BookType.audio,
                result = AudioPlayService.url,
            ) {
                sendToClip(AudioPlayService.url)
            }
        }
    }

    fun finishAudioPlay() {
        if (AudioPlay.inBookshelf) {
            SourceCallBack.callBackBook(
                SourceCallBack.END_READ,
                AudioPlay.bookSource,
                AudioPlay.book,
                AudioPlay.durChapter
            )
        }
        onDismiss()
    }

    LaunchedEffect(bookUrl, inBookshelf, audioPlayViewModel) {
        audioPlayViewModel.onIntent(
            AudioPlayIntent.Init(bookUrl.orEmpty(), inBookshelf)
        )
    }
    DisposableEffect(audioPlayViewModel, lifecycleOwner) {
        MainActivity.hasActiveAudioPlayRoute = true
        this@AudioPlayerMorphOverlay.activeAudioPlayViewModel = audioPlayViewModel
        AudioPlay.register(this@AudioPlayerMorphOverlay)
        onDispose {
            AudioPlay.unregister(this@AudioPlayerMorphOverlay)
            if (this@AudioPlayerMorphOverlay.activeAudioPlayViewModel === audioPlayViewModel) {
                this@AudioPlayerMorphOverlay.activeAudioPlayViewModel = null
            }
            MainActivity.hasActiveAudioPlayRoute = false
        }
    }
    LaunchedEffect(audioPlayViewModel) {
        audioPlayViewModel.effects.collectLatest { effect ->
            when (effect) {
                is AudioPlayEffect.OpenChangeSource -> showAudioChangeSource = true

                is AudioPlayEffect.OpenLogin -> startActivity(
                    MainActivity.createSourceLoginIntent(
                        this@AudioPlayerMorphOverlay,
                        SourceLoginType.BookSource,
                        effect.sourceUrl
                    )
                )

                AudioPlayEffect.CopyPlayUrl -> copyAudioPlayUrl()
                is AudioPlayEffect.OpenEditSource -> sourceEditResult.launch(
                    MainActivity.createBookSourceEditIntent(
                        this@AudioPlayerMorphOverlay,
                        effect.sourceUrl
                    )
                )

                is AudioPlayEffect.ShowToast -> toastOnUi(effect.message)
                is AudioPlayEffect.OpenBookReader -> {
                    startActivity(
                        MainActivity.createReadBookIntent(
                            this@AudioPlayerMorphOverlay,
                            effect.bookUrl
                        )
                    )
                    onDismiss()
                }

                AudioPlayEffect.Finish -> {
                    if (!morph.hasCapsuleAnchors) {
                        val anchor = BookCoverMorphAnchors.get(bookUrl)
                        if (anchor != null && !anchor.bounds.isEmpty && isAnchorVisibleInScreen(
                                anchor.bounds,
                                morph.screenBounds
                            )
                        ) {
                            morph.reportBookCoverAnchor(anchor.bounds, anchor.cornerRadiusPx)
                        }
                    }
                    morph.animateTo(0f)
                    finishAudioPlay()
                }
            }
        }
    }
    val refreshAudioAnchor = {
        if (!morph.hasCapsuleAnchors) {
            val anchor = BookCoverMorphAnchors.get(bookUrl)
            if (anchor != null && !anchor.bounds.isEmpty && isAnchorVisibleInScreen(
                    anchor.bounds,
                    morph.screenBounds
                )
            ) {
                morph.reportBookCoverAnchor(anchor.bounds, anchor.cornerRadiusPx)
            }
        }
    }
    LaunchedEffect(bookUrl, visible) {
        if (visible && morph.progress.value == 0f) {
            refreshAudioAnchor()
        }
    }
    PlayerMorphHost(
        appearance = PlayerMorphAppearance(
            uiState.bookName, uiState.author, uiState.coverPath,
            uiState.sourceOrigin, uiState.bgMode,
        ),
        playerTheme = rememberPlayerThemeOverride(
            uiState.bookName, uiState.author, uiState.coverPath, uiState.sourceOrigin,
        ),
        morph = morph,
        visible = visible,
        awaitCapsuleAnchor = awaitCapsuleAnchor,
        predictiveBackEnabled = predictiveBackEnabled,
        verticalDragEnabled = true,
        onBeforeCollapse = refreshAudioAnchor,
        backEnabled = uiState.activeSheet == null && !showAudioChangeSource,
        onDismiss = ::finishAudioPlay,
    ) { onCollapse ->
        AudioPlayScreenContent(
            state = uiState,
            onIntent = audioPlayViewModel::onIntent,
            onBack = onCollapse,
        )
    }
    val audioBook = AudioPlay.book
    if (showAudioChangeSource && audioBook != null) {
        ChangeSourceSheet(
            show = true,
            oldBook = audioBook,
            onDismissRequest = { showAudioChangeSource = false },
            onReplace = { source, book, toc, _ ->
                audioPlayViewModel.changeTo(source, book, toc)
            },
            onAddAsNew = { book, toc ->
                audioPlayViewModel.addToBookshelf(book, toc)
            },
        )
    }
}

/** Shared host wiring keeps search visits on the same privacy gates, DI and callbacks as ordinary visits. */
@Composable
private fun MainEntryNavigation.SettingsDestinationContent(
    page: SettingsSearchPage,
    onNavigateBack: () -> Unit,
    startAtMangaTranslation: Boolean = false,
    useNavigationRail: Boolean = false,
) {
    when (page) {
        SettingsSearchPage.Reading -> {
            ReadConfigRouteScreen(onBackClick = { onNavigateBack() })
        }
        SettingsSearchPage.Theme -> {
            ThemeConfigRouteScreen(
                onBackClick = { onNavigateBack() },
                onNavigateToCustomTheme = { pushRoute(MainRouteSettingsCustomTheme) },
                onNavigateToThemeManage = { pushRoute(MainRouteSettingsThemeManage) },
                useNavigationRail = useNavigationRail,
            )
        }
        SettingsSearchPage.Other -> {
            OtherConfigRouteScreen(onBackClick = { onNavigateBack() })
        }
        SettingsSearchPage.Manga -> {
            val translationViewModel: MangaTranslationViewModel = koinViewModel(key = "manga-settings-translation")
            val translation by translationViewModel.uiState.collectAsStateWithLifecycle()
            LaunchedEffect(translationViewModel) { translationViewModel.onIntent(MangaTranslationIntent.BindGlobal) }
            MangaConfigRouteScreen(onBackClick = { onNavigateBack() },
                onOpenAiSettings = { pushRoute(MainRouteSettingsAi) },
                translationContent = { MangaTranslationGlobalSettingsContent(translation, translationViewModel::onIntent) },
                startAtTranslation = startAtMangaTranslation, translationReady = translation.loaded,
                onOpenCacheSettings = { pushRoute(MainRouteSettingsDownloadCache) })
        }
        SettingsSearchPage.ReadAloud -> {
            MultiRoleRuleRouteScreen(
                onBackClick = { onNavigateBack() },
                onNavigateToVoicePool = { pushRoute(MainRouteVoicePool) },
                onNavigateToBgmPool = { pushRoute(MainRouteBgmPool) },
                onNavigateToVoiceEffect = { pushRoute(MainRouteVoiceEffect) },
                onNavigateToCapsuleStyle = { pushRoute(MainRouteCastCapsuleStyle) },
                onNavigateToEngines = { pushRoute(MainRouteCloudTtsEngines()) },
                onNavigateToRecognition = { pushRoute(MainRouteMultiRoleRecognition) },
                onNavigateToRegexCast = { pushRoute(MainRouteRegexCastRule) },
            )
        }
        SettingsSearchPage.Cover -> {
            CoverConfigRouteScreen(
                onBackClick = { onNavigateBack() },
                onNavigateToCoverAlbums = {
                    pushRoute(MainRouteSettingsCoverAlbums)
                },
            )
        }
        SettingsSearchPage.Bubble -> {
            BubbleConfigRouteScreen(onBackClick = { onNavigateBack() })
        }
        SettingsSearchPage.Download -> {
            DownloadCacheConfigRouteScreen(
                onBackClick = { onNavigateBack() },
                onNavigateToMaintenance = { onNavigateToRoute(MainRouteCacheMaintenance) },
            )
        }
        SettingsSearchPage.Backup -> {
            BackupConfigRouteScreen(onBackClick = { onNavigateBack() })
        }
        SettingsSearchPage.Ai -> {
            AiConfigRouteScreen(
                onBackClick = { onNavigateBack() },
                onNavigateToProviderEdit = { providerId ->
                    pushRoute(MainRouteSettingsAiProviderEdit(providerId = providerId))
                },
                onNavigateToModelEdit = { providerId, modelProfileId ->
                    pushRoute(
                        MainRouteSettingsAiModelEdit(
                            providerId = providerId,
                            modelProfileId = modelProfileId
                        )
                    )
                },
                onNavigateToTranslation = { pushRoute(MainRouteSettingsTranslation) },
                onNavigateToAiSummary = { pushRoute(MainRouteSettingsAiSummary) },
                onNavigateToAiPrompt = { pushRoute(MainRouteSettingsAiPrompt) }
            )
        }
        SettingsSearchPage.Translation -> {
            TranslationConfigRouteScreen(
                onBackClick = { onNavigateBack() },
                onNavigateToAi = { pushRoute(MainRouteSettingsAi) }
            )
        }
        SettingsSearchPage.Private -> {
            // 隐私设置页可以关掉三种验证时机，所以进入前要求确认身份（生物或密码）。
            // 只校验、不授予：进来一次不该顺带解锁私密内容。
            PrivateVerifyGate(onCancel = { onNavigateBack() }) {
                PrivateConfigRouteScreen(onBackClick = { onNavigateBack() })
            }
        }
        SettingsSearchPage.Lab -> {
            LabConfigRouteScreen(onBackClick = { onNavigateBack() })
        }
        SettingsSearchPage.My -> {
            val context = LocalContext.current
            MyRouteScreen(
                onOpenSettings = { onNavigateToRoute(MainRouteSettings) },
                onNavigateToChat = { onNavigateToRoute(MainRouteAiChat()) },
                onNavigate = { event ->
                    when (event) {
                        PrefClickEvent.OpenBookCacheManage -> onNavigateToRoute(MainRouteBookCacheManage)
                        PrefClickEvent.OpenBookSourceManage -> onNavigateToRoute(MainRouteBookSourceManage())
                        PrefClickEvent.OpenReplaceRules -> onNavigateToRoute(MainRouteReplaceRules())
                        PrefClickEvent.OpenReadRecord -> onNavigateToRoute(MainRouteReadRecord)
                        PrefClickEvent.OpenHighlightTagRule -> onNavigateToRoute(MainRouteHighlightTagRule)
                        PrefClickEvent.OpenDictRule -> onNavigateToRoute(MainRouteDictRule)
                        PrefClickEvent.OpenTxtTocRule -> onNavigateToRoute(MainRouteTxtTocRule())
                        PrefClickEvent.OpenAllBookmark -> onNavigateToRoute(MainRouteAllBookmark)
                        PrefClickEvent.OpenAbout -> onNavigateToRoute(MainRouteAbout)
                        is PrefClickEvent.OpenUrl -> context.startActivity(
                            Intent(Intent.ACTION_VIEW, event.url.toUri())
                        )
                        is PrefClickEvent.CopyUrl -> context.sendToClip(event.url)
                        is PrefClickEvent.StartActivity -> context.startActivity(
                            Intent(context, event.destination).apply {
                                event.configTag?.let { putExtra("configTag", it) }
                            }
                        )
                        PrefClickEvent.ExitApp -> (context as? Activity)?.finish()
                        PrefClickEvent.ToggleWebService -> Unit
                    }
                },
                onBackClick = onNavigateBack,
            )
        }
        SettingsSearchPage.AiSummary -> {
            AiSummaryConfigRouteScreen(onBackClick = { onNavigateBack() })
        }
        SettingsSearchPage.AiPrompt -> {
            AiPromptConfigRouteScreen(onBackClick = { onNavigateBack() })
        }
        SettingsSearchPage.CustomTheme -> {
            CustomThemeRouteScreen(
                onBackClick = { onNavigateBack() }
            )
        }
        SettingsSearchPage.ThemeManage -> {
            ThemeManageRouteScreen(onBackClick = { onNavigateBack() })
        }
    }
}
