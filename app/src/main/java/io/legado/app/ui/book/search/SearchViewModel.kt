package io.legado.app.ui.book.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.legado.app.data.entities.BookSourcePart
import io.legado.app.data.entities.SearchBook
import io.legado.app.data.local.preferences.LocalPreferencesKeys
import io.legado.app.data.repository.SearchRepository
import io.legado.app.data.repository.SettingsRepository
import io.legado.app.domain.gateway.DownloadCacheSettingsGateway
import io.legado.app.domain.model.BookSearchScope
import io.legado.app.domain.model.ContentQualityConfig
import io.legado.app.domain.model.ContentQualityProgress
import io.legado.app.domain.model.MatchMode
import io.legado.app.domain.usecase.AddToBookshelfUseCase
import io.legado.app.domain.usecase.BookSearchRequest
import io.legado.app.domain.usecase.CheckBookContentQualityUseCase
import io.legado.app.domain.usecase.ExploreBooksUseCase
import io.legado.app.domain.usecase.ResolveBookShelfStateUseCase
import io.legado.app.domain.usecase.ResolveBookshelfConflictUseCase
import io.legado.app.ui.book.conflict.BookshelfConflictController
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentSetOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toImmutableMap
import kotlinx.collections.immutable.toImmutableSet
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import splitties.init.appCtx

