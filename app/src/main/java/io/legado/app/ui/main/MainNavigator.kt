package io.legado.app.ui.main

import android.app.Activity
import android.content.Intent
import androidx.navigation3.runtime.NavKey
import io.legado.app.data.entities.Book
import io.legado.app.feature.reader.platform.ReaderPerfTrace
import io.legado.app.help.book.isLocalManga
import io.legado.app.model.ReadBook
import io.legado.app.ui.rss.article.MainRouteRssSort
import io.legado.app.ui.rss.read.MainRouteRssRead
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

object MainNavigator {

    var backNavigationInProgress = false
        private set
    private val navigationScope by lazy(LazyThreadSafetyMode.NONE) {
        CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    }
    private var backNavigationResetJob: Job? = null

    fun navigateToRoute(
        backStack: MutableList<NavKey>,
        route: NavKey,
        resetToHome: Boolean = false,
    ) {
        navigateToRoute(backStack, route, null, resetToHome)
    }

    /**
     * [tracker] 非空时在同一调用里记录栈顶路由：Activity 级叠层（全局朗读胶囊）据此
     * 在导航发生的那一刻就重算显隐，而不是等 back stack 快照回灌后才被动刷新。
     */
    fun navigateToRoute(
        backStack: MutableList<NavKey>,
        route: NavKey,
        tracker: MainNavRouteTracker?,
        resetToHome: Boolean = false,
    ) {
        navigateToRouteInternal(backStack, route, tracker, resetToHome)
    }

    internal fun redirectLocalManga(
        backStack: MutableList<NavKey>,
        route: MainRouteReadBook,
        book: Book?,
        tracker: MainNavRouteTracker? = null,
    ): Boolean {
        if (book == null || !book.isLocalManga || backStack.lastOrNull() != route) return false
        val mangaRoute = MainRouteReadManga(
            bookUrl = book.bookUrl,
            inBookshelf = route.inBookshelf,
            chapterChanged = route.chapterChanged,
            openRequestId = System.nanoTime(),
            sharedCoverKey = route.sharedCoverKey,
        )
        if (backStack.any { it is MainRouteReadManga }) {
            backStack.removeAt(backStack.lastIndex)
            navigateToRoute(backStack, mangaRoute, tracker)
        } else {
            backStack[backStack.lastIndex] = mangaRoute
            tracker?.onBackStackChanged(backStack)
        }
        return true
    }

