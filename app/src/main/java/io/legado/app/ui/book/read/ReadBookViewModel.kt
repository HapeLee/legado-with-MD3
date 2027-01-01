package io.legado.app.ui.book.read

import android.app.Application
import android.net.Uri
import android.speech.tts.TextToSpeech
import androidx.lifecycle.viewModelScope
import io.legado.app.BuildConfig
import io.legado.app.R
import io.legado.app.base.BaseViewModel
import io.legado.app.constant.AppLog
import io.legado.app.constant.BookType
import io.legado.app.constant.EventBus
import io.legado.app.constant.PreferKey
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookProgress
import io.legado.app.data.repository.BookRepository
import io.legado.app.data.repository.ChapterSourceRepository
import io.legado.app.data.repository.PreparedChapterSourceRestore
import io.legado.app.data.repository.BookSourceRepository
import io.legado.app.data.repository.BookmarkRepository
import io.legado.app.data.repository.HighlightRuleRepository
import io.legado.app.data.repository.HttpTtsRepository
import io.legado.app.data.repository.ReadAloudSettingsRepository
import io.legado.app.data.repository.ReadPreferences
import io.legado.app.data.repository.ReadRecordRepository
import io.legado.app.data.repository.ReadSettingsRepository
import io.legado.app.data.repository.ReplaceRuleRepository
import io.legado.app.data.repository.SettingsRepository
import io.legado.app.data.repository.UploadRepository
import io.legado.app.domain.gateway.AiArtifactGateway
import io.legado.app.domain.gateway.AiProfileGateway
import io.legado.app.domain.gateway.AiPromptPresetGateway
import io.legado.app.domain.gateway.AppShellSettingsGateway
import io.legado.app.domain.gateway.AppUiConfigurationGateway
import io.legado.app.domain.gateway.BackupSettingsGateway
import io.legado.app.domain.gateway.BookContentProcessGateway
import io.legado.app.domain.gateway.ChangeSourceSettingsGateway
import io.legado.app.domain.gateway.DownloadCacheSettingsGateway
import io.legado.app.domain.gateway.OtherSettingsGateway
import io.legado.app.domain.gateway.ReadStyleGateway
import io.legado.app.domain.gateway.ThemeSettingsGateway
import io.legado.app.domain.model.readaloud.ReadAloudSessionStatus
import io.legado.app.domain.model.readaloud.ReadAloudProgress
import io.legado.app.domain.model.settings.ReadAloudTimerMode
import io.legado.app.domain.usecase.AiTextFactoryUseCase
import io.legado.app.domain.usecase.ChangeBookSourceUseCase
import io.legado.app.ui.book.changesource.ChangeSourceSearchSessionManager
import io.legado.app.ui.book.changesource.ChapterSourceTarget
import io.legado.app.domain.usecase.CleanSelectedTextUseCase
import io.legado.app.domain.usecase.GenerateChapterSummaryUseCase
import io.legado.app.domain.usecase.GetReadingProgressUseCase
import io.legado.app.domain.usecase.RelocateMarkingTargetUseCase
import io.legado.app.domain.usecase.SaveBookContentProcessUseCase
import io.legado.app.domain.usecase.SaveMarkingUseCase
import io.legado.app.domain.usecase.SyncReadAloudVoicesUseCase
import io.legado.app.domain.usecase.UploadReadingProgressUseCase
import io.legado.app.domain.usecase.VerifyBookmarkTargetUseCase
import io.legado.app.exception.NoStackTraceException
import io.legado.app.feature.reader.core.navigation.ReaderChapterPagePosition
import io.legado.app.feature.reader.core.navigation.ReaderPageContext
import io.legado.app.help.book.BookHelp
import io.legado.app.help.book.ChapterSourceEditedException
import io.legado.app.help.book.ContentProcessor
import io.legado.app.help.book.isEpub
import io.legado.app.help.book.isLocal
import io.legado.app.help.book.isLocalTxt
import io.legado.app.help.book.isMarkdown
import io.legado.app.help.book.isMobi
import io.legado.app.help.book.removeType
import io.legado.app.help.config.ReadBookConfig
import io.legado.app.help.coroutine.Coroutine
import io.legado.app.help.source.getSourceType
import io.legado.app.model.ImageProvider
import io.legado.app.model.ReadAloud
import io.legado.app.model.ReadAloudSessionStore
import io.legado.app.model.ReadBook
import io.legado.app.model.ReaderSession
import io.legado.app.model.ReaderSessionEvent
import io.legado.app.model.SourceCallBack
import io.legado.app.model.analyzeRule.AnalyzeRule
import io.legado.app.model.analyzeRule.AnalyzeRule.Companion.setChapter
import io.legado.app.model.analyzeRule.AnalyzeRule.Companion.setCoroutineContext
import io.legado.app.model.reader.isPayable
import io.legado.app.model.translation.TranslationChapterStatus
import io.legado.app.model.translation.TranslationManager
import io.legado.app.service.BaseReadAloudService
import io.legado.app.ui.book.read.sheet.ReaderBookSheetTab
import io.legado.app.ui.book.searchContent.SearchResult
import io.legado.app.ui.dict.ColorDictApp
import io.legado.app.ui.dict.ColorDictGeometry
import io.legado.app.ui.dict.ColorDictProtocol
import io.legado.app.utils.GSON
import io.legado.app.utils.ImageSaveUtils
import io.legado.app.utils.NetworkUtils
import io.legado.app.utils.isAbsUrl
import io.legado.app.utils.isTrue
import io.legado.app.utils.openUrl
import io.legado.app.utils.toStringArray
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toImmutableMap
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val READER_SYNC_MIN_INTERVAL_MS = 250L

/**
 * 阅读界面 ViewModel — MVI/UDF 架构
 *
 * 实现 ReadBook.CallBack，桥接 ReadBook 单例回调到 StateFlow/Effect。
 * 保留 BaseViewModel 的 execute {} 模式用于后台任务。
 */