@OptIn(ExperimentalCoroutinesApi::class)
class SearchViewModel(
    private val repository: SearchRepository,
    private val resolveBookShelfStateUseCase: ResolveBookShelfStateUseCase,
    private val searchSessionManager: BookSearchSessionManager,
    private val exploreBooksUseCase: ExploreBooksUseCase,
    private val addToBookshelfUseCase: AddToBookshelfUseCase,
    private val resolveBookshelfConflictUseCase: ResolveBookshelfConflictUseCase,
    private val checkBookContentQualityUseCase: CheckBookContentQualityUseCase,
    private val localPreferencesRepository: SettingsRepository,
    private val downloadCacheSettingsGateway: DownloadCacheSettingsGateway,
) : ViewModel() {

    private val searchLayoutMode = localPreferencesRepository
        .getPreference(LocalPreferencesKeys.SEARCH_LAYOUT_MODE, 0)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    fun toggleSearchLayout() {
        viewModelScope.launch {
            val newMode = if (searchLayoutMode.value == 0) 1 else 0
            localPreferencesRepository.updatePreference(
                LocalPreferencesKeys.SEARCH_LAYOUT_MODE, newMode
            )
        }
    }

    private val matchModeFlow = localPreferencesRepository
        .getPreference(LocalPreferencesKeys.MATCH_MODE, MatchMode.DEFAULT.value)
        .distinctUntilChanged()
        .map { MatchMode.of(it) }

    private val _uiState = MutableStateFlow(
        SearchUiState(
            scopeDisplay = SearchScope("").display,
            scopeDisplayNames = SearchScope("").displayNames.toImmutableList(),
            isAllScope = SearchScope("").isAll(),
            isSourceScope = SearchScope("").isSource(),
        )
    )
    val uiState = _uiState.asStateFlow()

    private val _effects = MutableSharedFlow<SearchEffect>(extraBufferCapacity = 16)
    val effects = _effects.asSharedFlow()

    private val conflictController = BookshelfConflictController(
        scope = viewModelScope,
        addToBookshelfUseCase = addToBookshelfUseCase,
        resolveBookshelfConflictUseCase = resolveBookshelfConflictUseCase,
    )

    private val queryFlow = MutableStateFlow("")
    private var persistedSearchScopeRaw = ""
    private var hasTemporaryScope = false
    private val searchScope = SearchScope("")
    private val searchScopeReady = CompletableDeferred<Unit>()
    private val preferenceWriteScope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    private var initializeJob: Job? = null
    private var lastInitializedKey: String? = null
    private var lastInitializedScopeRaw: String? = null
    private var hasInitialized = false
    private var lastSessionErrorVersion = 0L
    private var contentQualityJob: Job? = null
    private var expandedSourceJob: Job? = null

    init {
        syncScopeState()
        observeBookshelfConflict()
        observeSearchScope()
        observeEnabledGroups()
        observeEnabledSources()
        observeSearchResults()
        observeQueryHistory()
        observeQueryBookshelfHints()
        observeMatchMode()
        observeSearchSession()
        viewModelScope.launch {
            searchLayoutMode.collect { mode -> _uiState.update { it.copy(layoutMode = mode) } }
        }
    }

    private fun observeSearchSession() {
        viewModelScope.launch {
            searchSessionManager.state.collect { session ->
                applySessionState(session)
            }
        }
    }

    private fun applySessionState(session: BookSearchSessionState) {
        if (session.sessionId == 0L) return
        if (session.errorVersion > lastSessionErrorVersion) {
            lastSessionErrorVersion = session.errorVersion
            session.errorMessage
                ?.takeIf { it.isNotBlank() }
                ?.let { emitEffect(SearchEffect.ShowMessage(it)) }
        }
        val keyword = session.keyword
        if (keyword.isBlank() && session.results.isEmpty()) return

        val currentState = _uiState.value
        if (keyword.isNotBlank() && currentState.committedQuery != keyword) {
            queryFlow.value = keyword
            _uiState.update {
                it.copy(
                    query = keyword,
                    committedQuery = keyword,
                    showSuggestions = false,
                    contentQuality = ContentQualityUiState(),
                )
            }
        }
        _uiState.update { state ->
            val emptyAction = when {
                session.finishedEmpty && session.results.isEmpty() && !searchScope.isAll() -> {
                    SearchEmptyScopeAction(
                        scopeDisplay = searchScope.display,
                        wasMatchMode = state.matchMode,
                    )
                }

                session.results.isNotEmpty() -> null
                else -> state.emptyScopeAction
            }
            state.copy(
                isSearching = session.isSearching,
                isPaused = session.isPaused,
                isManualStop = session.isCancelled,
                searchFailed = session.errorMessage != null,
                hasMore = session.hasMore,
                processedSources = session.processedSources,
                totalSources = session.totalSources,
                emptyScopeAction = emptyAction,
            )
        }
    }

    fun onAddToShelf(book: SearchBook) {
        conflictController.addToShelf(book)
    }

    private fun observeBookshelfConflict() {
        viewModelScope.launch {
            conflictController.conflict.collect { conflict ->
                _uiState.update { it.copy(bookshelfConflict = conflict) }
            }
        }
        viewModelScope.launch {
            conflictController.isResolving.collect { resolving ->
                _uiState.update { it.copy(isResolvingBookshelfConflict = resolving) }
            }
        }
        viewModelScope.launch {
            conflictController.effects.collect { effect ->
                when (effect) {
                    is BookshelfConflictController.Effect.ShowMessage ->
                        _effects.emit(SearchEffect.ShowMessage(appCtx.getString(effect.messageRes)))
                }
            }
        }
    }

    fun onIntent(intent: SearchIntent) {
        when (intent) {
            is SearchIntent.Initialize -> initialize(intent.key, intent.scopeRaw)
            is SearchIntent.UpdateQuery -> updateQuery(intent.query, intent.showSuggestions)
            SearchIntent.SubmitSearch -> submitSearch()
            SearchIntent.LoadMore -> loadMore()
            SearchIntent.StopSearch -> stopSearch()
            SearchIntent.ClearSearchResults -> clearSearchResults()
            SearchIntent.PauseEngine -> searchSessionManager.pause()
            SearchIntent.ResumeEngine -> searchSessionManager.resume()
            is SearchIntent.UseHistoryKeyword -> {
                updateQuery(intent.keyword, showSuggestions = false)
                submitSearch(intent.keyword)
            }

            is SearchIntent.OpenSearchBook -> {
                emitEffect(
                    SearchEffect.OpenBookInfo(
                        name = intent.book.name,
                        author = intent.book.author,
                        bookUrl = intent.book.bookUrl,
                        origin = intent.book.origin,
                        coverPath = intent.book.coverUrl,
                        sharedCoverKey = intent.sharedCoverKey,
                    )
                )
            }

            is SearchIntent.AddToShelf -> conflictController.addToShelf(intent.book)

            SearchIntent.DismissBookshelfConflict -> conflictController.dismiss()

            is SearchIntent.OpenBookshelfConflictBook -> {
                // 先收起 Sheet 再导航：目标页与返回后的本页都会复用这份冲突状态，
                // 不收起来的话返回时 Sheet 会被重新显示并吃掉一次返回键。
                conflictController.dismiss()
                emitEffect(
                    SearchEffect.OpenBookInfo(
                        name = intent.summary.name,
                        author = intent.summary.author,
                        bookUrl = intent.summary.bookUrl,
                        origin = intent.summary.origin,
                        coverPath = intent.summary.displayCover,
                        sharedCoverKey = null,
                    )
                )
            }

            is SearchIntent.CoexistWithBookshelfConflict -> conflictController.coexist(
                intent.existingBookUrl,
                intent.options,
            )

            is SearchIntent.MigrateBookshelfConflict -> conflictController.migrate(
                intent.existingBookUrl,
                intent.options,
            )

            is SearchIntent.OpenBookshelfBook -> {
                emitEffect(
                    SearchEffect.OpenBookInfo(
                        name = intent.book.name,
                        author = intent.book.author,
                        bookUrl = intent.book.bookUrl,
                        origin = intent.book.origin,
                        coverPath = intent.book.getDisplayCover(),
                        sharedCoverKey = null,
                    )
                )
            }

            is SearchIntent.DeleteHistory -> viewModelScope.launch {
                repository.deleteSearchKeyword(intent.item)
            }

            is SearchIntent.SetClearHistoryDialogVisible -> {
                _uiState.update { it.copy(showClearHistoryDialog = intent.visible) }
            }

            SearchIntent.ConfirmClearHistory -> {
                _uiState.update { it.copy(showClearHistoryDialog = false) }
                viewModelScope.launch {
                    repository.clearSearchKeywords()
                }
            }

            is SearchIntent.SetScopeSheetVisible -> {
                _uiState.update { it.copy(showScopeSheet = intent.visible) }
            }

            is SearchIntent.SetSettingsSheetVisible -> {
                _uiState.update { it.copy(showSettingsSheet = intent.visible) }
            }

            SearchIntent.OpenContentQuality -> {
                _uiState.update {
                    it.copy(
                        showSettingsSheet = false,
                        contentQuality = it.contentQuality.copy(showSheet = true),
                    )
                }
            }

            SearchIntent.CloseContentQuality -> {
                contentQualityJob?.cancel()
                _uiState.update {
                    it.copy(contentQuality = it.contentQuality.copy(showSheet = false, isRunning = false))
                }
            }

            is SearchIntent.UpdateContentQualityChapterSpec -> _uiState.update {
                it.copy(contentQuality = it.contentQuality.copy(chapterSpec = intent.value))
            }

            is SearchIntent.UpdateContentQualityKeywords -> _uiState.update {
                it.copy(contentQuality = it.contentQuality.copy(keywords = intent.value))
            }

            is SearchIntent.UpdateContentQualitySkipHeadChars -> _uiState.update {
                it.copy(contentQuality = it.contentQuality.copy(skipHeadChars = intent.value))
            }

            SearchIntent.StartContentQuality -> startContentQuality()

            is SearchIntent.SetLayoutMode -> {
                _uiState.update { it.copy(layoutMode = intent.mode) }
                viewModelScope.launch {
                    localPreferencesRepository.updatePreference(
                        LocalPreferencesKeys.SEARCH_LAYOUT_MODE,
                        intent.mode,
                    )
                }
            }

            is SearchIntent.ToggleSourceType -> {
                _uiState.update { state ->
                    val current = state.selectedSourceTypes
                    val next = if (current.contains(intent.type)) {
                        (current - intent.type).toImmutableSet()
                    } else {
                        (current + intent.type).toImmutableSet()
                    }
                    state.copy(selectedSourceTypes = next)
                }
                restartCommittedSearchIfNeeded()
            }

            SearchIntent.ClearAllSourceTypes -> {
                _uiState.update { it.copy(selectedSourceTypes = persistentSetOf()) }
                restartCommittedSearchIfNeeded()
            }

            SearchIntent.SelectAllScope -> {
                val oldScope = searchScope.toString()
                searchScope.update("")
                persistSearchScope()
                syncScopeState(restartSearch = true, oldScope = oldScope)
            }

            is SearchIntent.ApplyScopeSelection -> applyScopeSelection(intent)
            is SearchIntent.ToggleScopeGroup -> toggleScopeGroup(intent.groupName)
            is SearchIntent.ToggleScopeSource -> toggleScopeSource(intent.source)
            is SearchIntent.RemoveScopeItem -> {
                val oldScope = searchScope.toString()
                searchScope.remove(intent.scopeName)
                persistSearchScope()
                syncScopeState(restartSearch = true, oldScope = oldScope)
            }

            is SearchIntent.SetMatchMode -> {
                _uiState.update { it.copy(matchMode = intent.mode) }
                viewModelScope.launch {
                    localPreferencesRepository.updatePreference(
                        LocalPreferencesKeys.MATCH_MODE, intent.mode.value
                    )
                }
                restartCommittedSearchIfNeeded()
            }

            SearchIntent.ConfirmEmptyScopeAction -> handleEmptyScopeActionConfirmed()
            SearchIntent.DismissEmptyScopeAction -> {
                _uiState.update { it.copy(emptyScopeAction = null) }
            }

            SearchIntent.OpenSourceManage -> emitEffect(SearchEffect.OpenSourceManage)

            is SearchIntent.ExpandSource -> {
                val state = _uiState.value
                if (state.expandedSourceUrl == intent.sourceUrl) {
                    _uiState.update { it.copy(showExpandedSource = true) }
                    return
                }
                _uiState.update {
                    it.copy(
                        expandedSourceUrl = intent.sourceUrl,
                        expandedSourceName = intent.sourceName,
                        expandedSourceBooks = persistentListOf(),
                        expandedSourceLoading = true,
                        expandedSourceEnd = false,
                        expandedSourceError = null,
                        expandedSourcePage = 1,
                        showExpandedSource = true,
                        expandedSourceSavedScrollIndex = 0,
                        expandedSourceSavedScrollOffset = 0,
                    )
                }
                loadExpandedSourcePage(intent.sourceUrl, page = 1)
            }

            SearchIntent.DismissExpandedSource -> {
                _uiState.update {
                    it.copy(showExpandedSource = false)
                }
            }

            SearchIntent.LoadMoreExpandedSource -> {
                val state = _uiState.value
                val sourceUrl = state.expandedSourceUrl ?: return
                if (state.expandedSourceLoading || state.expandedSourceEnd) return
                _uiState.update {
                    it.copy(
                        expandedSourceLoading = true,
                        expandedSourceError = null
                    )
                }
                loadExpandedSourcePage(sourceUrl, page = state.expandedSourcePage)
            }

            is SearchIntent.OpenExpandedSourceBook -> {
                emitEffect(
                    SearchEffect.OpenBookInfo(
                        name = intent.book.name,
                        author = intent.book.author,
                        bookUrl = intent.book.bookUrl,
                        origin = intent.book.origin,
                        coverPath = intent.book.coverUrl,
                        sharedCoverKey = intent.sharedCoverKey,
                    )
                )
            }

            is SearchIntent.SaveScrollState -> {
                _uiState.update {
                    it.copy(
                        savedScrollIndex = intent.index,
                        savedScrollOffset = intent.offset,
                    )
                }
            }

            is SearchIntent.SaveExpandedSourceScrollState -> {
                _uiState.update {
                    it.copy(
                        expandedSourceSavedScrollIndex = intent.index,
                        expandedSourceSavedScrollOffset = intent.offset,
                    )
                }
            }
        }
    }

    override fun onCleared() {
        // 搜索会话由应用级 BookSearchSessionManager 持有，离开页面不取消搜索。
        contentQualityJob?.cancel()
        super.onCleared()
    }

    private fun initialize(key: String?, scopeRaw: String?) {
        initializeJob?.cancel()
        initializeJob = viewModelScope.launch {
            searchScopeReady.await()
            initializeAfterScopeLoaded(key, scopeRaw)
        }
    }

    private fun initializeAfterScopeLoaded(key: String?, scopeRaw: String?) {
        val normalizedKey = key?.trim()
        val normalizedScopeRaw = scopeRaw?.takeIf { it.isNotBlank() }
        val isSameRequest = hasInitialized &&
                lastInitializedKey == normalizedKey &&
                lastInitializedScopeRaw == normalizedScopeRaw
        lastInitializedKey = normalizedKey
        lastInitializedScopeRaw = normalizedScopeRaw
        hasInitialized = true

        val temporaryScope = scopeRaw?.takeIf { it.isNotBlank() }
        if (temporaryScope != null) {
            hasTemporaryScope = true
            searchScope.update(temporaryScope, postValue = false)
            syncScopeState()
        } else if (hasTemporaryScope) {
            hasTemporaryScope = false
            searchScope.update(persistedSearchScopeRaw, postValue = false)
            syncScopeState()
        }

        // When the ViewModel already holds a keyword (committed or only typed)
        // or visible results, a search session is still alive. This happens when
        // returning from BookInfo — the LaunchedEffect re-fires but we must not
        // wipe the keyword, the source results or the bookshelf hint list.
        val state = _uiState.value
        val session = searchSessionManager.state.value
        val hasActiveSearch = state.committedQuery.isNotEmpty() ||
            state.query.isNotEmpty() ||
            state.results.isNotEmpty() ||
            session.keyword.isNotBlank() ||
            session.results.isNotEmpty()
        // 后台仍有搜索会话时，空参数回到搜索页直接恢复现场，不清空正在进行/已完成的结果。
        if (normalizedKey.isNullOrBlank() &&
            session.sessionId > 0L &&
            (session.keyword.isNotBlank() || session.results.isNotEmpty())
        ) {
            applySessionState(session)
            return
        }
        // 带同一个关键词回到搜索页时接回后台会话（搜索中/已暂停/已取消都保留结果）。
        if (!normalizedKey.isNullOrBlank() &&
            normalizedKey == session.keyword &&
            (session.isSearching || session.results.isNotEmpty())
        ) {
            applySessionState(session)
            return
        }
        if (isSameRequest && hasActiveSearch) return

        clearSearchResults()

        val initKey = normalizedKey.orEmpty()
        if (initKey.isNotEmpty()) {
            updateQuery(initKey, showSuggestions = false)
            submitSearch(initKey)
        } else if (key != null) {
            updateQuery(initKey, showSuggestions = true)
        }
    }

    private fun observeEnabledGroups() {
        viewModelScope.launch {
            repository.enabledGroups
                .catch { emit(emptyList()) }
                .collect { groups ->
                    _uiState.update { it.copy(enabledGroups = groups.toImmutableList()) }
                }
        }
    }

    private fun observeEnabledSources() {
        viewModelScope.launch {
            repository.enabledSources
                .catch { emit(emptyList()) }
                .collect { sources ->
                    _uiState.update { it.copy(enabledSources = sources.toImmutableList()) }
                }
        }
    }

    private fun observeSearchResults() {
        viewModelScope.launch {
            val snapshots = searchSessionManager.state.distinctUntilChanged { old, new ->
                old.sessionId == new.sessionId && old.results === new.results
            }
            val shelf = repository.bookshelfKeys
                .onStart { emit(emptySet()) }
                .distinctUntilChanged()
                .map { resolveBookShelfStateUseCase.indexed(it) }
            val matchMode = _uiState.map { it.matchMode }.distinctUntilChanged()
            combine(snapshots, shelf, matchMode) { session, resolveShelf, mode ->
                val items = session.results.sortedWithSearchPriority(session.keyword, mode)
                    .map { book ->
                        SearchResultItemUi(book, resolveShelf(book.name, book.author, book.bookUrl))
                    }.toImmutableList()
                session to items
            }.flowOn(Dispatchers.Default).conflate().collect { (session, items) ->
                val current = searchSessionManager.state.value
                if (session.sessionId == current.sessionId && session.results === current.results) {
                    _uiState.update { it.copy(results = items) }
                }
            }
        }
    }

    private fun observeQueryHistory() {
        viewModelScope.launch {
            queryFlow
                .map { it.trim() }
                .distinctUntilChanged()
                .flatMapLatest { repository.searchHistory(it) }
                .catch { emit(emptyList()) }
                .collect { history ->
                    _uiState.update { it.copy(history = history.toImmutableList()) }
                }
        }
    }

    private fun observeQueryBookshelfHints() {
        viewModelScope.launch {
            queryFlow
                .map { it.trim() }
                .distinctUntilChanged()
                .flatMapLatest { repository.searchBookshelf(it) }
                .catch { emit(emptyList()) }
                .collect { books ->
                    _uiState.update { it.copy(bookshelfHints = books.toImmutableList()) }
                }
        }
    }

    private fun observeMatchMode() {
        viewModelScope.launch {
            matchModeFlow.collect { mode ->
                _uiState.update { it.copy(matchMode = mode) }
            }
        }
    }

    private fun updateQuery(query: String, showSuggestions: Boolean) {
        val currentState = _uiState.value
        val isSameQuery = currentState.query == query
        val sameUiFlag = currentState.showSuggestions == showSuggestions
        if (isSameQuery && sameUiFlag) {
            return
        }
        if (showSuggestions && currentState.isSearching && !isSameQuery) {
            stopSearch(manualStop = false)
        }
        queryFlow.value = query
        _uiState.update {
            it.copy(
                query = query,
                showSuggestions = showSuggestions,
                emptyScopeAction = null,
            )
        }
    }

    private fun submitSearch(keyOverride: String? = null) {
        val keyword = keyOverride?.trim() ?: queryFlow.value.trim()
        if (keyword.isBlank()) return
        // IME 搜索键在部分输入法/搜索栏实现里会同时触发 onSearch 与 onKeyboardAction，
        // 同一关键词刚刚启动、尚未产生任何进度时忽略重复提交，避免书源请求被跑两遍。
        val runningSession = searchSessionManager.state.value
        val state = _uiState.value
        val types = state.selectedSourceTypes.takeIf { it.isNotEmpty() }
        if (runningSession.keyword == keyword &&
            runningSession.isSearching &&
            runningSession.processedSources == 0 &&
            state.committedQuery == keyword &&
            runningSession.matchMode == state.matchMode &&
            runningSession.scope.raw == searchScope.toString() &&
            runningSession.types == types
        ) {
            return
        }

        updateQuery(keyword, showSuggestions = false)

        expandedSourceJob?.cancel()
        contentQualityJob?.cancel()
        _uiState.update {
            it.copy(
                committedQuery = keyword,
                results = persistentListOf(),
                isSearching = true,
                isPaused = false,
                isManualStop = false,
                searchFailed = false,
                hasMore = true,
                processedSources = 0,
                totalSources = 0,
                emptyScopeAction = null,
                expandedSourceUrl = null,
                expandedSourceName = null,
                expandedSourceBooks = persistentListOf(),
                expandedSourceLoading = false,
                expandedSourceEnd = false,
                expandedSourceError = null,
                expandedSourcePage = 1,
                showExpandedSource = false,
                expandedSourceSavedScrollIndex = 0,
                expandedSourceSavedScrollOffset = 0,
                contentQuality = ContentQualityUiState(),
            )
        }

        viewModelScope.launch {
            repository.saveSearchKeyword(keyword)
        }
        searchSessionManager.start(
            BookSearchRequest(
                keyword = keyword,
                page = 1,
                scope = BookSearchScope(searchScope.toString()),
                matchMode = _uiState.value.matchMode,
                concurrency = downloadCacheSettingsGateway.currentSettings.threadCount,
                types = types,
            )
        )
    }

    private fun loadMore() {
        val state = _uiState.value
        if (state.isSearching) return
        if (state.committedQuery.isBlank()) return
        if (!state.hasMore) return

        _uiState.update { it.copy(showSuggestions = false) }
        searchSessionManager.loadMore(downloadCacheSettingsGateway.currentSettings.threadCount)
    }

    private fun stopSearch(manualStop: Boolean = true) {
        searchSessionManager.cancel(markCancelled = manualStop)
        _uiState.update {
            it.copy(
                isSearching = false,
                isPaused = false,
                isManualStop = manualStop || it.isManualStop,
            )
        }
    }

    private fun clearSearchResults() {
        stopSearch(manualStop = true)
        searchSessionManager.clear()
        expandedSourceJob?.cancel()
        contentQualityJob?.cancel()
        queryFlow.value = ""
        _uiState.update {
            it.copy(
                query = "",
                committedQuery = "",
                results = persistentListOf(),
                processedSources = 0,
                totalSources = 0,
                isSearching = false,
                isPaused = false,
                isManualStop = false,
                searchFailed = false,
                hasMore = true,
                showSuggestions = true,
                emptyScopeAction = null,
                expandedSourceUrl = null,
                expandedSourceName = null,
                expandedSourceBooks = persistentListOf(),
                expandedSourceLoading = false,
                expandedSourceEnd = false,
                expandedSourceError = null,
                expandedSourcePage = 1,
                showExpandedSource = false,
                expandedSourceSavedScrollIndex = 0,
                expandedSourceSavedScrollOffset = 0,
                contentQuality = ContentQualityUiState(),
            )
        }
    }

    private fun startContentQuality() {
        val state = _uiState.value
        if (state.isSearching || state.results.isEmpty()) return
        val configState = state.contentQuality
        val keywords = configState.keywords
            .split(',', '，', ';', '；', '\n', ' ', '\t')
            .map(String::trim)
            .filter(String::isNotBlank)
            .distinct()
        if (keywords.isEmpty()) return
        contentQualityJob?.cancel()
        _uiState.update {
            it.copy(
                contentQuality = configState.copy(
                    isRunning = true,
                    stage = null,
                    processedBooks = 0,
                    totalBooks = state.results.size,
                    currentBookName = "",
                    results = kotlinx.collections.immutable.persistentMapOf(),
                )
            )
        }
        contentQualityJob = viewModelScope.launch(Dispatchers.Default) {
            val config = ContentQualityConfig(
                chapterSpec = configState.chapterSpec,
                keywords = keywords,
                skipHeadChars = configState.skipHeadChars.toIntOrNull()?.coerceAtLeast(0) ?: 300,
            )
            runCatching {
                checkBookContentQualityUseCase.execute(
                    books = state.results.map { it.book },
                    config = config,
                    onProgress = ::updateContentQualityProgress,
                )
            }.onSuccess { results ->
                val resultMap = results.associate { result ->
                    result.bookKey to ContentQualityResultUi(
                        sourceName = result.sourceName,
                        sampledChapterCount = result.sampledChapterCount,
                        matchedChapterCount = result.matchedChapterCount,
                        keywordHits = result.keywordHits,
                        excluded = result.excluded,
                        errorMessage = result.errorMessage,
                    )
                }.toImmutableMap()
                _uiState.update {
                    it.copy(contentQuality = it.contentQuality.copy(isRunning = false, results = resultMap))
                }
            }.onFailure {
                if (it !is CancellationException) {
                    _uiState.update { state ->
                        state.copy(contentQuality = state.contentQuality.copy(isRunning = false))
                    }
                }
            }
        }
    }

    private fun updateContentQualityProgress(progress: ContentQualityProgress) {
        _uiState.update { state ->
            state.copy(
                contentQuality = state.contentQuality.copy(
                    stage = progress.stage,
                    processedBooks = progress.processedBooks,
                    totalBooks = progress.totalBooks,
                    currentBookName = progress.currentBookName,
                )
            )
        }
    }

    private fun toggleScopeGroup(groupName: String) {
        val oldScope = searchScope.toString()
        if (searchScope.isSource()) {
            searchScope.update("")
        }
        val selected = searchScope.displayNames.toMutableSet()
        if (selected.contains(groupName)) {
            selected.remove(groupName)
        } else {
            selected.add(groupName)
        }
        searchScope.update(selected.toList())
        persistSearchScope()
        syncScopeState(restartSearch = true, oldScope = oldScope)
    }

    private fun toggleScopeSource(source: BookSourcePart) {
        val oldScope = searchScope.toString()
        val selectedUrls = if (searchScope.isSource()) {
            searchScope.sourceUrls.toMutableSet()
        } else {
            mutableSetOf()
        }

        if (selectedUrls.contains(source.bookSourceUrl)) {
            selectedUrls.remove(source.bookSourceUrl)
        } else {
            selectedUrls.add(source.bookSourceUrl)
        }

        if (selectedUrls.isEmpty()) {
            searchScope.update("")
        } else {
            val selectedSources = _uiState.value.enabledSources.filter {
                selectedUrls.contains(it.bookSourceUrl)
            }
            searchScope.updateSources(selectedSources)
        }
        persistSearchScope()
        syncScopeState(restartSearch = true, oldScope = oldScope)
    }

    private fun handleEmptyScopeActionConfirmed() {
        val action = _uiState.value.emptyScopeAction ?: return
        _uiState.update { it.copy(emptyScopeAction = null) }

        if (action.wasMatchMode == MatchMode.EXACT) {
            _uiState.update { it.copy(matchMode = MatchMode.DEFAULT) }
            viewModelScope.launch {
                localPreferencesRepository.updatePreference(
                    LocalPreferencesKeys.MATCH_MODE, MatchMode.DEFAULT.value
                )
            }
        } else {
            searchScope.update("")
            persistSearchScope()
            syncScopeState()
        }

        restartCommittedSearchIfNeeded()
    }

    private fun restartCommittedSearchIfNeeded() {
        val state = _uiState.value
        val committed = state.committedQuery
        if (
            committed.isNotBlank() &&
            state.query.trim() == committed &&
            !state.showSuggestions &&
            !state.isManualStop
        ) {
            submitSearch(committed)
        }
    }

    private fun applyScopeSelection(intent: SearchIntent.ApplyScopeSelection) {
        val oldScope = searchScope.toString()
        when {
            intent.isSourceScope -> searchScope.updateSources(intent.sources)
            intent.groupNames.isNotEmpty() -> searchScope.update(intent.groupNames)
            else -> searchScope.update("")
        }
        persistSearchScope()
        syncScopeState(restartSearch = true, oldScope = oldScope)
    }

    private fun syncScopeState(
        restartSearch: Boolean = false,
        oldScope: String? = null,
    ) {
        val scopeChanged = oldScope == null || oldScope != searchScope.toString()
        _uiState.update {
            it.copy(
                scopeDisplay = searchScope.display,
                scopeDisplayNames = searchScope.displayNames.toImmutableList(),
                selectedScopeSourceUrls = searchScope.sourceUrls.toImmutableSet(),
                isAllScope = searchScope.isAll(),
                isSourceScope = searchScope.isSource(),
            )
        }
        if (restartSearch && scopeChanged) {
            restartCommittedSearchIfNeeded()
        }
    }

    private fun observeSearchScope() {
        viewModelScope.launch {
            localPreferencesRepository
                .getPreference(LocalPreferencesKeys.SEARCH_SCOPE, "")
                .distinctUntilChanged()
                .collect { scopeRaw ->
                    persistedSearchScopeRaw = scopeRaw
                    if (!hasTemporaryScope && scopeRaw != searchScope.toString()) {
                        searchScope.update(scopeRaw, postValue = false)
                        syncScopeState()
                    }
                    searchScopeReady.complete(Unit)
                }
        }
    }

    private fun persistSearchScope() {
        hasTemporaryScope = false
        persistedSearchScopeRaw = searchScope.toString()
        val scopeRaw = persistedSearchScopeRaw
        preferenceWriteScope.launch {
            localPreferencesRepository.updatePreference(
                LocalPreferencesKeys.SEARCH_SCOPE,
                scopeRaw
            )
        }
    }

    private fun loadExpandedSourcePage(sourceUrl: String, page: Int) {
        expandedSourceJob?.cancel()
        expandedSourceJob = viewModelScope.launch {
            val keyword = _uiState.value.committedQuery
            try {
                val result = exploreBooksUseCase.execute(
                    sourceUrl = sourceUrl,
                    moduleUrl = null,
                    args = null,
                    page = page,
                    key = keyword,
                )
                // 部分书源忽略页码并重复返回首页；不能把同一 URL 交给两个 LazyColumn 项。
                val previous = _uiState.value.expandedSourceBooks
                val books = withContext(Dispatchers.Default) {
                    (previous + result.books).distinctBy { it.bookUrl }.toImmutableList()
                }
                _uiState.update {
                    it.copy(
                        expandedSourceBooks = books,
                        expandedSourceLoading = false,
                        expandedSourceEnd = books.size == previous.size,
                        expandedSourcePage = page + 1,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        expandedSourceLoading = false,
                        expandedSourceError = e.message ?: "Unknown error",
                    )
                }
            }
        }
    }

    private fun emitEffect(effect: SearchEffect) {
        _effects.tryEmit(effect)
    }

    private fun Collection<SearchBook>.sortedWithSearchPriority(
        keyword: String,
        matchMode: MatchMode,
    ): List<SearchBook> {
        val equalBooks = arrayListOf<SearchBook>()
        val tagsBooks = arrayListOf<SearchBook>()
        val containsBooks = arrayListOf<SearchBook>()
        val otherBooks = arrayListOf<SearchBook>()
        forEach { book ->
            when {
                book.name.equals(keyword, ignoreCase = true) ||
                    book.author.equals(keyword, ignoreCase = true) -> equalBooks.add(book)
                book.kind?.contains(keyword, ignoreCase = true) == true -> tagsBooks.add(book)
                book.name.contains(keyword, ignoreCase = true) ||
                    book.author.contains(keyword, ignoreCase = true) -> containsBooks.add(book)
                matchMode == MatchMode.DEFAULT -> otherBooks.add(book)
            }
        }
        return buildList(size) {
            addAll(equalBooks.sortedByDescending { it.origins.size })
            addAll(tagsBooks.sortedByDescending { it.origins.size })
            addAll(containsBooks.sortedByDescending { it.origins.size })
            addAll(otherBooks)
        }
    }

    }