    private fun navigateToRouteInternal(
        backStack: MutableList<NavKey>,
        route: NavKey,
        tracker: MainNavRouteTracker?,
        resetToHome: Boolean,
    ) {
        if (resetToHome) {
            backStack.clear()
            backStack.add(MainRouteHome)
        }
        val currentRoute = backStack.lastOrNull()
        if (currentRoute == route) return

        // "Read" in a detail page opened by the reader returns to that existing session.
        if (route is MainRouteReadBook && currentRoute is MainRouteBookInfo) {
            val readerIndex = backStack.indexOfLast {
                it is MainRouteReadBook && it.bookUrl == route.bookUrl
            }
            if (readerIndex >= 0) {
                while (backStack.lastIndex > readerIndex) backStack.removeAt(backStack.lastIndex)
                if (route.chapterChanged) backStack[readerIndex] = route
                tracker?.onBackStackChanged(backStack)
                return
            }
        }

        if (route is MainRouteReadManga) {
            val existingReaderIndex = backStack.indexOfLast { it is MainRouteReadManga }
            if (existingReaderIndex >= 0) {
                while (backStack.lastIndex > existingReaderIndex) {
                    backStack.removeAt(backStack.lastIndex)
                }
                backStack[existingReaderIndex] = route
                return
            }
        }

        // 朗读通知的「回到正在读的书」不带 bookUrl（空即最后读过的那本），路由键和栈顶那份必然不相等。
        // 栈顶已经是阅读页时再压一份，返回就要连点同样多次才出得了阅读页，所以在这里收住不压栈。
        if (route is MainRouteReadBook &&
            currentRoute is MainRouteReadBook &&
            (route.bookUrl == null || route.bookUrl == currentRoute.bookUrl)
        ) return

        if (route is MainRouteReadBook) ReaderPerfTrace.marker("open.request")
        // 导航动画和阅读页组合要花几百毫秒, 这段时间足够把正文读出来并排版好
        if (route is MainRouteReadBook && !route.chapterChanged) {
            route.bookUrl?.let { ReadBook.prefetchForOpen(it) }
        }

        when (route) {
            MainRouteSettingsSearch,
            is MainRouteSettingsReadTarget,
            is MainRouteSettingsTarget -> backStack.add(route)

            is MainRouteToc,
            is MainRouteBookInfoEdit,
            is MainRouteReplaceRules,
            is MainRouteReplaceEdit -> backStack.add(route)
            is MainRouteSourceLogin -> {
                backStack.add(route)
            }

            is MainRouteWebView -> backStack.add(route)

            is MainRouteBookSourceManage,
            is MainRouteBookSourceEdit,
            is MainRouteBookSourceEditOverlay,
            MainRouteRssSourceManage,
            is MainRouteRssSourceEdit,
            is MainRouteBookSourceDebug,
            is MainRouteRssSourceDebug -> backStack.add(route)

            MainRouteReadAloudPlayer -> backStack.add(route)

            MainRouteHome -> {
                backStack.clear()
                backStack.add(MainRouteHome)
            }

            MainRouteSettings -> {
                if (currentRoute == MainRouteHome) {
                    backStack.add(MainRouteSettings)
                } else {
                    backStack.clear()
                    backStack.add(MainRouteHome)
                    backStack.add(MainRouteSettings)
                }
            }

            is MainRouteAiChat -> {
                if (
                    currentRoute == MainRouteSettingsAi ||
                    currentRoute == MainRouteHome ||
                    currentRoute is MainRouteReadBook ||
                    currentRoute is MainRouteReadManga
                ) {
                    backStack.add(route)
                } else {
                    backStack.clear()
                    backStack.add(MainRouteHome)
                    backStack.add(MainRouteSettings)
                    backStack.add(MainRouteSettingsAi)
                    backStack.add(route)
                }
            }

            MainRouteSettingsBackup -> {
                // 首页 WebDAV 卡片的「设置」直接进入备份设置；返回应回到首页而不是设置根页。
                // 从设置根页进入时仍保留设置页作为返回目标，其它深链再走原来的补栈逻辑。
                when (currentRoute) {
                    MainRouteSettingsBackup -> return
                    MainRouteHome,
                    MainRouteSettings -> backStack.add(route)

                    else -> {
                        backStack.clear()
                        backStack.add(MainRouteHome)
                        backStack.add(MainRouteSettings)
                        backStack.add(route)
                    }
                }
            }

            MainRouteSettingsOther,
            MainRouteSettingsRead,
            is MainRouteSettingsManga,
            MainRouteSettingsCover,
            MainRouteSettingsTheme,
            MainRouteSettingsAi,
            is MainRouteSettingsAiProviderEdit,
            is MainRouteSettingsAiModelEdit,
            MainRouteSettingsAiSummary,
            MainRouteSettingsAiPrompt,
            MainRouteSettingsCustomTheme,
            MainRouteSettingsThemeManage,
            MainRouteSettingsDownloadCache,
            MainRouteSettingsTranslation,
            MainRouteSettingsPrivate -> {
                backStack.clear()
                backStack.add(MainRouteHome)
                backStack.add(MainRouteSettings)
                backStack.add(route)
            }

            MainRouteImportLocal,
            MainRouteImportRemote,
            is MainRouteCache,
            MainRouteBookCacheManage,
            is MainRouteReadBook,
            is MainRouteReadManga -> {
                if (
                    currentRoute == MainRouteHome ||
                    currentRoute is MainRouteBookInfo
                ) {
                    backStack.add(route)
                } else {
                    backStack.clear()
                    backStack.add(MainRouteHome)
                    backStack.add(route)
                }
            }

            is MainRouteAudioPlay -> {
                // 播放器为单例语义：已在栈上（如通知栏再次进入）则替换，避免叠加多个播放界面
                val existingAudioIndex = backStack.indexOfLast { it is MainRouteAudioPlay }
                if (existingAudioIndex >= 0) {
                    while (backStack.lastIndex > existingAudioIndex) {
                        backStack.removeAt(backStack.lastIndex)
                    }
                    backStack[existingAudioIndex] = route
                } else if (
                    currentRoute == MainRouteHome ||
                    currentRoute is MainRouteBookInfo
                ) {
                    backStack.add(route)
                } else {
                    backStack.clear()
                    backStack.add(MainRouteHome)
                    backStack.add(route)
                }
            }

            is MainRouteVideoPlay -> {
                // 播放器为单例语义：已在栈上则替换，避免叠加多个播放界面
                val existingVideoIndex = backStack.indexOfLast { it is MainRouteVideoPlay }
                if (existingVideoIndex >= 0) {
                    while (backStack.lastIndex > existingVideoIndex) {
                        backStack.removeAt(backStack.lastIndex)
                    }
                    backStack[existingVideoIndex] = route
                } else if (
                    currentRoute == MainRouteHome ||
                    currentRoute is MainRouteBookInfo
                ) {
                    backStack.add(route)
                } else {
                    backStack.clear()
                    backStack.add(MainRouteHome)
                    backStack.add(route)
                }
            }

            is MainRouteSearchContent -> {
                backStack.add(route)
            }

            is MainRouteSearch -> {
                if (
                    currentRoute == MainRouteHome ||
                    currentRoute is MainRouteBookInfo ||
                    currentRoute is MainRouteExploreShow ||
                    currentRoute is MainRouteBookSourceManage ||
                    currentRoute is MainRouteSearch
                ) {
                    backStack.add(route)
                } else {
                    backStack.clear()
                    backStack.add(MainRouteHome)
                    backStack.add(route)
                }
            }

            is MainRouteBookInfo -> {
                if (
                    currentRoute == MainRouteHome ||
                    currentRoute is MainRouteSearch ||
                    currentRoute is MainRouteExploreShow ||
                    currentRoute is MainRouteBookInfo ||
                    currentRoute is MainRouteCache ||
                    currentRoute is MainRouteReadBook ||
                    currentRoute is MainRouteReadManga ||
                    currentRoute is MainRouteAiChat
                ) {
                    backStack.add(route)
                } else {
                    backStack.clear()
                    backStack.add(MainRouteHome)
                    backStack.add(route)
                }
            }

            is MainRouteBookCharacterDetail,
            is MainRouteBookCharacterNetwork,
            is MainRouteBookCharacterList,
            is MainRouteBookVoiceCasting,
            is MainRouteCloudTtsEngines,
            MainRouteTtsCache,
            is MainRouteBookKnowledgeList,
            is MainRouteBookKnowledgeDetail,
            is MainRouteBookEventList,
            is MainRouteBookEventDetail -> {
                if (
                    currentRoute is MainRouteBookInfo ||
                    currentRoute is MainRouteBookCharacterDetail ||
                    currentRoute is MainRouteBookCharacterNetwork ||
                    currentRoute is MainRouteBookCharacterList ||
                    currentRoute is MainRouteBookVoiceCasting ||
                    currentRoute is MainRouteCloudTtsEngines ||
                    currentRoute == MainRouteTtsCache ||
                    currentRoute is MainRouteBookKnowledgeList ||
                    currentRoute is MainRouteBookKnowledgeDetail ||
                    currentRoute is MainRouteBookEventList ||
                    currentRoute is MainRouteBookEventDetail ||
                    currentRoute is MainRouteReadBook ||
                    currentRoute is MainRouteReadManga
                ) {
                    backStack.add(route)
                } else {
                    backStack.clear()
                    backStack.add(MainRouteHome)
                    backStack.add(route)
                }
            }

            is MainRouteExploreShow -> {
                if (
                    currentRoute == MainRouteHome ||
                    currentRoute is MainRouteBookInfo ||
                    currentRoute is MainRouteSearch ||
                    currentRoute is MainRouteExploreShow
                ) {
                    backStack.add(route)
                } else {
                    backStack.clear()
                    backStack.add(MainRouteHome)
                    backStack.add(route)
                }
            }

            is MainRouteRssSort -> {
                if (
                    currentRoute == MainRouteHome ||
                    currentRoute is MainRouteRssSort ||
                    currentRoute is MainRouteRssRead
                ) {
                    backStack.add(route)
                } else {
                    backStack.clear()
                    backStack.add(MainRouteHome)
                    backStack.add(route)
                }
            }

            is MainRouteRssRead -> {
                if (
                    currentRoute == MainRouteHome ||
                    currentRoute is MainRouteRssSort ||
                    currentRoute is MainRouteRssRead
                ) {
                    backStack.add(route)
                } else {
                    backStack.clear()
                    backStack.add(MainRouteHome)
                    backStack.add(route)
                }
            }

            MainRouteRssFavorites,
            MainRouteRuleSub -> {
                if (currentRoute == MainRouteHome) {
                    backStack.add(route)
                } else {
                    backStack.clear()
                    backStack.add(MainRouteHome)
                    backStack.add(route)
                }
            }

            MainRouteHighlightTagRule,
            MainRouteDictRule,
            MainRouteAllBookmark,
            MainRouteMultiRoleRule,
            MainRouteReadRecord -> {
                if (currentRoute == MainRouteHome) {
                    backStack.add(route)
                } else {
                    backStack.clear()
                    backStack.add(MainRouteHome)
                    backStack.add(route)
                }
            }

            // 朗读设置的子页（设置 hub 与阅读界面朗读设置卡片两处入口）都只压栈、不清栈：
            // 从阅读界面进来要能直接返回阅读界面。
            // 段评气泡管理同理：阅读页「排版 → 正文」「气泡样式」面板里都能进来。
            MainRouteVoicePool,
            MainRouteBgmPool,
            MainRouteVoiceEffect,
            MainRouteCastCapsuleStyle,
            MainRouteRegexCastRule,
            MainRouteMultiRoleRecognition,
            MainRouteSettingsBubble -> backStack.add(route)

            MainRouteThirdPartyLicenses -> backStack.add(route)

            // 「设置 → 下载缓存设置」的子页。只压栈不清栈，返回时要回到下载缓存设置页。
            // navigateToRouteInternal 的 when 没有 else，漏注册会表现为点击入口完全无响应。
            MainRouteCacheMaintenance -> backStack.add(route)

            MainRouteAbout -> {
                if (currentRoute == MainRouteHome) {
                    backStack.add(route)
                } else {
                    backStack.clear()
                    backStack.add(MainRouteHome)
                    backStack.add(route)
                }
            }

            // TXT 目录规则列表与它的预览页既可以从首页进（管理模式），也可以是压在目录页 /
            // 阅读页之上的子页（选择 / 应用模式）。后者必须压栈，否则返回时下层页面被清掉，
            // 选中的规则也就没有父页面可以回传。
            is MainRouteTxtTocRule,
            is MainRouteTxtTocRulePreview -> {
                if (
                    currentRoute == MainRouteHome ||
                    currentRoute is MainRouteToc ||
                    currentRoute is MainRouteTxtTocRulePreview ||
                    currentRoute is MainRouteReadBook ||
                    currentRoute is MainRouteReadManga
                ) {
                    backStack.add(route)
                } else {
                    backStack.clear()
                    backStack.add(MainRouteHome)
                    backStack.add(route)
                }
            }

            MainRouteReadRecordOverview -> {
                if (currentRoute == MainRouteHome || currentRoute == MainRouteReadRecord) {
                    backStack.add(route)
                } else {
                    backStack.clear()
                    backStack.add(MainRouteHome)
                    backStack.add(route)
                }
            }
        }
        // 同步栈快照：Activity 级叠层（全局朗读胶囊）据此立刻重算显隐，不必等 back stack 回灌
        tracker?.onBackStackChanged(backStack)
    }