class ReadBookViewModel(
    application: Application,
    private val getReadingProgressUseCase: GetReadingProgressUseCase,
    private val uploadReadingProgressUseCase: UploadReadingProgressUseCase,
    val translateChapterUseCase: io.legado.app.domain.usecase.TranslateChapterUseCase,
    private val readSettingsRepository: ReadSettingsRepository,
    private val readBookStyleConfigRepository: ReadStyleGateway,
    private val readAloudSettingsRepository: ReadAloudSettingsRepository,
    private val localPreferencesRepository: SettingsRepository,
    private val highlightRuleRepository: HighlightRuleRepository,
    private val uploadRepository: UploadRepository,
    private val changeBookSourceUseCase: ChangeBookSourceUseCase,
    changeSourceSessions: ChangeSourceSearchSessionManager,
    private val generateChapterSummaryUseCase: GenerateChapterSummaryUseCase,
    private val cleanSelectedTextUseCase: CleanSelectedTextUseCase,
    private val aiTextFactoryUseCase: AiTextFactoryUseCase,
    private val saveBookContentProcessUseCase: SaveBookContentProcessUseCase,
    private val saveMarkingUseCase: SaveMarkingUseCase,
    private val verifyBookmarkTargetUseCase: VerifyBookmarkTargetUseCase,
    private val relocateMarkingTargetUseCase: RelocateMarkingTargetUseCase,
    private val bookContentProcessGateway: BookContentProcessGateway,
    private val aiArtifactGateway: AiArtifactGateway,
    private val aiPromptPresetGateway: AiPromptPresetGateway,
    private val aiProfileGateway: AiProfileGateway,
    private val syncReadAloudVoicesUseCase: SyncReadAloudVoicesUseCase,
    private val readAloudSessionStore: ReadAloudSessionStore,
    private val aiCastAssignUseCase: io.legado.app.help.readaloud.cast.AiCastAssignUseCase,
    private val aiSceneAssignUseCase: io.legado.app.help.readaloud.cast.AiSceneAssignUseCase,
    private val replaceRuleRepository: ReplaceRuleRepository,
    private val changeSourceSettingsGateway: ChangeSourceSettingsGateway,
    private val appShellSettingsGateway: AppShellSettingsGateway,
    private val appUiConfigurationGateway: AppUiConfigurationGateway,
    private val otherSettingsGateway: OtherSettingsGateway,
    private val downloadCacheSettingsGateway: DownloadCacheSettingsGateway,
    private val backupSettingsGateway: BackupSettingsGateway,
    private val themeSettingsGateway: ThemeSettingsGateway,
    private val httpTtsRepository: HttpTtsRepository,
    private val bookSourceRepository: BookSourceRepository,
    private val bookmarkRepository: BookmarkRepository,
    private val bookRepository: BookRepository,
    private val chapterSourceRepository: ChapterSourceRepository,
    private val readRecordRepository: ReadRecordRepository,
    private val readerSession: ReaderSession,
    orphanRecoveryGateway: io.legado.app.domain.gateway.OrphanCacheRecoveryGateway,
) : BaseViewModel(application) {
    // --- MVI State ---

    private val _uiState = MutableStateFlow(ReadBookUiState())
    val uiState = _uiState.asStateFlow()

    /**
     * 页眉页脚要烘进 `LegacyReaderPageDecorationFactory` decoration 的时钟与电量：
     * 只有 `ReadBookController` 直读，刷新由 `ReadBookEffect.UpTime` / `UpBattery`
     * 重发页窗驱动。不进 `uiState`——一次广播就重组整屏。
     */
    @Volatile
    var pageTime: String = ""
        private set
    @Volatile
    var pageBatteryPercent: Int = 0
        private set

    private val _effects = MutableSharedFlow<ReadBookEffect>(extraBufferCapacity = 16)
    val effects = _effects.asSharedFlow()
    private var composePagePosition: ReaderChapterPagePosition? = null
    @Volatile private var composePageContext: ReaderPageContext? = null
    private var composeProgressJob: Job? = null
    private var readBookSyncJob: Job? = null
    private var pendingChapterSourceRestore: PreparedChapterSourceRestore? = null
    private val _readAloudProgress = MutableStateFlow(currentReadAloudProgress())
    val readAloudProgress = _readAloudProgress.asStateFlow()

    private suspend fun emitEffectWhenSubscribed(effect: ReadBookEffect) {
        _effects.subscriptionCount.first { it > 0 }
        _effects.emit(effect)
    }

    /** 查询支持 ColorDict/GoldenDict 协议的已安装辞典应用，更新状态并返回。 */
    private suspend fun loadExternalDictApps(): List<ColorDictApp> {
        _uiState.update { it.copy(externalDictLoading = true) }
        val apps = withContext(IO) {
            ColorDictProtocol.queryApps(getApplication(), loadIcons = true)
        }
        _uiState.update {
            it.copy(externalDictApps = apps.toImmutableList(), externalDictLoading = false)
        }
        return apps
    }

    private fun externalDictGeometry(
        gravity: Int?,
        height: Int?,
        width: Int?,
    ): ColorDictGeometry? {
        if (gravity == null || height == null || width == null) return null
        return ColorDictGeometry(gravity = gravity, height = height, width = width)
    }
    /**
     * 书籍信息/目录有两种呈现：`useNewTocSheet` 开着时在阅读页内开 Sheet，
     * 否则按老路子发 Effect 开新页。两个入口的判断完全一致，合在一处，
     * 免得以后只改一边。
     */
    private fun openBookNavigation(
        tab: ReaderBookSheetTab,
        fallbackEffect: (Book) -> ReadBookEffect,
    ) {
        val book = ReadBook.book ?: return
        closeReadMenu()
        if (readSettingsRepository.currentSettings.useNewTocSheet) {
            _uiState.update { it.withSheet(ReadBookSheet.BookNavigation(tab)) }
        } else {
            _effects.tryEmit(fallbackEffect(book))
        }
    }
    private fun closeReadMenu() {
        _uiState.update { it.copy(menuState = ReadBookMenuState()) }
    }
    /**
     * 直接打开书籍详情（跳过阅读信息 Sheet，长按标题胶囊时使用）。
     */
    private fun openBookInfoDirect() {
        val book = ReadBook.book ?: return
        closeReadMenu()
        _effects.tryEmit(ReadBookEffect.OpenBookInfo(book.name, book.author, book.bookUrl))
    }
    // --- 正文处理域 ---

    private val contentProcessDelegate by lazy { ReadContentProcessDelegate(
        context = context,
        scope = viewModelScope,
        host = object : ReadContentProcessDelegate.Host {
            override fun showToast(message: String) {
                _effects.tryEmit(ReadBookEffect.ShowToast(message))
            }
        },
        bookContentProcessGateway = bookContentProcessGateway,
    ) }

    val contentProcessState get() = contentProcessDelegate.uiState
    // --- 划线/高亮笔记域：一次「选中 → 配置样式/备注 → 保存」的临时会话 ---

    private val markingDelegate by lazy { MarkingDelegate(
        scope = viewModelScope,
        context = context,
        highlightRuleRepository = highlightRuleRepository,
        saveMarkingUseCase = saveMarkingUseCase,
        host = object : MarkingDelegate.Host {
            override fun setActiveSheet(sheet: ReadBookSheet?) {
                _uiState.update { it.withSheet(sheet) }
            }

            override fun reloadCurrentChapter() {
                contentProcessDelegate.reloadCurrentChapterPreservingSnapshot()
            }

            override fun showToast(message: String) {
                _effects.tryEmit(ReadBookEffect.ShowToast(message))
            }
        },
    ) }

    val markingState get() = markingDelegate.uiState

    // --- 跳转校验域：书签/笔记跳转前比对源与章节标题 ---

    private val bookmarkNavigateDelegate by lazy { ReadBookmarkNavigateDelegate(
        scope = viewModelScope,
        bookRepository = bookRepository,
        verifyUseCase = verifyBookmarkTargetUseCase,
        relocateMarkingTargetUseCase = relocateMarkingTargetUseCase,
        readAloudSettingsGateway = readAloudSettingsRepository,
        host = object : ReadBookmarkNavigateDelegate.Host {
            override val pendingTarget: PendingBookmarkTarget?
                get() = _uiState.value.pendingBookmarkTarget

            override fun jumpToChapter(chapterIndex: Int, chapterPos: Int, fromInternalLink: Boolean) {
                onIntent(ReadBookIntent.DismissSheet)
                onIntent(ReadBookIntent.OpenChapterResult(chapterIndex, chapterPos, fromInternalLink))
            }

            override fun setPendingTarget(pending: PendingBookmarkTarget?) {
                _uiState.update { it.copy(pendingBookmarkTarget = pending) }
            }
        },
    ) }

    // --- AI 域（摘要 / 净化 / 重写 / 预设）---

    private val aiHost = object : ReadAiDelegate.Host {
        override val activeSheet: ReadBookSheet? get() = _uiState.value.activeSheet

        override val chapterName: String get() = _uiState.value.chapterName

        override fun setActiveSheet(sheet: ReadBookSheet?) {
            _uiState.update { it.withSheet(sheet) }
        }

        override fun closeReadMenu() {
            this@ReadBookViewModel.closeReadMenu()
        }

        override fun showToast(message: String) {
            _effects.tryEmit(ReadBookEffect.ShowToast(message))
        }

        override fun reloadChapterAfterContentProcessChanged(
            bookUrl: String,
            chapterIndex: Int,
        ) {
            contentProcessDelegate.reloadCurrentChapter(bookUrl, chapterIndex)
        }

        override suspend fun findChapter(bookUrl: String, chapterIndex: Int): BookChapter? =
            bookRepository.getChapter(bookUrl, chapterIndex)

        override suspend fun listChapters(bookUrl: String): List<BookChapter> =
            bookRepository.getChapters(bookUrl)

        override val translationStatus: TranslationChapterStatus
            get() = _uiState.value.translationStatus

        override fun updateTranslationStatus(status: TranslationChapterStatus) {
            _uiState.update { it.copy(translationStatus = status) }
        }
    }

    private val aiDelegate by lazy { ReadAiDelegate(
        context = context,
        scope = viewModelScope,
        host = aiHost,
        generateChapterSummaryUseCase = generateChapterSummaryUseCase,
        cleanSelectedTextUseCase = cleanSelectedTextUseCase,
        aiTextFactoryUseCase = aiTextFactoryUseCase,
        saveBookContentProcessUseCase = saveBookContentProcessUseCase,
        aiArtifactGateway = aiArtifactGateway,
        aiPromptPresetGateway = aiPromptPresetGateway,
    ) }

    val aiState get() = aiDelegate.uiState
    // --- 高亮规则域 ---

    private val highlightRuleDelegate by lazy { ReadHighlightRuleDelegate(
        context = context,
        scope = viewModelScope,
        host = object : ReadHighlightRuleDelegate.Host {
            override fun showToast(message: String) {
                _effects.tryEmit(ReadBookEffect.ShowToast(message))
            }

            override fun notifyRulesChanged() {
                _effects.tryEmit(
                    ReadBookEffect.UpdateReaderConfig(
                        setOf(
                            ConfigUpdateAction.UpdateChapterStyle,
                            ConfigUpdateAction.ReloadContent,
                        )
                    )
                )
            }
        },
        highlightRuleRepository = highlightRuleRepository,
        uploadRepository = uploadRepository,
    ) }

    val highlightRuleState get() = highlightRuleDelegate.uiState

    // --- 多角色分配域 ---

    private val readAloudCastDelegate by lazy { ReadAloudCastDelegate(
        context = context,
        scope = viewModelScope,
        aiCastUseCase = aiCastAssignUseCase,
        aiSceneUseCase = aiSceneAssignUseCase,
        reloadChapter = { contentProcessDelegate.reloadCurrentChapter() },
        sendIntent = { onIntent(it) },
        emitToast = { _effects.tryEmit(ReadBookEffect.ShowToast(it)) },
    ) }

    // --- 正文编辑域 ---

    private val contentEditDelegate by lazy { ReadContentEditDelegate(
        scope = viewModelScope,
        host = object : ReadContentEditDelegate.Host {
            override val currentCanvasPage: ReaderPageContext? get() = composePageContext
            override fun setActiveSheet(sheet: ReadBookSheet?) {
                _uiState.update { it.withSheet(sheet) }
            }

            override suspend fun findChapter(bookUrl: String, chapterIndex: Int): BookChapter? = bookRepository.getChapter(bookUrl, chapterIndex)
        },
        readSettingsRepository = readSettingsRepository,
    ) }

    val contentEditState get() = contentEditDelegate.uiState

    // --- 配置更新分发（无自持状态，menuConfig 仍在 ReadBookUiState）---

    private val configUpdateDelegate: ReadConfigUpdateDelegate = ReadConfigUpdateDelegate(
        scope = viewModelScope,
        host = object : ReadConfigUpdateDelegate.Host {
            override val menuConfig: ReadMenuConfig get() = _uiState.value.menuConfig

            override fun updateMenuConfig(transform: (ReadMenuConfig) -> ReadMenuConfig) {
                _uiState.update { it.copy(menuConfig = transform(it.menuConfig)) }
            }

            override fun refreshConfigSnapshots() {
                rebuildReadConfigSnapshots()
            }

            override fun emitEffect(effect: ReadBookEffect) {
                _effects.tryEmit(effect)
            }

            override fun resetDayNightReminderDismissal() {
                styleDelegate.resetDayNightReminderDismissal()
            }
        },
        readSettingsRepository = readSettingsRepository,
        readBookStyleConfigRepository = readBookStyleConfigRepository,
    )

    // --- 书签域（无自持状态，草稿随 ReadBookSheet.Bookmark 走）---

    private val bookmarkDelegate by lazy { ReadBookmarkDelegate(
        scope = viewModelScope,
        host = object : ReadBookmarkDelegate.Host {
            override val currentCanvasPage: ReaderPageContext? get() = composePageContext

            override fun setActiveSheet(sheet: ReadBookSheet?) = _uiState.update {
                it.copy(menuState = ReadBookMenuState()).withSheet(sheet)
            }

            override fun emitEffect(effect: ReadBookEffect) { _effects.tryEmit(effect) }
        },
        bookmarkRepository = bookmarkRepository,
        bookKey = _uiState.map { it.book?.let { book -> book.name to book.author } },
    ) }

    private val readRecordAliasDelegate by lazy { ReadRecordAliasDelegate(
        viewModelScope, localPreferencesRepository, readRecordRepository,
        { _uiState.value.activeDialog != null },
        { book, time -> _uiState.update { it.copy(activeDialog = ReadBookDialog.ReadRecordAliasConflict(book.name, book.author, time)) } },
        { _uiState.update { it.copy(activeDialog = null) } },
    ) }
    // --- 开书 / 目录 / 换源 / 进度同步域（无自持状态，isInitFinish 仍在 UiState）---

    private val loadDelegate: ReadBookLoadDelegate = ReadBookLoadDelegate(
        context = context,
        orphanRecoveryGateway = orphanRecoveryGateway,
        scope = viewModelScope,
        host = object : ReadBookLoadDelegate.Host {
            override var justInitData: Boolean
                get() = this@ReadBookViewModel.justInitData
                set(value) {
                    this@ReadBookViewModel.justInitData = value
                }

            override fun setInitFinish() {
                _uiState.update { it.copy(isInitFinish = true) }
            }

            override fun emitEffect(effect: ReadBookEffect) {
                _effects.tryEmit(effect)
            }

            override fun sureNewProgress(progress: BookProgress) {
                this@ReadBookViewModel.sureNewProgress(progress)
            }

            override fun requestBooksDirPicker(reloadChapterList: Boolean) {
                this@ReadBookViewModel.requestBooksDirPicker(reloadChapterList)
            }

            override suspend fun syncReadPreferencesSnapshot() {
                this@ReadBookViewModel.syncReadPreferencesSnapshot()
            }

            override fun openChapter(index: Int, durChapterPos: Int) {
                this@ReadBookViewModel.openChapter(index, durChapterPos)
            }

            /**
             * 打开书籍时检查旧版作者为空的阅读记录。
             * 已有持久化决定时自动处理，否则暂存候选记录并弹出确认框。
             */
            override suspend fun checkReadRecordAlias(book: Book) = readRecordAliasDelegate.check(book)
        },
        bookRepository = bookRepository,
        bookSourceRepository = bookSourceRepository,
        readSettingsRepository = readSettingsRepository,
        backupSettingsGateway = backupSettingsGateway,
        changeSourceSettingsGateway = changeSourceSettingsGateway,
        downloadCacheSettingsGateway = downloadCacheSettingsGateway,
        changeBookSourceUseCase = changeBookSourceUseCase,
        changeSourceSessions = changeSourceSessions,
        getReadingProgressUseCase = getReadingProgressUseCase,
        uploadReadingProgressUseCase = uploadReadingProgressUseCase,
    )

    // --- 阅读样式域（无自持状态，styleConfig / activeReminder / eyeProtection 仍在 UiState）---

    private val styleDelegate: ReadStyleDelegate = ReadStyleDelegate(
        context = context,
        scope = viewModelScope,
        host = object : ReadStyleDelegate.Host {
            override val uiState: ReadBookUiState get() = _uiState.value

            override val isNightTheme: Boolean get() = isNightTheme()

            override fun updateState(transform: (ReadBookUiState) -> ReadBookUiState) {
                _uiState.update(transform)
            }

            override fun emitEffect(effect: ReadBookEffect) {
                _effects.tryEmit(effect)
            }

            override fun applyConfigUpdate(update: ConfigUpdate) {
                configUpdateDelegate.handle(update)
            }
        },
        readSettingsRepository = readSettingsRepository,
        readStyleGateway = readBookStyleConfigRepository,
        appShellSettingsGateway = appShellSettingsGateway,
        themeSettingsGateway = themeSettingsGateway,
    )

    /** 自定义书签角标（拷贝落盘 + 刷新角标），独立于样式域的小委托。 */
    private val bookmarkBadgeDelegate by lazy { BookmarkBadgeDelegate(
        scope = viewModelScope,
        context = context,
        readSettingsRepository = readSettingsRepository,
        emitEffect = _effects::tryEmit,
    ) }

    /** 日夜切换冷却期内不再弹提醒；光线传感器回调在 RouteScreen 里先问这个再发 intent。 */
    fun isDayNightSwitchCoolingDown(): Boolean = styleDelegate.isDayNightSwitchCoolingDown()

    // --- 朗读域（无自持状态，朗读设置字段仍在 ReadBookUiState）---

    private val readAloudDelegate by lazy { ReadAloudDelegate(
        context = context,
        scope = viewModelScope,
        host = object : ReadAloudDelegate.Host {
            override val uiState: ReadBookUiState get() = _uiState.value

            override val preDownloadNum: Int get() = _readPreferences.value.preDownloadNum

            override val systemTtsEngines: List<TextToSpeech.EngineInfo> get() = sysEngines

            override fun updateState(transform: (ReadBookUiState) -> ReadBookUiState) {
                _uiState.update(transform)
            }

            override fun emitEffect(effect: ReadBookEffect) {
                _effects.tryEmit(effect)
            }

            override suspend fun emitEffectAwait(effect: ReadBookEffect) {
                _effects.emit(effect)
            }

            override fun openReadMenuRoute(route: ReadBookMenuRoute) {
                this@ReadBookViewModel.openReadMenuRoute(route)
            }

            override fun publishReadAloudProgress(progress: ReadAloudProgress) {
                _readAloudProgress.value = progress
            }
        },
        readSettingsRepository = readSettingsRepository,
        readAloudSettingsRepository = readAloudSettingsRepository,
        readAloudSessionStore = readAloudSessionStore,
        httpTtsRepository = httpTtsRepository,
        aiProfileGateway = aiProfileGateway,
        syncReadAloudVoicesUseCase = syncReadAloudVoicesUseCase,
    ) }

    // --- 菜单按钮配置域（无自持状态，按钮列表仍在 menuConfig）---

    private val buttonConfigDelegate by lazy { ReadButtonConfigDelegate(
        context = context,
        scope = viewModelScope,
        readSettingsRepository = readSettingsRepository,
        host = object : ReadButtonConfigDelegate.Host {
            override fun updateMenuConfig(transform: (ReadMenuConfig) -> ReadMenuConfig) {
                _uiState.update { it.copy(menuConfig = transform(it.menuConfig)) }
            }

            override fun applyConfigUpdate(update: ConfigUpdate) {
                configUpdateDelegate.handle(update)
            }
        },
    ) }

    // --- 净化规则域（无自持状态，规则列表仍在 uiState.allReplaceRules）---

    private val replaceRuleDelegate = ReadReplaceRuleDelegate(
        scope = viewModelScope,
        replaceRuleRepository = replaceRuleRepository,
        host = object : ReadReplaceRuleDelegate.Host {
            override fun updateAllReplaceRules(rules: List<ReplaceRuleItemUi>) {
                _uiState.update { it.copy(allReplaceRules = rules.toImmutableList()) }
            }

            override fun updateUseReplaceRule(enabled: Boolean) {
                _uiState.update {
                    it.copy(useReplaceRule = enabled, replaceRuleEnabled = enabled)
                }
            }
        },
    )

    private val sysEngines: List<TextToSpeech.EngineInfo> by lazy {
        val tts = TextToSpeech(context, null)
        val engines = tts.engines
        tts.shutdown()
        engines
    }

    private val _readPreferences = MutableStateFlow(ReadPreferences())
    val readPreferences = _readPreferences.asStateFlow()

    private val _seekState = MutableStateFlow(ReadSeekUiState())

    /** 见 [ReadSeekUiState]：底栏进度条/锚点胶囊专用，翻页与拖动每刷新一次都不该重组整屏。 */
    val seekState = _seekState.asStateFlow()

    private var pendingBooksDirReloadChapterList: Boolean = false
    private var deferredReaderFeaturesStarted = false

    val isInitFinish: Boolean get() = _uiState.value.isInitFinish

    private fun isNightTheme(): Boolean =
        appUiConfigurationGateway.currentConfiguration.isDarkTheme

    fun setAutoPage(active: Boolean) {
        _uiState.update { it.copy(isAutoPage = active) }
    }

    fun setTextSelectMenuConfig(value: String) = viewModelScope.launch {
        readSettingsRepository.update { it.copy(textSelectMenuConfig = value) }
    }

    /** 云端进度同步域；投影目标 isReadingProgressSyncConfigured 仍留在 UiState 供菜单读。 */
    private val readingProgressSyncDelegate by lazy {
        ReadingProgressSyncDelegate(
            context, viewModelScope, getReadingProgressUseCase,
            onSyncConfigured = { c -> _uiState.update { it.copy(isReadingProgressSyncConfigured = c) } },
            onConfirmSync = { p -> _uiState.update { it.copy(activeDialog = ReadBookDialog.SureSyncProgress(p)) } },
            onApplyProgress = ReadBook::setProgress,
            onToast = { _effects.tryEmit(ReadBookEffect.ShowToast(it)) },
        )
    }

    /** 离线缓存域；范围预览是弹窗瞬态，仍留在 UiState（同 pendingBookmarkTarget）。 */
    private val cacheDelegate by lazy {
        ReadBookCacheDelegate(
            context, viewModelScope, bookRepository,
            emit = { _effects.tryEmit(it) },
            onPreview = { preview -> _uiState.update { it.copy(cacheRangePreview = preview) } },
        )
    }

    init {
        // 订阅必须早于 attach()：会话事件用 tryEmit 投递，没有订阅者会被丢弃。
        // viewModelScope 是 Main.immediate，VM 在主线程构造，故 launch 会同步跑到
        // collect 的挂起点——本行返回时订阅者已注册。
        collectReaderSessionEvents()
        readerSession.attach()
        collectReadPreferences()
        styleDelegate.collectEyeProtectionSettings()
        collectEventBus()
        collectReaderSession()
        collectReadStyle()
        readingProgressSyncDelegate.start()
        replaceRuleDelegate.start()
    }

    /** Starts non-renderer features only after navigation/shared-bounds animation is idle. */
    fun onReaderEntranceSettled() {
        if (deferredReaderFeaturesStarted) return
        deferredReaderFeaturesStarted = true
        buttonConfigDelegate.refresh()
        readAloudDelegate.collectPreferences()
        bookmarkDelegate.start()
        execute { readAloudDelegate.syncConfiguredTtsVoices() }
    }

    /**
     * 消费 [ReadStyleGateway.state]：排版配置的唯一变更通知。
     *
     * 排版底座 `ReadBookConfig.Config` 是可变全局、无 flow，UiState 里的
     * [ReadBookStyleConfig] / [ReadSheetConfigUiState] 两份快照由 gateway 的
     * `publishState()` 统一驱动重建：写入必经 gateway，gateway 必发 state，这里必然重建两份快照；
     * 新增写入路径若绕过 gateway，就必须自行触发重建，否则快照是旧值。
     *
     * 全 VM 只允许三处重建触发，删任何一处前先确认其路径已被其余覆盖：
     * 1. 本 collector——一切经 gateway 的排版写入（编辑/预设/删除/导入，repository 必 publishState）；
     * 2. [collectEventBus] 的 [ReadConfigUpdateBus] collector——不经 gateway 的全局变更
     *    （日夜切换等，revision 不递增，gateway flow 不会发射）；
     * 3. [handleConfigUpdate] 尾部 `styleMutation == null` 分支——只写 DataStore 的更新。
     * `syncFromReadBook` 不触发重建：每翻页兜底会掩盖上面漏发通知的路径。
     */
    private fun collectReadStyle() {
        viewModelScope.launch {
            readBookStyleConfigRepository.state.collect {
                rebuildReadConfigSnapshots()
            }
        }
    }

    internal fun onReaderThemeApplied() = readBookStyleConfigRepository.notifyModeChanged()

    private fun rebuildReadConfigSnapshots() {
        _uiState.update {
            it.copy(
                styleConfig = buildStyleConfig(),
                sheetConfig = buildSheetConfig(),
            )
        }
    }

    /**
     * 消费 [ReaderSession.state]：会话快照在任意受控 mutator 完成后发射，
     * 据此驱动 UiState 刷新。与遗留 CallBack 刷新路径叠加、幂等（相同结果 StateFlow 不再发），
     * 收集在 mutator 返回之后异步触发，故 syncFromReadBook 读到的 ReadBook 字段已是最终态。
     */
    private fun collectReaderSession() {
        // 快照同步一律尾随合并：syncFromReadBook 全量重建 UiState（含 ReadMenuConfig
        // 等 50+ 字段）并整屏重组，不能落在滚动/翻页动画的帧上。热路径（跨页进度）
        // 已不发布快照，剩余发布主要是切章/换书等结构变化，延迟一个间隔无感。
        viewModelScope.launch {
            readerSession.state.collect { scheduleReadBookSync() }
        }
    }

    /** 合并高频快照/事件刷新：连续发布只保留最后一次，同步永远离帧 250ms。 */
    private fun scheduleReadBookSync() {
        readBookSyncJob?.cancel()
        readBookSyncJob = viewModelScope.launch {
            delay(READER_SYNC_MIN_INTERVAL_MS)
            refreshFromReadBook()
        }
    }

    /**
     * 消费 [ReaderSession.events]：遗留 [ReadBook.CallBack] 的四个回调。
     *
     * VM 不实现 `ReadBook.CallBack`——`ReadBook.callBack` 指向本 VM 持有的
     * [LegacyReaderSession]。回调体在本 VM 原样执行，只是时机从「在 ReadBook 的调用线程上同步执行」
     * 变成「在主线程上晚一个派发执行」。
     */
    private fun collectReaderSessionEvents() {
        viewModelScope.launch {
            readerSession.events.collect { event ->
                when (event) {
                    is ReaderSessionEvent.StateInvalidated -> {
                        // 切章等结构性变化也走尾随合并：发布点多在翻页帧上
                        // （如 moveToNextChapter 的 upMenuView），立即重组会掉帧。
                        scheduleReadBookSync()
                    }

                    is ReaderSessionEvent.ChapterListRequested -> loadChapterList(event.book)

                    is ReaderSessionEvent.BookChanged -> {
                        refreshFromReadBook()
                        if (!ReadBook.inBookshelf) {
                            removeFromBookshelf { _effects.tryEmit(ReadBookEffect.Finish) }
                        }
                    }

                    is ReaderSessionEvent.NewProgressAvailable ->
                        sureNewProgress(event.progress)
                }
            }
        }
    }

    // --- MVI Intent Dispatcher ---

    fun onIntent(intent: ReadBookIntent) {
        when (intent) {
            is ReadBookIntent.InitData -> {
                initData(intent.request)
                justInitData = true
            }
            is ReadBookIntent.InitReadBookConfig -> viewModelScope.launch {
                initReadBookConfig(intent.request)
            }
            is ReadBookIntent.CheckSwitchDayNight -> styleDelegate.checkSwitchDayNight(intent.lux)
            is ReadBookIntent.DismissReminder -> styleDelegate.dismissReminder()
            is ReadBookIntent.NextPage -> ReadBook.moveToNextPage()
            is ReadBookIntent.PrevPage -> ReadBook.moveToPrevPage()
            is ReadBookIntent.NextChapter -> ReadBook.moveToNextChapter(upContent = true)
            is ReadBookIntent.PrevChapter -> ReadBook.moveToPrevChapter(upContent = true, toLast = false)
            is ReadBookIntent.OpenChapter -> {
                ReadBook.saveReadingAnchorBeforeChapterJump(intent.index, intent.pos)
                openChapter(intent.index, intent.pos)
            }
            is ReadBookIntent.SkipToPage -> ReadBook.skipToPage(intent.pageIndex)
            is ReadBookIntent.ToggleMenu -> {
                if (_uiState.value.menuVisible) {
                    _uiState.update {
                        readBookStyleConfigRepository.save()
                        it.copy(menuState = ReadBookMenuState())
                    }
                } else {
                    ensureReadingProgressSyncConfigured()
                    _uiState.update { it.copy(menuState = ReadBookMenuState(visible = true)) }
                }
            }

            is ReadBookIntent.ShowMenu -> {
                ensureReadingProgressSyncConfigured()
                _uiState.update { it.copy(menuState = ReadBookMenuState(visible = true)) }
            }

            is ReadBookIntent.HideMenu -> _uiState.update {
                readBookStyleConfigRepository.save()
                it.copy(menuState = ReadBookMenuState())
            }

            is ReadBookIntent.SwitchReadMenuRoute -> _uiState.update {
                it.withMenuRoute(intent.route, replaceTop = true)
            }

            is ReadBookIntent.OpenReadMenuRoute -> _uiState.update {
                it.withMenuRoute(intent.route)
            }

            is ReadBookIntent.ReadMenuBack -> {
                readBookStyleConfigRepository.save()
                _uiState.update { it.withMenuBack() }
            }

            is ReadBookIntent.OpenSearch -> {
                closeReadMenu()
                _uiState.update { it.copy(searchContentQuery = intent.word ?: "") }
                ReadBook.book?.bookUrl?.let { bookUrl ->
                    _effects.tryEmit(
                        ReadBookEffect.OpenSearch(
                            word = intent.word,
                            bookUrl = bookUrl,
                            autoFocus = intent.autoFocus,
                        )
                    )
                }
            }

            is ReadBookIntent.ExitSearch -> exitSearch()
            is ReadBookIntent.ShowSearchMenu -> _uiState.update { it.copy(searchMenuVisible = true) }
            is ReadBookIntent.HideSearchMenu -> _uiState.update { it.copy(searchMenuVisible = false) }
            is ReadBookIntent.SetSearchResults -> {
                _uiState.update {
                    val results = intent.results.toImmutableList()
                    val index = intent.index.coerceSearchResultIndex(results.size)
                    it.copy(
                        searchResultList = results,
                        searchResultIndex = index,
                        isShowingSearchResult = true,
                        searchMenuVisible = true,
                        menuState = ReadBookMenuState(),
                        searchContentQuery = intent.query ?: it.searchContentQuery,
                    )
                }
            }

            is ReadBookIntent.SetSearchResultIndex -> {
                _uiState.update {
                    it.copy(
                        searchResultIndex = intent.index.coerceSearchResultIndex(
                            it.searchResultList.size
                        )
                    )
                }
            }

            is ReadBookIntent.SetShowingSearchResult -> {
                _uiState.update { it.copy(isShowingSearchResult = intent.value) }
            }

            is ReadBookIntent.NavigateSearchResultByOffset -> {
                navigateSearchResultByOffset(intent.offset)
            }

            is ReadBookIntent.NavigateToSearchResult -> {
                ReadBook.saveCurrentBookProgress()
                _uiState.update {
                    it.copy(
                        searchResultIndex = intent.index.coerceSearchResultIndex(
                            it.searchResultList.size
                        )
                    )
                }
                navigateToSearchResult(intent.result)
            }

            is ReadBookIntent.RestoreLastBookProgress -> {
                ReadBook.restoreLastBookProgress(intent.fromCapsule)
                _uiState.update {
                    syncFromReadBook(it).copy(activeDialog = null)
                }
                publishSeek()
            }

            is ReadBookIntent.KeepCurrentBookProgress -> {
                ReadBook.discardReadingAnchor(intent.fromCapsule)
                _uiState.update {
                    syncFromReadBook(it).copy(activeDialog = null)
                }
                publishSeek()
            }

            is ReadBookIntent.ToggleReadAloud -> {
                if (!ReadBook.isCurrentBookReadAloud) {
                    readAloudDelegate.openDefaultInterface()
                }
                _effects.tryEmit(ReadBookEffect.ToggleReadAloud)
            }

            is ReadBookIntent.ToggleAutoPage -> _effects.tryEmit(ReadBookEffect.ToggleAutoPage)
            is ReadBookIntent.StopAutoPage -> _effects.tryEmit(ReadBookEffect.StopAutoPage)
            is ReadBookIntent.RefreshCurrentChapter -> refreshCurrentChapter()
            is ReadBookIntent.RefreshAllChapters -> refreshAllChapters()
            is ReadBookIntent.RefreshContentAfter -> refreshContentAfter()
            is ReadBookIntent.ChangeReplaceRule ->
                replaceRuleDelegate.changeUseReplaceRule(intent.enabled)
            is ReadBookIntent.SetReplaceRuleEnabled ->
                replaceRuleDelegate.setEnabled(intent.id, intent.enabled)
            is ReadBookIntent.MoveReplaceRule ->
                replaceRuleDelegate.move(intent.draggedId, intent.anchorId, intent.afterAnchor)
            is ReadBookIntent.DisableEffectiveReplace -> replaceRuleDelegate.disable(intent.rule)
            ReadBookIntent.DisableChineseConverter -> configUpdateDelegate.handle(ConfigUpdate.ChineseConverterType(0))
            ReadBookIntent.DisableReSegment -> {
                ReadBook.book?.setReSegment(false)
                ReadBook.loadContent(false)
                _uiState.update { it.copy(reSegment = false) }
            }
            is ReadBookIntent.ToggleTranslation -> toggleTranslation()
            ReadBookIntent.OpenAiChat -> aiDelegate.openAiChat(_effects::tryEmit)
            is ReadBookIntent.OpenChapterSummary -> aiDelegate.openChapterSummary()
            is ReadBookIntent.OpenAiCurrentChapterRewrite -> aiDelegate.openAiCurrentChapterRewrite()
            is ReadBookIntent.RetryChapterSummary -> aiDelegate.retryChapterSummary()
            is ReadBookIntent.SetChapterSummaryReasoningLevel ->
                aiDelegate.setChapterSummaryReasoningLevel(intent.level)
            is ReadBookIntent.LoadContentProcesses -> contentProcessDelegate.load()
            is ReadBookIntent.ToggleContentProcess ->
                contentProcessDelegate.toggle(intent.id, intent.enabled)
            is ReadBookIntent.RequestDeleteContentProcess ->
                contentProcessDelegate.requestDelete(intent.item)
            is ReadBookIntent.ConfirmDeleteContentProcess -> contentProcessDelegate.confirmDelete()
            is ReadBookIntent.DismissDeleteContentProcess -> contentProcessDelegate.dismissDelete()
            is ReadBookIntent.SelectAiRewritePreset -> aiDelegate.selectAiRewritePreset(intent.presetId)
            is ReadBookIntent.SetAiRewriteTemporaryInstruction ->
                aiDelegate.setAiRewriteTemporaryInstruction(intent.instruction)
            is ReadBookIntent.SelectAiRewriteHistory ->
                aiDelegate.selectAiRewriteHistory(intent.artifactId)
            is ReadBookIntent.GenerateAiTextRewrite -> aiDelegate.generateSelectedAiTextRewrite()
            is ReadBookIntent.RetryAiTextRewrite -> aiDelegate.retryAiTextRewrite()
            is ReadBookIntent.SetAiTextRewriteReasoningLevel ->
                aiDelegate.setAiTextRewriteReasoningLevel(intent.level)
            is ReadBookIntent.ConfirmAiTextRewrite -> aiDelegate.confirmAiTextRewrite()
            is ReadBookIntent.OpenAiRewritePresetConfig -> aiDelegate.openAiRewritePresetConfig()
            is ReadBookIntent.CloseAiRewritePresetConfig -> aiDelegate.closeAiRewritePresetConfig()
            is ReadBookIntent.AddAiRewritePreset -> aiDelegate.startAddAiRewritePreset()
            is ReadBookIntent.EditAiRewritePreset -> aiDelegate.startEditAiRewritePreset(intent.preset)
            is ReadBookIntent.SetAiRewritePresetName ->
                aiDelegate.setAiRewritePresetName(intent.name)
            is ReadBookIntent.SetAiRewritePresetInstruction ->
                aiDelegate.setAiRewritePresetInstruction(intent.instruction)
            is ReadBookIntent.SaveAiRewritePreset -> aiDelegate.saveAiRewritePreset()
            is ReadBookIntent.CancelAiRewritePresetEdit -> aiDelegate.clearAiRewritePresetDraft()
            is ReadBookIntent.RequestDeleteAiRewritePreset ->
                aiDelegate.requestDeleteAiRewritePreset(intent.preset)
            is ReadBookIntent.ConfirmDeleteAiRewritePreset -> aiDelegate.deleteAiRewritePreset()
            is ReadBookIntent.DismissDeleteAiRewritePreset ->
                aiDelegate.dismissDeleteAiRewritePreset()
            is ReadBookIntent.ChangeSourceBook -> changeTo(intent.book)
            is ReadBookIntent.ChangeSource -> changeTo(intent.book, intent.toc)
            is ReadBookIntent.AddSourceAsNewBook -> addToBookshelf(intent.book, intent.toc)
            is ReadBookIntent.OpenChapterResult -> {
                if (!intent.fromInternalLink) ReadBook.saveReadingAnchorBeforeChapterJump(intent.index, intent.chapterPos)
                ReadBook.openChapter(intent.index, intent.chapterPos, fromInternalLink = intent.fromInternalLink)
            }
            is ReadBookIntent.SourceEditResult -> {
                upBookSource()
                _uiState.update { state ->
                    state.copy(pendingEditedSource = intent.sourceUrl.takeIf {
                        state.findSheet<ReadBookSheet.ChangeBookSource>() != null
                    })
                }
            }
            is ReadBookIntent.SourceEditHandled -> _uiState.update {
                if (it.pendingEditedSource == intent.sourceUrl) it.copy(pendingEditedSource = null) else it
            }
            is ReadBookIntent.ReplaceRuleResult -> replaceRuleDelegate.rulesChanged()
            is ReadBookIntent.BookInfoResult -> {
                if (intent.bookDeleted) {
                    viewModelScope.launch { emitEffectWhenSubscribed(ReadBookEffect.Finish) }
                } else {
                    ReadBook.loadOrUpContent()
                }
            }
            is ReadBookIntent.FontFolderSelected -> {
                setFontFolder(intent.uri.toString())
                _uiState.update { it.withSheet(ReadBookSheet.FontSelect) }
            }
            is ReadBookIntent.SureNewProgress -> ReadBook.setProgress(intent.progress)
            is ReadBookIntent.SureSyncProgress -> ReadBook.setProgress(intent.progress)
            is ReadBookIntent.AddBookmark -> bookmarkDelegate.addForCurrentPage()
            is ReadBookIntent.ToggleBookmark -> bookmarkDelegate.toggleForCurrentPage()
            is ReadBookIntent.SaveBookmark -> bookmarkDelegate.save(intent.bookmark)
            is ReadBookIntent.DeleteBookmark -> bookmarkDelegate.delete(intent.bookmark)
            is ReadBookIntent.CancelSelect -> _effects.tryEmit(ReadBookEffect.CancelSelect)
            is ReadBookIntent.UpSystemUiVisibility -> _effects.tryEmit(ReadBookEffect.UpSystemUiVisibility)
            is ReadBookIntent.UpContent -> ReadBook.loadOrUpContent()
            is ReadBookIntent.SetBrightness -> {
                _uiState.update { it.copy(menuConfig = it.menuConfig.copy(readBrightness = intent.value)) }
                viewModelScope.launch {
                    readSettingsRepository.setReadBrightness(intent.value)
                }
                _effects.tryEmit(ReadBookEffect.SetBrightness(intent.value))
            }

            is ReadBookIntent.SetThemeGridColumns -> styleDelegate.setThemeGridColumns(intent.columns)

            is ReadBookIntent.ToggleBrightnessAuto -> {
                _uiState.update { it.copy(menuConfig = it.menuConfig.copy(brightnessAuto = intent.auto)) }
                viewModelScope.launch {
                    readSettingsRepository.setBrightnessAuto(intent.auto)
                }
                _effects.tryEmit(
                    ReadBookEffect.ToggleBrightnessAuto(
                        intent.auto,
                        _uiState.value.menuConfig.readBrightness
                    )
                )
            }
            is ReadBookIntent.SeekToChapter -> {
                ReadBook.saveReadingAnchorBeforeChapterJump(intent.index)
                openChapter(intent.index)
            }

            is ReadBookIntent.ShowSheet -> {
                if (intent.sheet is ReadBookSheet.HighlightRuleConfig) {
                    highlightRuleDelegate.load()
                    _uiState.update { it.withSheet(intent.sheet) }
                } else if (
                    intent.sheet is ReadBookSheet.ContentProcesses ||
                    intent.sheet is ReadBookSheet.TextProcessing
                ) {
                    _uiState.update { it.withSheet(intent.sheet) }
                    contentProcessDelegate.load()
                } else if (intent.sheet is ReadBookSheet.AiRewritePresetConfig) {
                    aiDelegate.openAiRewritePresetConfig()
                } else {
                    _uiState.update { it.withSheet(intent.sheet) }
                }
            }

            is ReadBookIntent.DismissSheetIfTop -> {
                if (_uiState.value.activeSheet == intent.sheet) onIntent(ReadBookIntent.DismissSheet)
            }
            is ReadBookIntent.DismissSheet -> dismissActiveSheet()
            is ReadBookIntent.SetActiveSheet -> _uiState.update {
                it.withSheet(intent.sheet)
            }
            is ReadBookIntent.ShowDialog -> _uiState.update { it.copy(activeDialog = intent.dialog) }
            is ReadBookIntent.ResolveReadRecordAlias ->
                readRecordAliasDelegate.resolve(intent.merge, intent.rememberChoice)
            is ReadBookIntent.ClearReadRecordAliasDecisions -> readRecordAliasDelegate.clearDecisions()
            is ReadBookIntent.DismissDialog -> {
                pendingChapterSourceRestore = null
                _uiState.update { it.copy(activeDialog = null) }
            }
            is ReadBookIntent.ShowLogin -> {
                ReadBook.bookSource?.bookSourceUrl?.let { sourceUrl ->
                    _effects.tryEmit(ReadBookEffect.ShowLogin(sourceUrl))
                }
            }
            is ReadBookIntent.PayAction -> showPayDialog()
            is ReadBookIntent.ConfirmPayAction -> confirmPayAction()
            is ReadBookIntent.DisableSource -> disableSource()
            is ReadBookIntent.OpenSourceEditByUrl -> {
                _effects.tryEmit(ReadBookEffect.OpenSourceEdit(intent.sourceUrl))
            }
            is ReadBookIntent.OpenSourceEdit -> {
                ReadBook.bookSource?.let { src ->
                    _effects.tryEmit(ReadBookEffect.OpenSourceEdit(src.bookSourceUrl))
                }
            }
            is ReadBookIntent.OpenBookInfo -> openBookNavigation(ReaderBookSheetTab.Information) {
                ReadBookEffect.OpenBookInfo(it.name, it.author, it.bookUrl)
            }
            is ReadBookIntent.OpenBookInfoDirect -> openBookInfoDirect()

            is ReadBookIntent.OpenChapterList -> openBookNavigation(ReaderBookSheetTab.Toc) {
                ReadBookEffect.OpenChapterList(it.bookUrl)
            }
            is ReadBookIntent.OpenChapterUrl -> openChapterUrl()
            is ReadBookIntent.SourceCustomButton -> runSourceCustomButton(intent.longClick)
            is ReadBookIntent.ToggleReadUrlInBrowser -> toggleReadUrlInBrowser()
            is ReadBookIntent.OpenContentEdit -> contentEditDelegate.open()
            is ReadBookIntent.LoadContentEdit -> contentEditDelegate.load()
            is ReadBookIntent.SaveContentEdit ->
                contentEditDelegate.save(intent.content, intent.saveToSource, intent.chapterTitle)
            is ReadBookIntent.ResetContentEdit -> contentEditDelegate.reset()
            is ReadBookIntent.SetContentEditText -> contentEditDelegate.setText(intent.text)
            is ReadBookIntent.SetContentEditTitle -> contentEditDelegate.setTitle(intent.title)
            is ReadBookIntent.SetContentEditBodyOnly ->
                contentEditDelegate.setBodyOnly(intent.enabled)
            is ReadBookIntent.SetContentEditSaveToSource ->
                contentEditDelegate.setSaveToSource(intent.value)
            is ReadBookIntent.RefreshImage -> refreshImage(intent.src)
            is ReadBookIntent.SaveImage -> saveImage(intent.src)
            is ReadBookIntent.ReverseContent -> reverseContent()
            is ReadBookIntent.ReverseRemoveSameTitle -> reverseRemoveSameTitle()
            is ReadBookIntent.RetranslateCurrentChapter -> retranslateCurrentChapter()
            // Menu actions
            is ReadBookIntent.MenuUpdateToc -> {
                ReadBook.book?.let { book ->
                    if (book.isEpub || book.isMarkdown) {
                        io.legado.app.help.book.BookHelp.clearCache(book)
                        if (book.isEpub) io.legado.app.model.localBook.EpubFile.clear()
                    }
                    if (book.isMobi) {
                        io.legado.app.model.localBook.MobiFile.clear()
                    }
                    loadChapterList(book)
                }
            }

            is ReadBookIntent.MenuCoverProgress -> if (ReadBook.book != null) viewModelScope.launch {
                // 覆盖云端进度直接走 AppWebDav，必须先等云端初始化结束，否则上传被静默丢弃
                readingProgressSyncDelegate.ensureConfiguredNow()
                ReadBook.uploadProgress(true) {
                    _effects.tryEmit(
                        ReadBookEffect.ShowToast(context.getString(R.string.upload_book_success))
                    )
                }
            }

            is ReadBookIntent.MenuSameTitleRemoved -> {
                ReadBook.book?.let {
                    val contentProcessor = ContentProcessor.get(it)
                    val chapterInput = ReadBook.readerChapterInputWindow.current
                    if (chapterInput != null
                        && !chapterInput.content.sameTitleRemoved
                        && !contentProcessor.removeSameTitleCache.contains(
                            chapterInput.chapter.getFileName("nr")
                        )
                    ) {
                        _effects.tryEmit(ReadBookEffect.ShowToast(context.getString(R.string.no_duplicate_title_to_remove)))
                    }
                }
                reverseRemoveSameTitle()
            }

            is ReadBookIntent.MenuImageStyle -> {
                ReadBook.book?.setImageStyle(intent.style)
                if (intent.style == Book.imgStyleSingle) {
                    ReadBook.book?.setPageAnim(0)
                }
                _effects.tryEmit(ReadBookEffect.MenuImageStyleChanged(intent.style))
                ReadBook.loadContent(false)
            }

            is ReadBookIntent.MenuGetProgress -> ReadBook.book?.let(readingProgressSyncDelegate::pullCloudProgress)

            is ReadBookIntent.MenuChangeSource -> handleChangeSource()
            is ReadBookIntent.MenuBookChangeSource -> {
                _uiState.update { it.withSheet(ReadBookSheet.ChangeBookSource) }
            }
            is ReadBookIntent.MenuChapterChangeSource -> handleChapterChangeSource()
            is ReadBookIntent.MenuSettingReplace -> {
                closeReadMenu()
                _effects.tryEmit(ReadBookEffect.MenuSettingReplace)
            }
            is ReadBookIntent.MenuTocRegex -> {
                closeReadMenu()
                val book = ReadBook.book
                _effects.tryEmit(ReadBookEffect.MenuTocRegex(book?.bookUrl ?: "", book?.tocUrl))
            }
            is ReadBookIntent.TocRegexResult -> {
                ReadBook.book?.let {
                    it.tocUrl = intent.tocRegex
                    loadChapterList(it)
                }
            }
            is ReadBookIntent.MenuRefreshDur -> {
                ReadBook.book?.let { book ->
                    if (ReadBook.bookSource == null) {
                        _effects.tryEmit(ReadBookEffect.UpContent(0, true))
                    } else {
                        ReadBook.clearTextChapter()
                        _effects.tryEmit(ReadBookEffect.UpContent(0, true))
                        refreshContentDur(book)
                    }
                }
            }

            is ReadBookIntent.MenuRefreshAfter -> {
                ReadBook.book?.let { book ->
                    if (ReadBook.bookSource == null) {
                        _effects.tryEmit(ReadBookEffect.UpContent(0, true))
                    } else {
                        ReadBook.clearTextChapter()
                        _effects.tryEmit(ReadBookEffect.UpContent(0, true))
                        refreshContentAfter(book)
                    }
                }
            }

            is ReadBookIntent.MenuRefreshAll -> {
                ReadBook.book?.let { book ->
                    if (ReadBook.bookSource == null) {
                        _effects.tryEmit(ReadBookEffect.UpContent(0, true))
                    } else {
                        ReadBook.clearTextChapter()
                        _effects.tryEmit(ReadBookEffect.UpContent(0, true))
                        refreshContentAll(book)
                    }
                }
            }

            is ReadBookIntent.MenuEnableReplace -> {
                ReadBook.book?.let {
                    val enabled = !it.getUseReplaceRule(
                        otherSettingsGateway.currentSettings.replaceEnableDefault
                    )
                    replaceRuleDelegate.changeUseReplaceRule(enabled)
                }
            }

            is ReadBookIntent.MenuReSegment -> {
                ReadBook.book?.let {
                    it.setReSegment(!it.getReSegment())
                    ReadBook.loadContent(false)
                }
            }

            is ReadBookIntent.MenuDelRubyTag -> {
                ReadBook.book?.let {
                    if (it.getDelTag(Book.rubyTag)) it.removeDelTag(Book.rubyTag)
                    else it.addDelTag(Book.rubyTag)
                    refreshContentAll(it)
                }
            }

            is ReadBookIntent.MenuDelHTag -> {
                ReadBook.book?.let {
                    if (it.getDelTag(Book.hTag)) it.removeDelTag(Book.hTag)
                    else it.addDelTag(Book.hTag)
                    refreshContentAll(it)
                }
            }

            is ReadBookIntent.MenuReverseContent -> {
                ReadBook.book?.let { reverseContent(it) }
            }

            is ReadBookIntent.RemoveFromBookshelf -> removeFromBookshelf()
            is ReadBookIntent.UpdateConfig -> {
                configUpdateDelegate.handle(intent.update)
            }
            is ReadBookIntent.AddHighlightRule -> highlightRuleDelegate.startAddRule()
            is ReadBookIntent.EditHighlightRule ->
                highlightRuleDelegate.startEditRule(intent.rule)
            is ReadBookIntent.ToggleHighlightRule ->
                highlightRuleDelegate.toggleRule(intent.rule, intent.enabled)
            is ReadBookIntent.SaveHighlightRule -> highlightRuleDelegate.saveRule(intent.rule)
            is ReadBookIntent.DismissHighlightRuleEdit -> highlightRuleDelegate.dismissRuleEdit()
            is ReadBookIntent.RequestDeleteHighlightRule ->
                highlightRuleDelegate.requestDeleteRule(intent.rule)
            is ReadBookIntent.ConfirmDeleteHighlightRule ->
                highlightRuleDelegate.deletePendingRule()
            is ReadBookIntent.DismissDeleteHighlightRule ->
                highlightRuleDelegate.dismissDeleteRule()
            is ReadBookIntent.MoveHighlightRule ->
                highlightRuleDelegate.moveRule(intent.from, intent.to)
            is ReadBookIntent.SaveHighlightRuleOrder -> highlightRuleDelegate.saveRuleOrder()
            is ReadBookIntent.ImportHighlightRuleSource ->
                highlightRuleDelegate.importSource(intent.text)
            is ReadBookIntent.OpenHighlightRuleImportPicker -> {
                _effects.tryEmit(ReadBookEffect.OpenHighlightRuleImportPicker)
            }
            is ReadBookIntent.HighlightRuleImportFileSelected ->
                highlightRuleDelegate.importFile(intent.uri)
            is ReadBookIntent.CancelHighlightRuleImport -> highlightRuleDelegate.cancelImport()
            is ReadBookIntent.ToggleHighlightRuleImportSelection ->
                highlightRuleDelegate.toggleImportSelection(intent.index)
            is ReadBookIntent.ToggleHighlightRuleImportAll ->
                highlightRuleDelegate.toggleImportAll(intent.isSelected)
            is ReadBookIntent.UpdateHighlightRuleImportItem ->
                highlightRuleDelegate.updateImportItem(intent.index, intent.rule)
            is ReadBookIntent.SaveImportedHighlightRules -> highlightRuleDelegate.saveImported()
            is ReadBookIntent.ShowHighlightRulePresets -> highlightRuleDelegate.showPresets()
            is ReadBookIntent.ExportHighlightRules -> {
                _effects.tryEmit(ReadBookEffect.OpenHighlightRuleExportPicker)
            }
            is ReadBookIntent.ExportHighlightRulesAsUrl -> highlightRuleDelegate.exportAsUrl()
            is ReadBookIntent.ExportHighlightRulesToFile ->
                highlightRuleDelegate.exportToFile(intent.uri)
            is ReadBookIntent.SaveMenuCustomIcon ->
                buttonConfigDelegate.saveMenuCustomIcon(intent.id, intent.uri)
            is ReadBookIntent.SaveTitleBarCustomIcon ->
                buttonConfigDelegate.saveTitleBarCustomIcon(intent.id, intent.uri)
            is ReadBookIntent.OpenMenuCustomIconPicker -> {
                _effects.tryEmit(ReadBookEffect.OpenMenuCustomIconPicker(intent.id))
            }
            is ReadBookIntent.OpenTitleBarCustomIconPicker -> {
                _effects.tryEmit(ReadBookEffect.OpenTitleBarCustomIconPicker(intent.id))
            }
            is ReadBookIntent.SaveMenuButtonConfig ->
                buttonConfigDelegate.saveMenuButtons(intent.items)
            is ReadBookIntent.SaveTitleBarButtonConfig ->
                buttonConfigDelegate.saveTitleBarButtons(intent.items)
            is ReadBookIntent.SaveTitleBarActionConfig ->
                buttonConfigDelegate.saveTitleBarActions(intent.items)
            is ReadBookIntent.SaveMoreActionsConfig ->
                buttonConfigDelegate.saveMoreActions(intent.items)

            is ReadBookIntent.KeepLightChanged -> {
                _readPreferences.update { it.copy(keepLight = intent.value) }
                viewModelScope.launch {
                    readSettingsRepository.setKeepLight(intent.value)
                }
                _effects.tryEmit(ReadBookEffect.UpScreenTimeOut)
            }
            is ReadBookIntent.SetOrientation -> {
                viewModelScope.launch {
                    readSettingsRepository.setScreenOrientation(intent.value)
                }
                _effects.tryEmit(ReadBookEffect.SetOrientation)
            }
            is ReadBookIntent.TextSelectAbleChanged -> _effects.tryEmit(
                ReadBookEffect.UpTextSelectAble(
                    intent.enabled
                )
            )

            is ReadBookIntent.MediaButtonPressed -> {
                if (intent.play) {
                    _effects.tryEmit(ReadBookEffect.ToggleReadAloud)
                } else {
                    ReadBook.readAloud(!BaseReadAloudService.pause)
                }
            }

            is ReadBookIntent.TtsProgress -> readAloudDelegate.updateProgress(intent.progress)
            is ReadBookIntent.ReadAloudAction -> readAloudDelegate.openDefaultInterface()
            is ReadBookIntent.ConfirmAddCurrentBookToBookshelf -> addCurrentBookToBookshelfAndFinish()
            is ReadBookIntent.ExitWithoutAddingCurrentBookToBookshelf -> removeCurrentNotShelfBookAndFinish()

            is ReadBookIntent.ShowReadAloudConfig -> readAloudDelegate.openConfigSheet()
            is ReadBookIntent.OpenPreDownloadNumPicker ->
                readAloudDelegate.openPreDownloadNumPicker()
            is ReadBookIntent.OpenPreSynthesisConcurrencyPicker ->
                readAloudDelegate.openPreSynthesisConcurrencyPicker()
            is ReadBookIntent.OpenParagraphIntervalPicker ->
                readAloudDelegate.openParagraphIntervalPicker()
            is ReadBookIntent.OpenCacheCleanTimePicker ->
                readAloudDelegate.openCacheCleanTimePicker()
            is ReadBookIntent.ApplyPreDownloadNum ->
                readAloudDelegate.applyPreDownloadNum(intent.value)
            is ReadBookIntent.ApplyPreSynthesisConcurrency ->
                readAloudDelegate.applyPreSynthesisConcurrency(intent.value)
            is ReadBookIntent.ApplyAudioCacheCleanTime ->
                readAloudDelegate.applyAudioCacheCleanTime(intent.value)
            is ReadBookIntent.ApplyParagraphInterval ->
                readAloudDelegate.applyParagraphInterval(intent.value)
            is ReadBookIntent.SetReadAloudIgnoreAudioFocus ->
                readAloudDelegate.setIgnoreAudioFocus(intent.value)
            is ReadBookIntent.SetReadAloudPauseOnPhoneCall ->
                readAloudDelegate.setPauseOnPhoneCall(intent.value)
            is ReadBookIntent.SetReadAloudWakeLock -> readAloudDelegate.setWakeLock(intent.value)
            is ReadBookIntent.SetReadAloudKeepOnExit ->
                readAloudDelegate.setKeepOnExit(intent.value)
            is ReadBookIntent.SetShowReadAloudCapsule ->
                readAloudDelegate.setShowCapsule(intent.value)
            is ReadBookIntent.SetCapsuleAutoCollapse ->
                readAloudDelegate.setCapsuleAutoCollapse(intent.value)
            ReadBookIntent.ResetReadAloudCapsulePosition ->
                readAloudDelegate.resetCapsulePosition()
            is ReadBookIntent.SetReadAloudCapsulePosition ->
                readAloudDelegate.setCapsulePosition(intent.x, intent.y)
            is ReadBookIntent.SetReadAloudMediaButtonPerNext ->
                readAloudDelegate.setMediaButtonPerNext(intent.value)
            is ReadBookIntent.SetReadAloudContentSplitMode ->
                readAloudDelegate.setContentSplitMode(intent.value)
            is ReadBookIntent.SetReadAloudSystemMediaCompat -> readAloudDelegate.setSystemMediaCompat(intent.value)
            is ReadBookIntent.SetReadAloudAndroidMediaControl ->
                readAloudDelegate.setAndroidMediaControl(intent.value)
            is ReadBookIntent.SetReadAloudLoudnessBalance -> readAloudDelegate.setLoudnessBalance(intent.value)
            is ReadBookIntent.SetReadAloudStreamAudio -> readAloudDelegate.setStreamAudio(intent.value)
            is ReadBookIntent.ReadAloudPrevParagraph -> readAloudDelegate.prevParagraph()
            is ReadBookIntent.ReadAloudTogglePause -> _effects.tryEmit(ReadBookEffect.ToggleReadAloud)
            is ReadBookIntent.ReadAloudStop -> readAloudDelegate.stop()
            is ReadBookIntent.ReadAloudNextParagraph -> readAloudDelegate.nextParagraph()
            is ReadBookIntent.ReadAloudPrevChapter -> readAloudDelegate.prevChapter()
            is ReadBookIntent.ReadAloudNextChapter -> readAloudDelegate.nextChapter()
            ReadBookIntent.BackToSpeakingPosition -> readAloudDelegate.backToSpeakingPosition()
            ReadBookIntent.ReadAloudFromHere -> ReadBook.readAloud()
            is ReadBookIntent.SetReadAloudTtsTimer -> readAloudDelegate.setTtsTimer(intent.value)
            is ReadBookIntent.SetReadAloudTimerMode ->
                readAloudDelegate.setTimerMode(ReadAloudTimerMode.fromStorage(intent.value))

            is ReadBookIntent.SetReadAloudTimerChapters -> readAloudDelegate.setTimerChapters(intent.value)
            is ReadBookIntent.SetFinishCurrentChapterAfterTimer -> readAloudDelegate.setFinishCurrentChapterAfterTimer(
                intent.value
            )
            is ReadBookIntent.SetReadAloudTtsFollowSys ->
                readAloudDelegate.setTtsFollowSys(intent.value)
            is ReadBookIntent.SetReadAloudTtsSpeechRate ->
                readAloudDelegate.setTtsSpeechRate(intent.value)
            is ReadBookIntent.SetSpeechAnalysisMode -> readAloudDelegate.setSpeechAnalysisMode(intent.value)
            is ReadBookIntent.SetSpeechAnalysisReasoningLevel -> readAloudDelegate.setSpeechAnalysisReasoningLevel(intent.value)
            is ReadBookIntent.SetUseMultiSpeaker ->
                readAloudDelegate.setUseMultiSpeaker(intent.value)
            is ReadBookIntent.SetMultiRoleCast -> readAloudDelegate.setMultiRoleCast(intent.value)
            is ReadBookIntent.SetBgmAssign -> readAloudDelegate.setBgmAssign(intent.value)
            is ReadBookIntent.SetReadChapterTitle -> readAloudDelegate.setReadChapterTitle(intent.value)
            is ReadBookIntent.SetBgmVolume -> readAloudDelegate.setBgmVolume(intent.value)
            is ReadBookIntent.ConfirmRoleCast -> readAloudCastDelegate.confirm(intent)
            is ReadBookIntent.CreateRoleCast -> readAloudCastDelegate.create(intent)
            ReadBookIntent.OpenAiCastDialog,
            ReadBookIntent.OpenAiSceneDialog, ReadBookIntent.CancelAiCast,
            is ReadBookIntent.StartAiCast, is ReadBookIntent.DeleteChapterCastAssignments,
            is ReadBookIntent.UnassignRoleCast, is ReadBookIntent.SetBgmScene,
            is ReadBookIntent.ClearBgmScene, is ReadBookIntent.UpdateBgmScene,
            is ReadBookIntent.DeleteBgmScene -> readAloudCastDelegate.onCastIntent(intent)
            is ReadBookIntent.SetReadAloudConfigTab -> readAloudDelegate.setConfigTab(intent.tab)
            is ReadBookIntent.SetDefaultReadAloudInterface ->
                readAloudDelegate.setDefaultInterface(intent.value)
            is ReadBookIntent.OpenSystemTtsSettings -> readAloudDelegate.openSystemTtsSettings()
            is ReadBookIntent.ClearTtsCache -> readAloudDelegate.clearTtsCache()
            ReadBookIntent.OpenTtsEnginesAndVoices -> readAloudDelegate.openTtsEnginesAndVoices()
            ReadBookIntent.OpenTtsCache -> readAloudDelegate.openTtsCache()
            ReadBookIntent.OpenBookVoiceCasting -> readAloudDelegate.openBookVoiceCasting()
            is ReadBookIntent.OpenReadAloudSubPage ->
                readAloudDelegate.openReadAloudSubPage(intent.page)
            ReadBookIntent.OpenReadAloudPlayer -> readAloudDelegate.openPlayer()
            ReadBookIntent.OpenClassicReadAloudControls -> readAloudDelegate.openClassicControls()

            is ReadBookIntent.SelectFont -> styleDelegate.selectFont(intent.path)
            is ReadBookIntent.SelectTitleFont -> styleDelegate.selectTitleFont(intent.path)
            is ReadBookIntent.SelectTitleSystemTypeface ->
                styleDelegate.selectTitleSystemTypeface(intent.index)
            is ReadBookIntent.SelectSystemTypeface ->
                styleDelegate.selectSystemTypeface(intent.index)

            is ReadBookIntent.ColorSelected -> styleDelegate.colorSelected(intent.dialogId, intent.color)
            is ReadBookIntent.ShowPageAnimConfig -> {
                _uiState.update { it.withSheet(ReadBookSheet.PageAnim) }
            }

            is ReadBookIntent.OpenReplaceEditor -> _effects.tryEmit(
                ReadBookEffect.OpenReplaceEditor(
                    intent.id,
                    intent.pattern
                )
            )

            is ReadBookIntent.ReplaceRuleChanged -> replaceRuleDelegate.rulesChanged()
            is ReadBookIntent.OpenFontFolderPicker -> _effects.tryEmit(ReadBookEffect.OpenFontFolderPicker)
            is ReadBookIntent.OpenReadStyleImagePicker -> {
                _effects.tryEmit(ReadBookEffect.OpenReadStyleImagePicker)
            }
            is ReadBookIntent.OpenReadStyleImagePickerForMode -> {
                _effects.tryEmit(ReadBookEffect.OpenReadStyleImagePickerForMode(intent.isNight))
            }
            is ReadBookIntent.OpenReadStyleImport -> {
                _effects.tryEmit(ReadBookEffect.OpenReadStyleImport)
            }
            is ReadBookIntent.OpenReadStyleImportAsNew -> {
                _effects.tryEmit(ReadBookEffect.OpenReadStyleImportAsNew)
            }
            is ReadBookIntent.OpenReadStyleExport -> {
                _effects.tryEmit(
                    ReadBookEffect.OpenReadStyleExport(
                        readStyleExportFileName(_uiState.value.styleConfig.styleName)
                    )
                )
            }
            is ReadBookIntent.ReadStyleImageSelected ->
                styleDelegate.applyBackgroundImage(intent.uri)
            is ReadBookIntent.ReadStyleImageSelectedForMode ->
                styleDelegate.applyBackgroundImageForMode(intent.uri, intent.isNight)
            is ReadBookIntent.BookmarkBadgeImageSelected ->
                bookmarkBadgeDelegate.applyBadgeImage(intent.uri)

            is ReadBookIntent.ClearBookmarkBadgeImage ->
                bookmarkBadgeDelegate.clearBadgeImage()
            is ReadBookIntent.ReadStyleConfigImportSelected -> styleDelegate.importConfig(intent.uri)
            is ReadBookIntent.ReadStyleConfigImportAsNewSelected -> styleDelegate.importStylesAsNew(intent.uri)
            is ReadBookIntent.ReadStyleConfigExportSelected -> styleDelegate.exportConfig(intent.uri)
            is ReadBookIntent.ReadStyleConfigsExportSelected ->
                styleDelegate.exportStylesAt(intent.uri, intent.indices)
            is ReadBookIntent.ExportReadStyleConfigs -> styleDelegate.requestExportStyles(intent.indices)
            is ReadBookIntent.ShareReadStyleConfigs -> styleDelegate.shareStyles(intent.indices)
            is ReadBookIntent.SaveReadStyleConfig -> styleDelegate.saveCurrentStyle()
            is ReadBookIntent.AddReadStyleConfig -> styleDelegate.addStyle()
            is ReadBookIntent.DeleteCurrentReadStyleConfig ->
                if (styleDelegate.deleteCurrentStyle()) dismissActiveSheet()
            is ReadBookIntent.ApplyPresetTheme -> styleDelegate.applyPresetTheme(intent.presetIndex)
            is ReadBookIntent.MoveReadStyleConfig -> styleDelegate.moveStyle(intent.from, intent.to)
            is ReadBookIntent.DeleteReadStyleConfigs -> styleDelegate.deleteStylesAt(intent.indices)
            is ReadBookIntent.MoveReadStylesToEdge -> styleDelegate.moveStylesToEdge(intent.indices, intent.toTop)
            is ReadBookIntent.OpenBgTextConfig -> styleDelegate.openBgTextConfig(intent.index)

            is ReadBookIntent.ToggleDayNight -> styleDelegate.toggleDayNight()
            // Text action menu
            is ReadBookIntent.TextActionAloud -> {
                when (readAloudSettingsRepository.currentSettings.contentSelectSpeakMode) {
                    1 -> when {
                        intent.chapterPosition != null -> _effects.tryEmit(
                            ReadBookEffect.TextActionAloudPosition(intent.chapterPosition)
                        )
                        else -> _effects.tryEmit(ReadBookEffect.TextActionSpeak(intent.text))
                    }
                    else -> _effects.tryEmit(ReadBookEffect.TextActionSpeak(intent.text))
                }
            }

            is ReadBookIntent.TextActionBookmark -> bookmarkDelegate.openEditor(intent.bookmark)

            is ReadBookIntent.OpenMarking -> markingDelegate.openFromMenu(intent.selection)

            is ReadBookIntent.OpenQuickMarking -> markingDelegate.openQuick(intent.selection)

            is ReadBookIntent.OpenQuickMarkingEdit -> markingDelegate.openQuickForEdit(intent.id)

            is ReadBookIntent.ApplyQuickMarking -> {
                viewModelScope.launch {
                    readSettingsRepository.update {
                        it.copy(lastMarkingStyle = GSON.toJson(intent.style))
                    }
                }
                markingDelegate.save(
                    style = intent.style,
                    note = intent.note ?: markingDelegate.uiState.value.editing?.note.orEmpty(),
                )
            }

            ReadBookIntent.DismissQuickMarking -> markingDelegate.closeInlineSession()

            is ReadBookIntent.EditMarking -> markingDelegate.openForEditFromSheet(intent.id)

            ReadBookIntent.DismissMarking -> markingDelegate.dismissSheetByUser()

            is ReadBookIntent.SaveMarking -> {
                markingDelegate.save(intent.style, intent.note)
            }

            is ReadBookIntent.DeleteMarking -> {
                markingDelegate.deleteCurrent()
            }

            is ReadBookIntent.NavigateToBookmark ->
                bookmarkNavigateDelegate.navigateToBookmark(intent.bookmark)

            is ReadBookIntent.NavigateToMarking ->
                bookmarkNavigateDelegate.navigateToMarking(intent.marking)

            is ReadBookIntent.ConfirmBookmarkTargetJump ->
                bookmarkNavigateDelegate.confirmJump()

            is ReadBookIntent.CancelBookmarkTargetJump ->
                bookmarkNavigateDelegate.cancelJump()

            is ReadBookIntent.TextActionReplace -> {
                _effects.tryEmit(
                    ReadBookEffect.TextActionReplace(
                        text = intent.text,
                        bookName = ReadBook.book?.name,
                        bookSourceUrl = ReadBook.bookSource?.bookSourceUrl,
                    )
                )
            }

            is ReadBookIntent.TextActionSearchContent -> {
                _uiState.update { it.copy(searchContentQuery = intent.text) }
                ReadBook.book?.bookUrl?.let { bookUrl ->
                    _effects.tryEmit(
                        ReadBookEffect.OpenSearch(intent.text, bookUrl, autoFocus = false)
                    )
                }
            }

            is ReadBookIntent.TextActionDict -> {
                _uiState.update { it.withSheet(ReadBookSheet.Dict(intent.text)) }
            }

            is ReadBookIntent.TextActionExternalDict -> {
                _uiState.update {
                    it.withSheet(
                        ReadBookSheet.ExternalDict(
                            word = intent.text,
                            gravity = intent.gravity,
                            height = intent.height,
                            width = intent.width,
                        )
                    )
                }
            }

            is ReadBookIntent.LoadExternalDictApps -> viewModelScope.launch {
                loadExternalDictApps()
            }

            is ReadBookIntent.RequestExternalDict -> viewModelScope.launch {
                val apps = loadExternalDictApps()
                val settings = readSettingsRepository.currentSettings
                // 仅「自动」时取第一个可用应用；指定了具体组件但已失效时回退到列表
                val target = if (settings.externalDictDirectLaunch) {
                    val defaultApp = settings.externalDictApp
                    if (defaultApp.isBlank()) {
                        apps.firstOrNull()
                    } else {
                        apps.firstOrNull { it.componentKey == defaultApp }
                    }
                } else {
                    null
                }
                if (target != null) {
                    _effects.emit(
                        ReadBookEffect.LaunchExternalDict(
                            app = target,
                            text = intent.text,
                            geometry = externalDictGeometry(intent.gravity, intent.height, intent.width),
                        )
                    )
                } else {
                    _uiState.update {
                        it.withSheet(
                            ReadBookSheet.ExternalDict(
                                word = intent.text,
                                gravity = intent.gravity,
                                height = intent.height,
                                width = intent.width,
                            )
                        )
                    }
                }
            }

            is ReadBookIntent.SelectExternalDictApp -> viewModelScope.launch {
                _effects.emit(
                    ReadBookEffect.LaunchExternalDict(
                        app = intent.app,
                        text = intent.text,
                        geometry = externalDictGeometry(intent.gravity, intent.height, intent.width),
                    )
                )
            }

            is ReadBookIntent.OpenAiTextClean -> {
                aiDelegate.openAiTextClean(
                    text = intent.text,
                    chapterIndex = intent.chapterIndex,
                    chapterPosition = intent.chapterPosition,
                )
            }

            is ReadBookIntent.RetryAiTextClean -> aiDelegate.retryAiTextClean()
            is ReadBookIntent.SetAiTextCleanReasoningLevel ->
                aiDelegate.setAiTextCleanReasoningLevel(intent.level)
            is ReadBookIntent.ConfirmAiTextClean -> aiDelegate.confirmAiTextClean()

            is ReadBookIntent.OpenAiTextRewrite -> {
                viewModelScope.launch {
                    aiDelegate.openAiTextRewrite(
                        text = intent.text,
                        chapterIndex = intent.chapterIndex,
                        chapterPosition = intent.chapterPosition,
                    )
                }
            }

            is ReadBookIntent.ApplySimulatedReading -> {
                ReadBook.clearTextChapter()
                execute {
                    ReadBook.book?.let { loadDelegate.initBook(it) }
                }
            }

            is ReadBookIntent.PageAnimChanged -> {
                _effects.tryEmit(ReadBookEffect.PageAnimChanged)
            }

            is ReadBookIntent.DownloadChapters -> cacheDelegate.downloadRange(intent.start, intent.end)

            is ReadBookIntent.ScanCacheRange -> cacheDelegate.previewRange(intent.start, intent.end)

            is ReadBookIntent.SaveChapterContent -> {
                ReadBook.book?.takeIf {
                    it.bookUrl == intent.target.bookUrl && it.origin == intent.target.defaultOrigin
                }?.let {
                    saveContent(it, intent)
                }
            }
            is ReadBookIntent.RestoreSelectedChapter -> restoreChapterSource(expected = intent.target)
            ReadBookIntent.RestoreChapterSource -> restoreChapterSource()
            ReadBookIntent.ConfirmRestoreChapterSource -> restoreChapterSource(confirmed = true)

            is ReadBookIntent.OnResume -> handleOnResume()
            is ReadBookIntent.OnPause -> handleOnPause()
            is ReadBookIntent.OnDispose -> handleOnDispose()
            is ReadBookIntent.CloseReadBook -> closeReadBook(intent.keepReadAloud)
            is ReadBookIntent.OpenBooksDirPicker -> requestBooksDirPicker(reloadChapterList = false)
            is ReadBookIntent.BooksDirSelected -> onBooksDirSelected(intent.uri)

            ReadBookIntent.ToggleEyeProtection -> styleDelegate.toggleEyeProtection()
            is ReadBookIntent.EyeProtectionEnabledChanged -> styleDelegate.updateEyeProtection {
                it.copy(eyeProtectionEnabled = intent.value)
            }
            is ReadBookIntent.EyeProtectionIntensityChanged -> styleDelegate.updateEyeProtection {
                it.copy(colorTemperature = intent.value.coerceIn(0, 100))
            }
            is ReadBookIntent.EyeProtectionAutoNightChanged -> styleDelegate.updateEyeProtection {
                it.copy(eyeProtectionAutoNight = intent.value)
            }
            is ReadBookIntent.EyeProtectionScheduleChanged -> styleDelegate.updateEyeProtection {
                it.copy(eyeProtectionSchedule = intent.value)
            }
            is ReadBookIntent.EyeProtectionStartTimeChanged -> styleDelegate.updateEyeProtection {
                it.copy(eyeProtectionStartTime = intent.value)
            }
            is ReadBookIntent.EyeProtectionEndTimeChanged -> styleDelegate.updateEyeProtection {
                it.copy(eyeProtectionEndTime = intent.value)
            }
        }
    }

    // --- Lifecycle handlers (migrated from ReadBookController) ---

    private fun handleOnResume() {
        // Read time tracking
        ReadBook.isUiActive = true
        ReadBook.startReadSession()

        // Web book progress sync
        ReadBook.webBookProgress?.let {
            ReadBook.setProgress(it)
            ReadBook.webBookProgress = null
        }

        // Reader window and listener lifecycle is handled synchronously by the route controller.
    }

    private var justInitData = false

    private fun handleOnPause() {
        backupJob?.cancel()

        // Read time tracking
        ReadBook.isUiActive = false
        // 进度在离开页面时落库；开书流程本身不落，口径见 ReadBookLoadDelegate.initData。
        ReadBook.saveRead()
        ReadBook.stopAutoSaveSession()
        ReadBook.commitReadSession()
        ReadBook.cancelPreDownloadTask()

        if (!BuildConfig.DEBUG) {
            if (backupSettingsGateway.currentSettings.syncBookProgressPlus) {
                ReadBook.syncProgress()
            } else {
                ReadBook.uploadProgress()
            }
        }
        justInitData = false
    }

    private fun handleOnDispose() {
        backupJob?.cancel()
        ReadBook.cancelPreDownloadTask()
    }

    fun onNetworkChanged() {
        if (
            backupSettingsGateway.currentSettings.syncBookProgressPlus &&
            NetworkUtils.isAvailable() &&
            !justInitData
        ) {
            ReadBook.syncProgress(newProgressAction = { progress ->
                sureNewProgress(progress)
            })
        }
    }

    /**
     * Start the auto-backup job (called on page change).
     */
    fun startBackupJob() {
        backupJob?.cancel()
        backupJob = viewModelScope.launch(IO) {
            delay(5 * 60 * 1000) // 5 minutes
            ReadBook.book?.let { book ->
                uploadBookProgress(book)
                coroutineContext.ensureActive()
                _effects.tryEmit(ReadBookEffect.BackupNow)
            }
        }
    }

    private var backupJob: Job? = null

    private fun handleChangeSource() {
        if (readSettingsRepository.currentSettings.defaultSourceChangeAll) {
            _uiState.update { it.withSheet(ReadBookSheet.ChangeBookSource) }
        } else {
            handleChapterChangeSource()
        }
    }

    private fun handleChapterChangeSource() {
        val book = ReadBook.book ?: return
        val bookUrl = book.bookUrl
        val index = ReadBook.durChapterIndex
        val previousSheet = _uiState.value.activeSheet
        viewModelScope.launch {
            val chapter = bookRepository.getChapter(bookUrl, index) ?: return@launch
            if (!ReadBook.isCurrentBook(bookUrl) || index != ReadBook.durChapterIndex) return@launch
            val target = ReadBookSheet.ChangeChapterSource(
                ChapterSourceTarget(bookUrl, index, chapter.title, chapter.url, book.origin)
            )
            _uiState.update { if (it.activeSheet == previousSheet) it.withSheet(target) else it }
        }
    }

    // --- ReadBook 回调（归属见下）---
    //
    // 渲染子集（upContent/upContentAwait/pageChanged/contentLoadFinish/
    // upPageAnim/cancelSelect/onLayoutPageCompleted）归 UI 层渲染控制器
    // （ReadBook.renderCallBack）。
    // 状态子集（upMenuView/loadChapterList/notifyBookChanged/sureNewProgress）
    // 归 LegacyReaderSession，本 VM 通过 collectReaderSessionEvents() 订阅。
    // 业务状态刷新另有 collectReaderSession() 反应式收集 ReadBook.snapshot 驱动。
    // 下面两个是私有函数而非 override——除了会话事件，VM 自己也在若干处直接调用。

    private fun loadChapterList(book: Book) {
        ReadBook.upMsg(context.getString(R.string.toc_updateing))
        loadDelegate.doLoadChapterList(book)
    }

    private fun sureNewProgress(progress: BookProgress) {
        _uiState.update {
            it.copy(activeDialog = ReadBookDialog.ConfirmRestoreProgress(progress))
        }
    }

    /**
     * 首次内容渲染完成——由渲染控制器（renderCallBack.contentLoadFinish）幂等调用。
     * `isInitFinish` 是纯业务/UI 标志，不属于渲染，故留在 VM。
     */
    fun markInitFinished() {
        if (!_uiState.value.isInitFinish) {
            _uiState.update { it.copy(isInitFinish = true) }
        }
    }

    // --- EventBus Bridge ---

    private inline fun <reified T> eventFlow(tag: String) = callbackFlow {
        val obs = androidx.lifecycle.Observer<T> { trySend(it) }
        com.jeremyliao.liveeventbus.LiveEventBus.get<T>(tag).observeForever(obs)
        awaitClose {
            com.jeremyliao.liveeventbus.LiveEventBus.get<T>(tag).removeObserver(obs)
        }
    }

    private inline fun <reified T> eventFlowSticky(tag: String) = callbackFlow {
        val obs = androidx.lifecycle.Observer<T> { trySend(it) }
        com.jeremyliao.liveeventbus.LiveEventBus.get<T>(tag).observeStickyForever(obs)
        awaitClose {
            com.jeremyliao.liveeventbus.LiveEventBus.get<T>(tag).removeObserver(obs)
        }
    }

    private fun collectEventBus() {
        viewModelScope.launch {
            eventFlow<String>(EventBus.TIME_CHANGED).collect { time ->
                pageTime = time
                _effects.tryEmit(ReadBookEffect.UpTime)
            }
        }
        viewModelScope.launch {
            eventFlow<Int>(EventBus.BATTERY_CHANGED).collect { level ->
                pageBatteryPercent = level
                _effects.tryEmit(ReadBookEffect.UpBattery(level))
            }
        }
        viewModelScope.launch {
            ReadConfigUpdateBus.events.collect { actions ->
                rebuildReadConfigSnapshots()
                emitEffectWhenSubscribed(ReadBookEffect.UpdateReaderConfig(actions))
            }
        }
        viewModelScope.launch {
            // 听书播放界面的「经典控制」返回阅读界面时，直接落到经典朗读控制页。
            // 播放界面盖上来后阅读器子树已销毁，只能靠这条通道把意图带回存活的 ViewModel。
            ReadAloudControlsRequestBus.events.collect {
                onIntent(ReadBookIntent.OpenClassicReadAloudControls)
            }
        }
        viewModelScope.launch {
            var previousStatus: ReadAloudSessionStatus? = null
            readAloudDelegate.readerSessions.collect { (session, ownsReader) ->
                val status = session.status
                val info = session.playback
                _uiState.update { state ->
                    state.copy(
                        isReadAloudRunning = ownsReader && status != ReadAloudSessionStatus.Idle,
                        isReadAloudPaused = ownsReader && status == ReadAloudSessionStatus.Paused,
                        readAloudFollow = !ownsReader || session.followReadAloudPosition,
                        readAloudEngineName = info.engineName,
                        readAloudCharacterName = info.characterName,
                        readAloudRoleType = info.roleType,
                        readAloudChapterPosition = info.chapterPosition,
                        readAloudChapterLength = info.chapterLength,
                        readAloudTtsTimer = session.timerMinutes,
                    )
                }
                if (previousStatus != null && previousStatus != status &&
                    (status == ReadAloudSessionStatus.Idle ||
                        status == ReadAloudSessionStatus.Paused)
                ) {
                    _readAloudProgress.value = null
                    _effects.tryEmit(ReadBookEffect.UpAloudState)
                }
                previousStatus = status
            }
        }
        viewModelScope.launch {
            eventFlow<Int>(EventBus.READ_ALOUD_DS).collect { minute ->
                _uiState.update { it.copy(readAloudTtsTimer = minute.coerceAtLeast(0)) }
            }
        }
        viewModelScope.launch {
            @Suppress("UNCHECKED_CAST")
            eventFlow<List<SearchResult>>(EventBus.SEARCH_RESULT).collect { results ->
                _uiState.update { it.copy(searchResultList = results.toImmutableList()) }
            }
        }
        viewModelScope.launch {
            eventFlow<Boolean>(EventBus.UP_SEEK_BAR).collect {
                refreshFromReadBook()
                _effects.tryEmit(ReadBookEffect.UpSeekBar)
            }
        }
        viewModelScope.launch {
            eventFlow<Boolean>(EventBus.REFRESH_BOOK_CONTENT).collect {
                _effects.tryEmit(ReadBookEffect.RefreshBookContent)
            }
        }
        viewModelScope.launch {
            eventFlow<Boolean>(EventBus.MEDIA_BUTTON).collect { play ->
                if (play) {
                    _effects.tryEmit(ReadBookEffect.ToggleReadAloud)
                } else {
                    ReadBook.readAloud(!BaseReadAloudService.pause)
                }
            }
        }
        viewModelScope.launch {
            eventFlowSticky<ReadAloudProgress>(EventBus.TTS_PROGRESS).collect { progress ->
                readAloudDelegate.updateProgress(progress)
            }
        }
    }

    private fun collectReadPreferences() {
        viewModelScope.launch {
            var previous: ReadPreferences? = null
            readSettingsRepository.preferences.collect { preferences ->
                val old = previous
                previous = preferences
                _readPreferences.value = preferences
                refreshFromReadBook()
                // 网格列数等阅读设置变化也须同步样式投影。
                _uiState.update { it.copy(styleConfig = buildStyleConfig()) }
                if (!preferences.hasMenuClickArea()) {
                    readSettingsRepository.setClickAction(PreferKey.clickActionMC, 0)
                }
                if (old != null && old.keepLight != preferences.keepLight) {
                    _effects.tryEmit(ReadBookEffect.UpScreenTimeOut)
                }
                if (old != null && old.screenOrientation != preferences.screenOrientation) {
                    _effects.tryEmit(ReadBookEffect.SetOrientation)
                }
            }
        }
    }

    private suspend fun syncReadPreferencesSnapshot() {
        val preferences = readSettingsRepository.preferences.first()
        _readPreferences.value = preferences
    }

    fun setFontFolder(value: String) {
        viewModelScope.launch {
            readSettingsRepository.setFontFolder(value)
        }
    }

    private fun ReadPreferences.hasMenuClickArea(): Boolean {
        return clickActionTL * clickActionTC * clickActionTR *
                clickActionML * clickActionMC * clickActionMR *
                clickActionBL * clickActionBC * clickActionBR == 0
    }

    // --- State Sync ---

    private fun buildStyleConfig(): ReadBookStyleConfig {
        val config = ReadBookConfig
        val actualConfig = config.config
        val dur = config.durConfig
        val styleState = readBookStyleConfigRepository.currentState
        return ReadBookStyleConfig(
            styleSelect = config.styleSelect,
            styleName = dur.name.ifBlank { "文字" },
            bgAlpha = config.bgAlpha.toFloat(),
            bgType = dur.bgType,
            bgStr = dur.bgStr,
            darkStatusIcon = dur.getDarkStatusIcon(),
            bgTypeNight = dur.bgTypeNight,
            bgStrNight = dur.bgStrNight,
            darkStatusIconNight = dur.getDarkStatusIconNight(),
            bgTypeEInk = dur.bgTypeEInk,
            bgStrEInk = dur.bgStrEInk,
            darkStatusIconEInk = dur.getDarkStatusIconEInk(),
            textSize = config.textSize,
            textColor = dur.getTextColor(),
            textColorNight = dur.getTextColorNight(),
            textColorEInk = dur.getTextColorEInk(),
            textFont = config.textFont,
            titleFont = config.titleFont,
            pageAnim = actualConfig.getPageAnim(),
            pageAnimEInk = actualConfig.getPageAnimEInk(),
            pageAnimSpeed = actualConfig.getPageAnimSpeed(),
            shareLayout = config.shareLayout,
            gridColumns = readSettingsRepository.currentSettings.themeGridColumns,
            menuBgColorDay = dur.menuBgColor(isNight = false),
            menuBgColorNight = dur.menuBgColor(isNight = true),
            menuAccentColorDay = dur.menuAccentColor(isNight = false),
            menuAccentColorNight = dur.menuAccentColor(isNight = true),
            configCount = styleState.items.size,
            styleItems = styleState.items.toImmutableList(),
        )
    }

    private fun buildSheetConfig(): ReadSheetConfigUiState = ReadSheetConfigUiState(
        textSize = ReadBookConfig.textSize,
        letterSpacing = ReadBookConfig.letterSpacing,
        lineSpacing = ReadBookConfig.lineSpacingExtra,
        paragraphSpacing = ReadBookConfig.paragraphSpacing,
        paragraphIndentCount = ReadBookConfig.paragraphIndent.length,
        textItalic = ReadBookConfig.textItalic,
        textBold = ReadBookConfig.textBold,
        chineseConverterType = readSettingsRepository.currentSettings.chineseConverterType,
        textColor = ReadBookConfig.durConfig.curTextColor(),
        textAccentColor = ReadBookConfig.durConfig.curTextAccentColor(),
        titleMode = ReadBookConfig.titleMode,
        titleBold = ReadBookConfig.titleBold,
        titleSegType = ReadBookConfig.titleSegType,
        titleSegDistance = ReadBookConfig.titleSegDistance,
        titleSegFlag = ReadBookConfig.titleSegFlag,
        titleSegScaling = ReadBookConfig.titleSegScaling,
        titleLineSpacingExtra = ReadBookConfig.titleLineSpacingExtra,
        titleLineSpacingSub = ReadBookConfig.titleLineSpacingSub,
        titleSize = ReadBookConfig.titleSize,
        titleSizeRelative = ReadBookConfig.resolvedTitleSizeRelative,
        titleTopSpacing = ReadBookConfig.titleTopSpacing,
        titleBottomSpacing = ReadBookConfig.titleBottomSpacing,
        titleColor = ReadBookConfig.titleColor,
        titleColorNight = ReadBookConfig.titleColorNight,
        // 白天/夜间各自那一份（不是当前生效值）：规则弹层要能单独预览另一套。
        textColorDay = ReadBookConfig.textColorDay,
        textColorNight = ReadBookConfig.textColorNight,
        bgColorDay = ReadBookConfig.previewBackgroundColor(isNightTheme = false),
        bgColorNight = ReadBookConfig.previewBackgroundColor(isNightTheme = true),
        textShadow = ReadBookConfig.textShadow,
        textShadowColor = ReadBookConfig.durConfig.curTextShadowColor(),
        shadowRadius = ReadBookConfig.shadowRadius,
        shadowDx = ReadBookConfig.shadowDx,
        shadowDy = ReadBookConfig.shadowDy,
        underline = ReadBookConfig.underline,
        dottedLine = ReadBookConfig.dottedLine,
        underlineExtend = ReadBookConfig.underlineExtend,
        underlineColor = ReadBookConfig.durConfig.curUnderlineColor(),
        underlineHeight = ReadBookConfig.underlineHeight,
        underlinePadding = ReadBookConfig.underlinePadding,
        dottedBase = ReadBookConfig.durConfig.dottedBase,
        dottedRatio = ReadBookConfig.durConfig.dottedRatio,
        paddingTop = ReadBookConfig.paddingTop,
        paddingBottom = ReadBookConfig.paddingBottom,
        paddingLeft = ReadBookConfig.paddingLeft,
        paddingRight = ReadBookConfig.paddingRight,
        headerPaddingTop = ReadBookConfig.headerPaddingTop,
        headerPaddingBottom = ReadBookConfig.headerPaddingBottom,
        headerPaddingLeft = ReadBookConfig.headerPaddingLeft,
        headerPaddingRight = ReadBookConfig.headerPaddingRight,
        footerPaddingTop = ReadBookConfig.footerPaddingTop,
        footerPaddingBottom = ReadBookConfig.footerPaddingBottom,
        footerPaddingLeft = ReadBookConfig.footerPaddingLeft,
        footerPaddingRight = ReadBookConfig.footerPaddingRight,
        headerFont = ReadBookConfig.headerFont,
        footerFont = ReadBookConfig.footerFont,
        headerFontSize = ReadBookConfig.headerFontSize,
        footerFontSize = ReadBookConfig.footerFontSize,
        applyHeaderStyle = ReadBookConfig.applyHeaderStyle,
        tipDividerColor = ReadBookConfig.tipDividerColor,
        headerMode = ReadBookConfig.headerMode,
        footerMode = ReadBookConfig.footerMode,
        showHeaderLine = ReadBookConfig.showHeaderLine,
        showFooterLine = ReadBookConfig.showFooterLine,
        tipHeaderLeft = ReadBookConfig.tipHeaderLeft,
        tipHeaderMiddle = ReadBookConfig.tipHeaderMiddle,
        tipHeaderRight = ReadBookConfig.tipHeaderRight,
        tipFooterLeft = ReadBookConfig.tipFooterLeft,
        tipFooterMiddle = ReadBookConfig.tipFooterMiddle,
        tipFooterRight = ReadBookConfig.tipFooterRight,
        customTipHeaderLeft = ReadBookConfig.customTipHeaderLeft,
        customTipHeaderMiddle = ReadBookConfig.customTipHeaderMiddle,
        customTipHeaderRight = ReadBookConfig.customTipHeaderRight,
        customTipFooterLeft = ReadBookConfig.customTipFooterLeft,
        customTipFooterMiddle = ReadBookConfig.customTipFooterMiddle,
        customTipFooterRight = ReadBookConfig.customTipFooterRight,
        tipHeaderColor = ReadBookConfig.tipHeaderColor,
        tipHeaderColorNight = ReadBookConfig.tipHeaderColorNight,
        tipFooterColor = ReadBookConfig.tipFooterColor,
        tipFooterColorNight = ReadBookConfig.tipFooterColorNight,
        textFullJustify = readSettingsRepository.currentSettings.textFullJustify,
        textBottomJustify = readSettingsRepository.currentSettings.textBottomJustify,
        configNames = readBookStyleConfigRepository.currentState.items.map { it.name }
            .filter { it.isNotBlank() }
            .toImmutableList(),
    )

    /**
     * uiState 快照与 [seekState] 一起同步。定位字段独立成流（见 [ReadSeekUiState]）之后，
     * 每个投影 `syncFromReadBook` 的发布点都必须顺带刷新它，否则进度条会停在旧位置。
     */
    private fun refreshFromReadBook() {
        _uiState.update { syncFromReadBook(it) }
        publishSeek()
    }

    private fun publishSeek() {
        _seekState.update {
            it.copy(
                seekProgress = calculateSeekProgress(),
                seekMax = calculateSeekMax(),
                readingAnchorAvailable = ReadBook.hasReadingAnchor(),
            )
        }
    }

    private fun syncFromReadBook(current: ReadBookUiState): ReadBookUiState {
        val book = ReadBook.book
        val chapterInput = ReadBook.readerChapterInputWindow.current
        val translationStatus = aiDelegate.observeChapterTranslation(book, ReadBook.durChapterIndex)
        return current.copy(
            book = book,
            bookSource = ReadBook.bookSource,
            chapterSource = chapterInput?.takeIf {
                it.book.bookUrl == book?.bookUrl && it.chapter.index == ReadBook.durChapterIndex
            }?.chapterSource,
            bookName = book?.name ?: "",
            chapterName = chapterInput?.displayTitle ?: "",
            chapterUrl = chapterInput?.chapter?.url ?: "",
            chapterSize = ReadBook.chapterSize,
            chapterPayable = chapterInput?.isPayable == true,
            durChapterIndex = ReadBook.durChapterIndex,
            durChapterPos = ReadBook.durChapterPos,
            isLocalBook = ReadBook.isLocalBook,
            msg = ReadBook.msg,
            readAloudDetachReminderEnabled = ReadBookConfig.readAloudDetachReminderEnabled,
            replaceRuleEnabled = book?.getUseReplaceRule(
                otherSettingsGateway.currentSettings.replaceEnableDefault
            ) ?: false,
            effectiveReplaceCount = chapterInput?.content?.effectiveReplaceRules?.size ?: 0,
            effectiveContentProcessCount = chapterInput?.content?.effectiveContentProcesses?.size ?: 0,
            effectiveReplaceRules = chapterInput?.content?.effectiveReplaceRules.orEmpty().toImmutableList(),
            chineseConverterActive = readSettingsRepository.currentSettings.chineseConverterType > 0,
            translationMode = book?.getTranslationMode() ?: false,
            translationStatus = translationStatus,
            isLocalTxt = book?.isLocalTxt == true,
            isEpub = book?.isEpub == true,
            useReplaceRule = book?.getUseReplaceRule(
                otherSettingsGateway.currentSettings.replaceEnableDefault
            ) ?: false,
            reSegment = book?.getReSegment() ?: false,
            delRubyTag = book?.getDelTag(Book.rubyTag) ?: false,
            delHTag = book?.getDelTag(Book.hTag) ?: false,
            sameTitleRemoved = chapterInput?.content?.sameTitleRemoved ?: false,
            isReadingProgressSyncConfigured = isReadingProgressSyncConfigured(),
            menuConfig = ReadMenuConfig(
                titleBarIconPosition = ReadBookConfig.titleBarIconPosition,
                showTitleBarIcons = ReadBookConfig.showTitleBarIcons,
                readMenuFloatingBottomBar = ReadBookConfig.readMenuFloatingBottomBar,
                readMenuBottomCornerRadius = ReadBookConfig.readMenuBottomCornerRadius,
                readMenuIconItemsPerRow = ReadBookConfig.readMenuIconItemsPerRow,
                readMenuIconRowCount = ReadBookConfig.readMenuIconRowCount,
                readMenuBorderWidth = ReadBookConfig.readMenuBorderWidth,
                readMenuBorderColor = ReadBookConfig.readMenuBorderColor,
                readMenuBorderColorNight = ReadBookConfig.readMenuBorderColorNight,
                readMenuTextColor = ReadBookConfig.readMenuTextColor,
                readMenuTextColorNight = ReadBookConfig.readMenuTextColorNight,
                readMenuBlurAlpha = ReadBookConfig.readMenuBlurAlpha,
                readMenuBlurColor = ReadBookConfig.readMenuBlurColor,
                readMenuBlurColorNight = ReadBookConfig.readMenuBlurColorNight,
                readMenuPaletteStyle = ReadBookConfig.readMenuPaletteStyle,
                readMenuBlurRadius = ReadBookConfig.readMenuBlurRadius,
                readMenuLensRadius = ReadBookConfig.readMenuLensRadius,
                readMenuTopBarBlurMode = ReadBookConfig.readMenuTopBarBlurMode,
                readMenuBottomBarBlurMode = ReadBookConfig.readMenuBottomBarBlurMode,
                readMenuTopBarLiquidGlassButtons = ReadBookConfig.readMenuTopBarLiquidGlassButtons,
                readMenuTopBarMergeButtons = ReadBookConfig.readMenuTopBarMergeButtons,
                readMenuTopBarTitleCapsule = ReadBookConfig.readMenuTopBarTitleCapsule,
                readMenuBottomBarLiquidGlassButtons = ReadBookConfig.readMenuBottomBarLiquidGlassButtons,
                readMenuFloatingIconLiquidGlass = ReadBookConfig.readMenuFloatingIconLiquidGlass,
                readMenuTopBarBlurStyle = ReadBookConfig.readMenuTopBarBlurStyle,
                readMenuBottomBarBlurStyle = ReadBookConfig.readMenuBottomBarBlurStyle,
                readMenuIconStyle = ReadBookConfig.readMenuIconStyle,
                titleBarIconStyle = ReadBookConfig.titleBarIconStyle,
                readMenuIconShowText = ReadBookConfig.readMenuIconShowText,
                readSliderMode = ReadBookConfig.readSliderMode,
                titleBarCustomIcons = ReadBookConfig.titleBarCustomIcons.toImmutableMap(),
                readMenuCustomIcons = ReadBookConfig.readMenuCustomIcons.toImmutableMap(),
                titleBarButtons = current.menuConfig.titleBarButtons,
                bottomBarButtons = current.menuConfig.bottomBarButtons,
                titleBarActions = current.menuConfig.titleBarActions,
                moreActionItems = buttonConfigDelegate
                    .parseMoreActions(readSettingsRepository.currentSettings.moreActionsConfig)
                    .toImmutableList(),
                showBrightnessView = ReadBookConfig.showBrightnessView,
                brightnessVwPos = ReadBookConfig.brightnessVwPos,
                readBrightness = ReadBookConfig.readBrightness,
                brightnessAuto = ReadBookConfig.brightnessAuto,
                showMenuIcon = ReadBookConfig.showMenuIcon,
                titleBarCompact = ReadBookConfig.titleBarCompact,
            ),
        )
    }

    private fun calculateSeekProgress(): Int {
        return when (readSettingsRepository.currentSettings.progressBarBehavior) {
            "page" -> composePagePosition
                ?.takeIf { it.chapterIndex == ReadBook.durChapterIndex }
                ?.pageIndex
                ?: ReadBook.durPageIndex
            else -> ReadBook.durChapterIndex
        }
    }

    private fun calculateSeekMax(): Int {
        return when (readSettingsRepository.currentSettings.progressBarBehavior) {
            "page" -> composePagePosition
                ?.takeIf { it.chapterIndex == ReadBook.durChapterIndex }
                ?.pageCount
                ?.minus(1)
                ?: 0
            else -> ReadBook.chapterSize - 1
        }
    }

    // --- Business Logic ---

    /**
     * 当前会话书籍的当前章节。
     *
     * VM 不直连 Room DAO，书籍/目录读写一律经 [BookRepository]；取当前章统一从这里走。
     */
    private suspend fun currentChapter(): BookChapter? {
        val book = ReadBook.book ?: return null
        return bookRepository.getChapter(book.bookUrl, ReadBook.durChapterIndex)
    }

    // 开书 / 目录 / 换源 / 进度同步归 [ReadBookLoadDelegate]，这里只留外部入口的转发。

    suspend fun initReadBookConfig(request: ReadBookInitRequest) =
        loadDelegate.initReadBookConfig(request)

    fun initData(
        request: ReadBookInitRequest,
        initialBook: Book? = null,
        success: (() -> Unit)? = null,
    ) {
        _uiState.update { it.copy(inBookshelf = request.inBookshelf) }
        loadDelegate.initData(request, initialBook, success)
    }

    fun markJustInitData() {
        justInitData = true
    }

    fun changeTo(book: Book, toc: List<BookChapter>) = loadDelegate.changeTo(book, toc)

    fun changeTo(book: Book) = loadDelegate.changeTo(book)

    fun isReadingProgressSyncConfigured(): Boolean = loadDelegate.isReadingProgressSyncConfigured()

    /** 打开阅读菜单时补齐云端配置（上游 `onPrepareOptionsMenu` 的重算时机）。 */
    fun ensureReadingProgressSyncConfigured() = readingProgressSyncDelegate.ensureConfigured()

    suspend fun uploadBookProgress(book: Book) = loadDelegate.uploadBookProgress(book)

    fun openChapter(index: Int, durChapterPos: Int = 0, success: (() -> Unit)? = null) =
        ReadBook.openChapter(index, durChapterPos, success = success)
    fun openInternalBookLink(link: String) = bookmarkNavigateDelegate.navigateToInternalLink(link)

    fun removeFromBookshelf(success: (() -> Unit)? = null) {
        val book = ReadBook.book
        Coroutine.async {
            book?.delete()
        }.onSuccess {
            success?.invoke()
        }
    }

    private var closeReadBookKeepReadAloud = false

    private fun closeReadBook(keepReadAloud: Boolean = false) {
        closeReadBookKeepReadAloud = keepReadAloud
        val book = ReadBook.book
        if (!ReadBook.inBookshelf && book != null && otherSettingsGateway.currentSettings.showAddToShelfAlert) {
            _uiState.update {
                it.copy(activeDialog = ReadBookDialog.ConfirmAddToBookshelf(book.name))
            }
        } else if (!ReadBook.inBookshelf) {
            removeCurrentNotShelfBookAndFinish()
        } else {
            stopReadAloudForClose()
            _effects.tryEmit(ReadBookEffect.Finish)
        }
    }

    private fun stopReadAloudForClose() {
        if (closeReadBookKeepReadAloud || !ReadBook.isCurrentBookReadAloud) {
            return
        }
        // 「退出阅读时继续后台朗读」：读的是持久设置，不依赖本次退出来源
        // （标题栏关闭、返回手势、后台按钮走的是同一个 closeReadBook）。
        if (readAloudSettingsRepository.currentSettings.keepReadAloudOnExit) {
            return
        }
        ReadAloud.stop(context)
        _uiState.update { it.copy(isReadAloudRunning = false, isReadAloudPaused = false) }
    }

    private fun addCurrentBookToBookshelfAndFinish() {
        val book = ReadBook.book ?: return removeCurrentNotShelfBookAndFinish()
        execute {
            val toc = bookRepository.getChapters(book.bookUrl)
            book.removeType(BookType.notShelf)
            if (book.order == 0) {
                book.order = bookRepository.getMinOrder() - 1
            }
            bookRepository.insert(book)
            if (toc.isNotEmpty()) {
                bookRepository.insertChapters(*toc.toTypedArray())
            }
            ReadBook.inBookshelf = true
        }.onSuccess {
            _uiState.update { it.copy(activeDialog = null, inBookshelf = true) }
            stopReadAloudForClose()
            _effects.tryEmit(ReadBookEffect.Finish)
        }.onError {
            AppLog.put("添加书籍到书架失败", it)
            _effects.tryEmit(ReadBookEffect.ShowToast("添加书籍失败"))
        }
    }

    private fun removeCurrentNotShelfBookAndFinish() {
        _uiState.update { it.copy(activeDialog = null) }
        removeFromBookshelf {
            stopReadAloudForClose()
            _effects.tryEmit(ReadBookEffect.Finish)
        }
    }

    fun upBookSource(success: (() -> Unit)? = null) {
        execute {
            ReadBook.book?.let { book ->
                ReadBook.bookSource = bookSourceRepository.getBookSource(book.origin)
            }
        }.onSuccess {
            success?.invoke()
        }
    }

    private fun refreshCurrentChapter() {
        execute {
            ReadBook.book?.let { book ->
                currentChapter()?.let { chapter ->
                    BookHelp.delContent(book, chapter)
                    ReadBook.loadContent(ReadBook.durChapterIndex, resetPageOffset = false)
                }
            }
        }
    }

    // Backward-compatible alias for Activity
    fun refreshContentDur(book: Book) {
        refreshCurrentChapter()
    }

    private fun refreshContentAfter() {
        execute {
            ReadBook.book?.let { book ->
                bookRepository.getChapters(
                    book.bookUrl,
                    ReadBook.durChapterIndex,
                    book.totalChapterNum
                ).forEach { chapter ->
                    BookHelp.delContent(book, chapter)
                }
                ReadBook.loadContent(false)
            }
        }
    }

    // Backward-compatible alias for Activity
    fun refreshContentAfter(book: Book) {
        refreshContentAfter()
    }

    private fun refreshAllChapters() {
        execute {
            ReadBook.book?.let { book ->
                BookHelp.clearCache(book)
                ReadBook.loadContent(false)
            }
        }
    }

    // Backward-compatible alias for Activity
    fun refreshContentAll(book: Book) {
        refreshAllChapters()
    }

    private fun saveContent(book: Book, intent: ReadBookIntent.SaveChapterContent) {
        val chapterIndex = intent.target.chapterIndex
        execute {
            chapterSourceRepository.save(
                book, chapterIndex, intent.content, intent.origin, intent.originName,
                intent.target.chapterUrl, intent.themeFingerprint,
            )
            ReadBook.onChapterSourceContentChanged(book.bookUrl, chapterIndex)
            // 后台完成的单章换源可能对应非当前章：只落盘，不打断当前页重新排版/加载。
            if (ReadBook.isCurrentBook(book) && chapterIndex == ReadBook.durChapterIndex) {
                ReadBook.loadContent(chapterIndex, resetPageOffset = false, preserveReadAloudPosition = true)
            }
        }.onError {
            AppLog.put("单章换源保存失败", it)
            val message = if (it is ChapterSourceEditedException) {
                context.getString(R.string.reader_source_edited)
            } else {
                context.getString(R.string.reader_source_save_failed, it.localizedMessage)
            }
            _effects.tryEmit(ReadBookEffect.ShowToast(message))
        }
    }

    private fun restoreChapterSource(confirmed: Boolean = false, expected: ChapterSourceTarget? = null) {
        val state = _uiState.value
        if (state.restoringChapterSource) return
        val book = state.book ?: return
        val index = state.durChapterIndex
        val pending = pendingChapterSourceRestore
        pendingChapterSourceRestore = null
        _uiState.update { it.copy(restoringChapterSource = true, activeDialog = null) }
        execute {
            val target = if (confirmed) pending else chapterSourceRepository.prepare(book, index)
            if (target == null || target.bookUrl != book.bookUrl || target.chapterIndex != index ||
                (expected != null && (expected.bookUrl != target.bookUrl || expected.defaultOrigin != book.origin ||
                    expected.chapterIndex != index || expected.chapterUrl != target.chapter.url)) ||
                !ReadBook.isCurrentBook(book) || ReadBook.durChapterIndex != index
            ) {
                throw NoStackTraceException(context.getString(R.string.reader_source_stale))
            }
            if (target.hasManualChanges && !confirmed) {
                pendingChapterSourceRestore = target
                _uiState.update { it.copy(activeDialog = ReadBookDialog.ConfirmRestoreChapterSource) }
                return@execute
            }
            if (!chapterSourceRepository.restore(target, confirmed)) {
                throw NoStackTraceException(context.getString(R.string.reader_source_stale))
            }
            ReadBook.onChapterSourceContentChanged(book.bookUrl, index)
            if (ReadBook.isCurrentBook(book) && ReadBook.durChapterIndex == index) {
                ReadBook.loadContent(index, resetPageOffset = false, preserveReadAloudPosition = true)
            }
        }.onError {
            AppLog.put("恢复默认书源失败", it)
            _effects.tryEmit(ReadBookEffect.ShowToast(context.getString(R.string.reader_source_restore_failed, it.localizedMessage)))
        }.onFinally {
            _uiState.update { it.copy(restoringChapterSource = false) }
        }
    }

    fun reverseContent() {
        execute {
            val book = ReadBook.book ?: return@execute
            val chapter = currentChapter() ?: return@execute
            val content = BookHelp.getContent(book, chapter) ?: return@execute
            val stringBuilder = StringBuilder()
            content.toStringArray().forEach {
                stringBuilder.insert(0, it)
            }
            BookHelp.saveEditedText(book, chapter, stringBuilder.toString())
            ReadBook.loadContent(ReadBook.durChapterIndex, resetPageOffset = false)
        }
    }

    // Backward-compatible overload for Activity
    fun reverseContent(book: Book) {
        reverseContent()
    }

    /**
     * Compute the search result position and emit [ReadBookEffect.NavigateToSearchResult]
     * so the Controller can navigate and highlight.
     */
    private fun navigateToSearchResult(result: SearchResult) {
        val query = _uiState.value.searchContentQuery
        if (query.isEmpty()) return
        _effects.tryEmit(
            ReadBookEffect.NavigateToSearchResult(result)
        )
    }

    fun reverseRemoveSameTitle() {
        execute {
            val book = ReadBook.book ?: return@execute
            val chapterInput = ReadBook.readerChapterInputWindow.current ?: return@execute
            BookHelp.setRemoveSameTitle(
                book, chapterInput.chapter, !chapterInput.content.sameTitleRemoved
            )
            ReadBook.loadContent(ReadBook.durChapterIndex)
        }
    }

    fun refreshImage(src: String) {
        refreshImages(setOf(src))
    }

    /**
     * Re-fetch the supplied inline images. Theme changes use this same path as the
     * reader's explicit “refresh image” action so source-side JS is evaluated again.
     */
    fun refreshImages(sources: Set<String>) {
        if (sources.isEmpty()) return
        viewModelScope.launch {
            val refreshed = refreshImageFiles(sources)
            if (refreshed.isNotEmpty()) {
                _effects.tryEmit(ReadBookEffect.InvalidateReaderImages(refreshed))
            }
        }
    }

    /** Performs the file-cache half of image refresh before a renderer redraws it. */
    suspend fun refreshImageFiles(sources: Set<String>): Set<String> = withContext(IO) {
        val book = ReadBook.book ?: return@withContext emptySet()
        buildSet {
            sources.forEach { source ->
                val refreshed = runCatching {
                    ImageProvider.refreshImage(book, source, ReadBook.bookSource)
                }.getOrDefault(false)
                if (refreshed) add(source)
            }
        }
    }

    fun saveImage(src: String?) {
        src ?: return
        val book = ReadBook.book ?: return

        execute {
            val image = BookHelp.getImage(book, src)
            val byteArray = image.readBytes()
            val success = ImageSaveUtils.saveImageToGallery(
                context,
                byteArray,
                folderName = "Legado"
            )
            if (!success) throw NoStackTraceException("保存到相册失败")
        }.onError {
            _effects.tryEmit(ReadBookEffect.ShowToast("保存图片失败: ${it.localizedMessage}"))
        }.onSuccess {
            _effects.tryEmit(ReadBookEffect.ShowToast("已保存到相册"))
        }
    }

    private fun openReadMenuRoute(route: ReadBookMenuRoute) {
        _uiState.update {
            it.withMenuRoute(route, resetStack = true).copy(
                readAloudTtsTimer = if (
                    route == ReadBookMenuRoute.ReadAloud && BaseReadAloudService.isRun
                ) {
                    BaseReadAloudService.timeMinute.coerceAtLeast(0)
                } else {
                    it.readAloudTtsTimer
                },
            )
        }
    }

    @Suppress("LongMethod")
    private fun toggleTranslation() {
        val book = ReadBook.book ?: return
        val enabled = !book.getTranslationMode()
        book.setTranslationMode(enabled)
        book.save()
        _uiState.update { it.copy(translationMode = enabled) }
        ReadBook.loadContent(false)
    }

    /**
     * 重新翻译本章：清掉译文与分块缓存后重新加载，由 [ReadBook.loadContent] 重新发起翻译。
     *
     * 本章正在翻译时直接拦掉。`TranslationManager` 没有取消能力，删缓存不会停掉旧任务：
     * 旧任务仍会往同一个分块文件追加旧版本译文（`contentHash` 只认原文），
     * 新任务读到后会把旧块当成本次结果复用，最终产出新旧混排的译文。
     */
    private fun retranslateCurrentChapter() {
        val book = ReadBook.book ?: return
        viewModelScope.launch {
            val chapter = currentChapter() ?: return@launch
            if (TranslationManager.getChapterTaskStateFlow(book.bookUrl, chapter.index) != null) {
                _effects.tryEmit(ReadBookEffect.ShowToast(context.getString(R.string.retranslate_in_progress)))
                return@launch
            }
            TranslationManager.deleteTranslationCache(book, chapter)
            book.setTranslationMode(true)
            book.save()
            _uiState.update { it.copy(translationMode = true) }
            ReadBook.loadContent(false)
        }
    }

    fun disableSource() {
        execute {
            ReadBook.bookSource?.let {
                it.enabled = false
                bookSourceRepository.updateSources(it)
            }
        }
    }

    fun refreshSeekState() = publishSeek()

    fun updateComposeReaderPage(position: ReaderChapterPagePosition?, pageContext: ReaderPageContext?) {
        composePagePosition = position
        composePageContext = pageContext
        if (position == null || position.chapterIndex != ReadBook.durChapterIndex) return
        // 滚动热路径每次跨页都会调用，所以延迟到节拍间隙再发布，不与滚动争主线程。
        // 发布只写 [seekState]（底栏进度条与锚点胶囊各自收集，见 ReadSeekUiState）；
        // composePagePosition/Context 已同步更新，直读字段的路径不受影响。
        composeProgressJob?.cancel()
        composeProgressJob = viewModelScope.launch {
            delay(250L)
            publishComposeProgress()
        }
    }

    private fun publishComposeProgress() {
        val position = composePagePosition?.takeIf { it.chapterIndex == ReadBook.durChapterIndex } ?: return
        if (readSettingsRepository.currentSettings.progressBarBehavior == "page") {
            _seekState.update {
                it.copy(
                    seekProgress = position.pageIndex,
                    seekMax = position.pageCount.coerceAtLeast(1) - 1,
                )
            }
        }
    }

    private fun openChapterUrl() {
        if (ReadBook.isLocalBook) return
        viewModelScope.launch {
            val chapter = ReadBook.readerChapterInputWindow.current?.chapter
                ?: currentChapter()
                ?: return@launch
            val url = chapter.getAbsoluteURL()
            if (url.isBlank()) return@launch
            val useBrowser = readSettingsRepository.currentSettings.readUrlInBrowser
            if (useBrowser) {
                context.openUrl(url.substringBefore(",{"))
            } else {
                val bookSource = ReadBook.bookSource
                _effects.tryEmit(
                    ReadBookEffect.OpenWebView(
                        title = chapter.title,
                        url = url,
                        sourceOrigin = bookSource?.bookSourceUrl,
                        sourceName = bookSource?.bookSourceName,
                        sourceType = bookSource?.getSourceType(),
                    )
                )
            }
        }
    }

    private fun runSourceCustomButton(longClick: Boolean) {
        val source = ReadBook.bookSource?.takeIf { it.customButton } ?: return
        val book = ReadBook.book ?: return
        viewModelScope.launch {
            val chapter = currentChapter()
            _effects.tryEmit(
                ReadBookEffect.RunSourceCustomButton(
                    event = if (longClick) {
                        SourceCallBack.LONG_CLICK_CUSTOM_BUTTON
                    } else {
                        SourceCallBack.CLICK_CUSTOM_BUTTON
                    },
                    source = source,
                    book = book,
                    chapter = chapter,
                )
            )
        }
    }

    private fun toggleReadUrlInBrowser() {
        viewModelScope.launch {
            val current = readSettingsRepository.currentSettings.readUrlInBrowser
            val newValue = !current
            readSettingsRepository.update { it.copy(readUrlInBrowser = newValue) }
            _effects.tryEmit(
                ReadBookEffect.ShowToast(
                    context.getString(
                        if (newValue) R.string.open_by_browser else R.string.open_by_webview
                    )
                )
            )
        }
    }

    private fun showPayDialog() {
        val book = ReadBook.book ?: return
        if (book.isLocal) return
        viewModelScope.launch {
            val chapter = currentChapter()
            if (chapter == null) {
                _effects.tryEmit(ReadBookEffect.ShowToast(context.getString(R.string.no_chapter)))
                return@launch
            }
            _uiState.update {
                it.copy(activeDialog = ReadBookDialog.ConfirmChapterPay(chapter.title))
            }
        }
    }

    private fun confirmPayAction() {
        val book = ReadBook.book ?: return
        if (book.isLocal) return
        execute {
            val source = ReadBook.bookSource ?: throw NoStackTraceException("no book source")
            val chapter = currentChapter()
                ?: throw NoStackTraceException(context.getString(R.string.no_chapter))
            val payAction = source.getContentRule().payAction
            if (payAction.isNullOrBlank()) {
                throw NoStackTraceException("no pay action")
            }
            val analyzeRule = AnalyzeRule(book, source)
            analyzeRule.setCoroutineContext(coroutineContext)
            analyzeRule.setBaseUrl(chapter.url)
            analyzeRule.setChapter(chapter)
            analyzeRule.evalJS(payAction).toString() to chapter
        }.onSuccess(IO) { (result, chapter) ->
            if (result.isAbsUrl()) {
                _effects.tryEmit(
                    ReadBookEffect.OpenWebView(
                        title = context.getString(R.string.chapter_pay),
                        url = result,
                        sourceOrigin = ReadBook.bookSource?.bookSourceUrl,
                        sourceName = ReadBook.bookSource?.bookSourceName,
                        sourceType = ReadBook.bookSource?.getSourceType(),
                    )
                )
            } else if (result.isTrue()) {
                BookHelp.delContent(book, chapter)
                loadChapterList(book)
            }
        }.onError {
            AppLog.put("执行购买操作出错\n${it.localizedMessage}", it, true)
        }
    }

    private fun requestBooksDirPicker(reloadChapterList: Boolean) {
        pendingBooksDirReloadChapterList = reloadChapterList
        _effects.tryEmit(ReadBookEffect.OpenBooksDirPicker)
    }

    private fun onBooksDirSelected(uri: Uri) {
        viewModelScope.launch {
            otherSettingsGateway.update { it.copy(defaultBookTreeUri = uri.toString()) }
        }
        val reloadChapterList = pendingBooksDirReloadChapterList
        pendingBooksDirReloadChapterList = false
        val book = ReadBook.book ?: return
        if (reloadChapterList) {
            loadDelegate.doLoadChapterList(book)
        } else {
            execute { loadDelegate.initBook(book) }
        }
    }

    /** 关闭浮层前通知各业务域，再恢复被编辑面板收起的菜单。 */
    private fun dismissActiveSheet() {
        aiDelegate.onSheetDismissed(_uiState.value.activeSheet)
        when (_uiState.value.activeSheet) {
            is ReadBookSheet.HighlightRuleConfig -> highlightRuleDelegate.onSheetDismissed()
            is ReadBookSheet.Marking -> markingDelegate.onSheetDismissed()
            is ReadBookSheet.ContentEdit -> contentEditDelegate.onSheetDismissed()
            is ReadBookSheet.ContentProcesses,
            is ReadBookSheet.TextProcessing -> contentProcessDelegate.onSheetDismissed()
            else -> Unit
        }
        _uiState.update { it.withDismissedSheet() }
    }

    private fun exitSearch() {
        _uiState.update {
            it.copy(
                isShowingSearchResult = false,
                searchMenuVisible = false,
                activeDialog = if (ReadBook.lastBookProgress != null) {
                    ReadBookDialog.RestoreLastBookProgress
                } else {
                    it.activeDialog
                }
            )
        }
        _effects.tryEmit(ReadBookEffect.ExitSearch)
    }

    private fun navigateSearchResultByOffset(offset: Int) {
        val state = _uiState.value
        val currentIndex = state.searchResultIndex.coerceSearchResultIndex(
            state.searchResultList.size
        )
        val targetIndex = currentIndex + offset
        val result = state.searchResultList.getOrNull(targetIndex) ?: return
        ReadBook.saveCurrentBookProgress()
        _uiState.update { it.copy(searchResultIndex = targetIndex) }
        navigateToSearchResult(result)
    }

    override fun onCleared() {
        super.onCleared()
        if (ReadBook.isCurrentBookReadAloud && BaseReadAloudService.pause) {
            ReadAloud.stop(context)
        }
        readerSession.detach()
    }

    fun addToBookshelf(book: Book, toc: List<BookChapter>, success: (() -> Unit)? = null) {
        execute {
            book.removeType(BookType.notShelf)
            if (book.order == 0) {
                book.order = bookRepository.getMinOrder() - 1
            }
            bookRepository.insert(book)
            bookRepository.insertChapters(*toc.toTypedArray())
        }.onSuccess {
            success?.invoke()
        }.onError {
            AppLog.put("添加书籍到书架失败", it)
            _effects.tryEmit(ReadBookEffect.ShowToast("添加书籍失败"))
        }
    }

}

internal fun readStyleExportFileName(styleName: String): String {
    val safeName = styleName
        .trim()
        .replace(Regex("[\\\\/:*?\"<>|]"), "_")
        .trim('.')
        .ifBlank { "readConfig" }
    return "$safeName.zip"
}

private fun Int.coerceSearchResultIndex(resultSize: Int): Int {
    return if (resultSize <= 0) 0 else coerceIn(0, resultSize - 1)
}

private fun String.isHttpTtsImportUri(): Boolean {
    val uri = runCatching { Uri.parse(this) }.getOrNull() ?: return false
    return uri.scheme in setOf("legado", "yuedu")
            && uri.host == "import"
            && uri.path.equals("/httpTTS", ignoreCase = true)
}