    fun navigateBack(
        activity: Activity,
        backStack: MutableList<NavKey>,
        tracker: MainNavRouteTracker? = null,
        fromRoute: NavKey? = null,
    ): Boolean {
        if (fromRoute != null) {
            if (backStack.lastOrNull() != fromRoute) {
                return false
            }
        } else if (backNavigationInProgress) {
            return false
        }
        if (backStack.size > 1) {
            backNavigationInProgress = true
            backStack.removeLastOrNull()
            tracker?.onBackStackChanged(backStack)
            return true
        } else {
            activity.finish()
            return true
        }
    }

    fun onBackStackChanged() {
        backNavigationResetJob?.cancel()
        backNavigationResetJob = navigationScope.launch {
            delay(100)
            backNavigationInProgress = false
        }
    }

    fun resolveStartRoute(intent: Intent?): NavKey {
        val route = intent?.getStringExtra(MainIntent.EXTRA_START_ROUTE)
        resolveRssStartRoute(route, intent)?.let { return it }
        return resolveStartRoute(route, intent)
    }

    private fun resolveRssStartRoute(route: String?, intent: Intent?): NavKey? {
        return when (route) {
            MainRouteConst.ROUTE_RSS_SORT -> {
                val sourceUrl = intent?.getStringExtra(MainIntent.EXTRA_RSS_SOURCE_URL)
                if (sourceUrl.isNullOrBlank()) {
                    null
                } else {
                    MainRouteRssSort(
                        sourceUrl = sourceUrl,
                        sortUrl = intent.getStringExtra(MainIntent.EXTRA_RSS_SORT_URL),
                        key = intent.getStringExtra(MainIntent.EXTRA_RSS_KEY)
                    )
                }
            }

            MainRouteConst.ROUTE_RSS_READ -> {
                val origin = intent?.getStringExtra(MainIntent.EXTRA_RSS_READ_ORIGIN)
                if (origin.isNullOrBlank()) {
                    null
                } else {
                    MainRouteRssRead(
                        title = intent.getStringExtra(MainIntent.EXTRA_RSS_READ_TITLE),
                        origin = origin,
                        link = intent.getStringExtra(MainIntent.EXTRA_RSS_READ_LINK),
                        openUrl = intent.getStringExtra(MainIntent.EXTRA_RSS_READ_OPEN_URL)
                    )
                }
            }

            MainRouteConst.ROUTE_RSS_FAVORITES -> MainRouteRssFavorites

            MainRouteConst.ROUTE_RULE_SUB -> MainRouteRuleSub

            else -> null
        }
    }

    private fun resolveStartRoute(route: String?, intent: Intent?): MainRoute {
        return when (route) {
            MainRouteConst.ROUTE_MAIN -> MainRouteHome
            MainRouteConst.ROUTE_SOURCE_LOGIN -> MainRouteSourceLogin(
                type = intent?.getStringExtra(MainIntent.EXTRA_SOURCE_LOGIN_TYPE)
                    ?.let { runCatching { io.legado.app.ui.login.SourceLoginType.valueOf(it) }.getOrNull() }
                    ?: io.legado.app.ui.login.SourceLoginType.BookSource,
                sourceKey = intent?.getStringExtra(MainIntent.EXTRA_SOURCE_LOGIN_KEY),
                bookUrl = intent?.getStringExtra(MainIntent.EXTRA_BOOK_URL),
            )

            MainRouteConst.ROUTE_WEB_VIEW -> intent?.getStringExtra(MainIntent.EXTRA_WEB_VIEW_URL)
                ?.takeIf { it.isNotBlank() }
                ?.let { url ->
                    MainRouteWebView(
                        title = intent.getStringExtra(MainIntent.EXTRA_WEB_VIEW_TITLE),
                        url = url,
                        sourceOrigin = intent.getStringExtra(MainIntent.EXTRA_WEB_VIEW_SOURCE_ORIGIN),
                        sourceName = intent.getStringExtra(MainIntent.EXTRA_WEB_VIEW_SOURCE_NAME),
                        sourceType = if (intent.hasExtra(MainIntent.EXTRA_WEB_VIEW_SOURCE_TYPE)) {
                            intent.getIntExtra(MainIntent.EXTRA_WEB_VIEW_SOURCE_TYPE, 0)
                        } else null,
                        sourceVerificationEnable = intent.getBooleanExtra(
                            MainIntent.EXTRA_WEB_VIEW_VERIFICATION, false
                        ),
                        refetchAfterSuccess = intent.getBooleanExtra(
                            MainIntent.EXTRA_WEB_VIEW_REFETCH, true
                        ),
                        html = intent.getStringExtra(MainIntent.EXTRA_WEB_VIEW_HTML),
                    )
                } ?: MainRouteHome

            MainRouteConst.ROUTE_BOOK_SOURCE_MANAGE -> MainRouteBookSourceManage(
                intent?.getStringExtra(MainIntent.EXTRA_BOOK_SOURCE_IMPORT)
            )
            MainRouteConst.ROUTE_BOOK_SOURCE_EDIT -> MainRouteBookSourceEdit(
                intent?.getStringExtra(MainIntent.EXTRA_SOURCE_URL)
            )

            MainRouteConst.ROUTE_RSS_SOURCE_MANAGE -> MainRouteRssSourceManage
            MainRouteConst.ROUTE_RSS_SOURCE_EDIT -> MainRouteRssSourceEdit(
                intent?.getStringExtra(MainIntent.EXTRA_SOURCE_URL)
            )

            MainRouteConst.ROUTE_BOOK_SOURCE_DEBUG -> MainRouteBookSourceDebug(
                intent?.getStringExtra(MainIntent.EXTRA_SOURCE_URL)
            )

            MainRouteConst.ROUTE_RSS_SOURCE_DEBUG -> MainRouteRssSourceDebug(
                intent?.getStringExtra(MainIntent.EXTRA_SOURCE_URL)
            )
            MainRouteConst.ROUTE_SETTINGS -> MainRouteSettings
            MainRouteConst.ROUTE_SETTINGS_OTHER -> MainRouteSettingsOther
            MainRouteConst.ROUTE_SETTINGS_READ -> MainRouteSettingsRead
            MainRouteConst.ROUTE_SETTINGS_MANGA -> MainRouteSettingsManga()
            MainRouteConst.ROUTE_SETTINGS_COVER -> MainRouteSettingsCover
            MainRouteConst.ROUTE_SETTINGS_THEME -> MainRouteSettingsTheme
            MainRouteConst.ROUTE_SETTINGS_BACKUP -> MainRouteSettingsBackup
            MainRouteConst.ROUTE_SETTINGS_AI -> MainRouteSettingsAi
            MainRouteConst.ROUTE_AI_CHAT -> MainRouteAiChat()
            MainRouteConst.ROUTE_SETTINGS_CUSTOM_THEME -> MainRouteSettingsCustomTheme
            MainRouteConst.ROUTE_SETTINGS_BUBBLE -> MainRouteSettingsBubble
            MainRouteConst.ROUTE_SETTINGS_PRIVATE -> MainRouteSettingsPrivate
            MainRouteConst.ROUTE_SETTINGS_LAB_CONFIG -> MainRouteSettingsLabConfig
            MainRouteConst.ROUTE_SETTINGS_DOWNLOAD_CACHE -> MainRouteSettingsDownloadCache
            MainRouteConst.ROUTE_SETTINGS_TRANSLATION -> MainRouteSettingsTranslation
            MainRouteConst.ROUTE_IMPORT_LOCAL -> MainRouteImportLocal
            MainRouteConst.ROUTE_IMPORT_REMOTE -> MainRouteImportRemote
            MainRouteConst.ROUTE_CACHE -> MainRouteCache(
                intent?.getLongExtra(
                    MainIntent.EXTRA_CACHE_GROUP_ID,
                    -1L
                ) ?: -1L
            )

            MainRouteConst.ROUTE_BOOK_CACHE_MANAGE -> MainRouteBookCacheManage
            MainRouteConst.ROUTE_READ_BOOK -> MainRouteReadBook(
                bookUrl = intent?.getStringExtra(MainIntent.EXTRA_BOOK_URL),
                readAloud = intent?.getBooleanExtra(MainIntent.EXTRA_READ_ALOUD, false) == true,
                inBookshelf = intent?.getBooleanExtra(MainIntent.EXTRA_IN_BOOKSHELF, true) != false,
                chapterChanged = intent?.getBooleanExtra(
                    MainIntent.EXTRA_CHAPTER_CHANGED,
                    false
                ) == true,
            )
            MainRouteConst.ROUTE_READ_MANGA -> MainRouteReadManga(
                bookUrl = intent?.getStringExtra(MainIntent.EXTRA_BOOK_URL),
                inBookshelf = intent?.getBooleanExtra(MainIntent.EXTRA_IN_BOOKSHELF, true) != false,
                chapterChanged = intent?.getBooleanExtra(
                    MainIntent.EXTRA_CHAPTER_CHANGED,
                    false,
                ) == true,
                openRequestId = System.nanoTime(),
            )
            MainRouteConst.ROUTE_AUDIO_PLAY -> MainRouteAudioPlay(
                bookUrl = intent?.getStringExtra(MainIntent.EXTRA_BOOK_URL),
                inBookshelf = intent?.getBooleanExtra(MainIntent.EXTRA_IN_BOOKSHELF, true) != false,
            )
            MainRouteConst.ROUTE_VIDEO_PLAY -> MainRouteVideoPlay(
                bookUrl = intent?.getStringExtra(MainIntent.EXTRA_BOOK_URL),
                inBookshelf = intent?.getBooleanExtra(MainIntent.EXTRA_IN_BOOKSHELF, true) != false,
            )
            MainRouteConst.ROUTE_SEARCH -> MainRouteSearch(
                key = intent?.getStringExtra(MainIntent.EXTRA_SEARCH_KEY),
                scopeRaw = intent?.getStringExtra(MainIntent.EXTRA_SEARCH_SCOPE)
            )

            MainRouteConst.ROUTE_BOOK_INFO -> intent?.getStringExtra(MainIntent.EXTRA_BOOK_URL)
                ?.takeIf { it.isNotBlank() }
                ?.let { bookUrl ->
                    MainRouteBookInfo(
                        name = intent.getStringExtra(MainIntent.EXTRA_BOOK_NAME),
                        author = intent.getStringExtra(MainIntent.EXTRA_BOOK_AUTHOR),
                        bookUrl = bookUrl,
                        origin = intent.getStringExtra(MainIntent.EXTRA_BOOK_ORIGIN),
                        coverPath = intent.getStringExtra(MainIntent.EXTRA_BOOK_COVER)
                    )
                } ?: MainRouteHome

            MainRouteConst.ROUTE_BOOK_CHARACTER_DETAIL -> intent?.getStringExtra(MainIntent.EXTRA_BOOK_URL)
                ?.takeIf { it.isNotBlank() }
                ?.let { bookUrl ->
                    MainRouteBookCharacterDetail(
                        bookUrl = bookUrl,
                        characterId = intent.getStringExtra(MainIntent.EXTRA_CHARACTER_ID),
                    )
                } ?: MainRouteHome

            MainRouteConst.ROUTE_BOOK_CHARACTER_NETWORK -> intent?.getStringExtra(MainIntent.EXTRA_BOOK_URL)
                ?.takeIf { it.isNotBlank() }
                ?.let { bookUrl ->
                    MainRouteBookCharacterNetwork(bookUrl = bookUrl)
                } ?: MainRouteHome

            MainRouteConst.ROUTE_BOOK_CHARACTER_LIST -> intent?.getStringExtra(MainIntent.EXTRA_BOOK_URL)
                ?.takeIf { it.isNotBlank() }
                ?.let { bookUrl ->
                    MainRouteBookCharacterList(bookUrl = bookUrl)
                } ?: MainRouteHome

            MainRouteConst.ROUTE_BOOK_KNOWLEDGE_LIST -> intent?.getStringExtra(MainIntent.EXTRA_BOOK_URL)
                ?.takeIf { it.isNotBlank() }
                ?.let { bookUrl ->
                    MainRouteBookKnowledgeList(bookUrl = bookUrl)
                } ?: MainRouteHome

            MainRouteConst.ROUTE_BOOK_KNOWLEDGE_DETAIL -> intent?.getStringExtra(MainIntent.EXTRA_BOOK_URL)
                ?.takeIf { it.isNotBlank() }
                ?.let { bookUrl ->
                    MainRouteBookKnowledgeDetail(
                        bookUrl = bookUrl,
                        entryId = intent.getStringExtra(MainIntent.EXTRA_ENTRY_ID),
                    )
                } ?: MainRouteHome

            MainRouteConst.ROUTE_BOOK_EVENT_LIST -> intent?.getStringExtra(MainIntent.EXTRA_BOOK_URL)
                ?.takeIf { it.isNotBlank() }
                ?.let { bookUrl ->
                    MainRouteBookEventList(bookUrl = bookUrl)
                } ?: MainRouteHome

            MainRouteConst.ROUTE_BOOK_EVENT_DETAIL -> intent?.getStringExtra(MainIntent.EXTRA_BOOK_URL)
                ?.takeIf { it.isNotBlank() }
                ?.let { bookUrl ->
                    MainRouteBookEventDetail(
                        bookUrl = bookUrl,
                        eventId = intent.getStringExtra(MainIntent.EXTRA_EVENT_ID),
                    )
                } ?: MainRouteHome

            MainRouteConst.ROUTE_EXPLORE_SHOW -> intent?.getStringExtra(MainIntent.EXTRA_SOURCE_URL)
                ?.takeIf { it.isNotBlank() }
                ?.let { sourceUrl ->
                    MainRouteExploreShow(
                        title = intent.getStringExtra(MainIntent.EXTRA_EXPLORE_NAME),
                        sourceUrl = sourceUrl,
                        exploreUrl = intent.getStringExtra(MainIntent.EXTRA_EXPLORE_URL),
                    )
                } ?: MainRouteHome

            MainRouteConst.ROUTE_ABOUT -> MainRouteAbout

            else -> MainRouteHome
        }
    }
}
