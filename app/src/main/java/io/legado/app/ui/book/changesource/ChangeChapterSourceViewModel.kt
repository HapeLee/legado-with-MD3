package io.legado.app.ui.book.changesource

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.legado.app.R
import io.legado.app.constant.AppPattern
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.SearchBook
import io.legado.app.data.repository.SearchRepository
import io.legado.app.domain.gateway.ChangeSourceSettingsGateway
import io.legado.app.domain.model.ChapterMatchMode
import io.legado.app.domain.model.ChangeSourceSortMode
import io.legado.app.domain.usecase.ChangeSourceSearchUseCase
import io.legado.app.domain.usecase.GetChapterContentUseCase
import io.legado.app.help.book.primaryStr
import io.legado.app.model.webBook.ChapterContentResult
import io.legado.app.ui.book.search.SearchScope
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ChangeChapterSourceViewModel(
    private val changeSourceSearchUseCase: ChangeSourceSearchUseCase,
    private val getChapterContentUseCase: GetChapterContentUseCase,
    private val searchRepository: SearchRepository,
    private val changeSourceSettingsGateway: ChangeSourceSettingsGateway,
    private val sessionManager: ChangeSourceSearchSessionManager,
) : ViewModel() {

    private val initialSettings = changeSourceSettingsGateway.currentSettings
    private val _uiState = MutableStateFlow(
        ChangeChapterSourceUiState(
            checkAuthor = initialSettings.checkAuthor,
            loadInfo = initialSettings.loadInfo,
            loadToc = initialSettings.loadToc,
            loadWordCount = initialSettings.loadWordCount,
            chapterMatchMode = initialSettings.chapterMatchMode,
            sortMode = initialSettings.sortMode,
        )
    )
    val uiState = _uiState.asStateFlow()

    private val _effects = MutableSharedFlow<ChangeChapterSourceEffect>(extraBufferCapacity = 16)
    val effects = _effects.asSharedFlow()

    // Internal state
    private var oldBook: Book? = null
    private lateinit var target: ChapterSourceTarget
    private val screenKey = MutableStateFlow("")
    private val scoreVersion = MutableStateFlow(0)
    private var sessionKey: String = ""
    private var stateCollectJob: Job? = null
    private var tocJob: Job? = null
    private var contentJob: Job? = null
    private var requestVersion: Long = 0L
    private var lastErrorVersion: Long = 0
    private var selectedBook: Book? = null
    private var activeOrigin = ""

    // Scope state
    private val searchScope = SearchScope(initialSettings.searchScope)

    fun initData(book: Book, target: ChapterSourceTarget, activeOrigin: String) {
        val key = changeSourceChapterSessionKey(book, target.chapterIndex, target.chapterTitle)
        stateCollectJob?.cancel()
        this.oldBook = book
        if (sessionKey != key || this.target != target || this.activeOrigin != activeOrigin ||
            !sessionManager.hasSession(key)
        ) {
            requestVersion++
            tocJob?.cancel()
            contentJob?.cancel()
            selectedBook = null
            _uiState.update {
                it.copy(
                    showToc = false,
                    tocItems = persistentListOf(),
                    isLoadingToc = false,
                    currentTocIndex = -1,
                    selectedSourceName = "",
                    selectedBookKey = if (activeOrigin == book.origin) book.primaryStr() else "",
                    searchResults = persistentListOf(),
                )
            }
        }
        this.target = target
        this.activeOrigin = activeOrigin
        sessionKey = key
        sessionManager.getOrCreateSession(
            key = key,
            book = book,
            bookName = book.name,
            bookAuthor = book.author.replace(AppPattern.authorRegex, ""),
            fromReadBookActivity = true,
            chapterIndex = target.chapterIndex,
            chapterTitle = target.chapterTitle,
            activeOrigin = activeOrigin,
        )
        val session = sessionManager.stateFlow(key)
        stateCollectJob = viewModelScope.launch {
            launch {
                changeSourceSettingsGateway.settings.collect { settings ->
                    searchScope.update(settings.searchScope, postValue = false)
                    updateScopeState()
                    _uiState.update {
                        it.copy(
                            checkAuthor = settings.checkAuthor,
                            loadInfo = settings.loadInfo,
                            loadToc = settings.loadToc,
                            loadWordCount = settings.loadWordCount,
                            chapterMatchMode = settings.chapterMatchMode,
                            sortMode = settings.sortMode,
                        )
                    }
                }
            }
            launch {
                searchRepository.enabledGroups.collect { groups ->
                    _uiState.update { it.copy(enabledGroups = groups.toImmutableList()) }
                }
            }
            launch {
                searchRepository.enabledSources.collect { sources ->
                    _uiState.update { it.copy(enabledSources = sources.toImmutableList()) }
                }
            }
            launch {
                session.visibleResults(
                    screenKey,
                    uiState.map { it.loadWordCount },
                    uiState.map { it.sortMode },
                    scoreVersion,
                    chapter = true,
                ).collect { rows ->
                    val selected = if (activeOrigin == book.origin) book.primaryStr()
                    else rows.singleOrNull { it.book.origin == activeOrigin }?.key.orEmpty()
                    _uiState.update { it.copy(searchResults = rows, selectedBookKey = selected) }
                }
            }
            session.collect(::applySessionState)
        }
    }

    private fun applySessionState(state: ChangeSourceSearchSessionState) {
        if (state.errorVersion > lastErrorVersion) {
            lastErrorVersion = state.errorVersion
            _effects.tryEmit(
                state.errorMessage?.takeIf { it.isNotBlank() }?.let(ChangeChapterSourceEffect::ShowToast)
                    ?: ChangeChapterSourceEffect.ShowToastResource(R.string.change_source_search_failed)
            )
        }
        _uiState.update {
            it.copy(
                isSearching = state.isSearching,
                isPaused = state.isPaused,
                isCancelled = state.isCancelled,
                searchProgress = state.processedSources to state.currentSourceName,
                totalSourceCount = state.totalSources,
            )
        }
    }

    fun onIntent(intent: ChangeChapterSourceIntent) {
        when (intent) {
            is ChangeChapterSourceIntent.UpdateQuery -> {
                screenKey.value = intent.query.trim()
                _uiState.update { it.copy(searchQuery = intent.query) }
            }

            is ChangeChapterSourceIntent.StartStopSearch -> {
                if (_uiState.value.isSearching || _uiState.value.isPaused) {
                    cancelSearch()
                } else {
                    startSearch()
                }
            }

            is ChangeChapterSourceIntent.Refresh -> {
                startSearch()
            }

            is ChangeChapterSourceIntent.PauseSearch -> {
                if (sessionKey.isNotEmpty()) sessionManager.pause(sessionKey)
            }

            is ChangeChapterSourceIntent.ResumeSearch -> {
                if (sessionKey.isNotEmpty()) sessionManager.resume(sessionKey)
            }

            is ChangeChapterSourceIntent.CancelSearch -> {
                cancelSearch()
            }

            is ChangeChapterSourceIntent.SelectSource -> {
                selectSource(intent.searchBook)
            }

            is ChangeChapterSourceIntent.BackFromToc -> {
                requestVersion++
                tocJob?.cancel()
                contentJob?.cancel()
                selectedBook = null
                _uiState.update {
                    it.copy(
                        showToc = false,
                        tocItems = persistentListOf(),
                        isLoadingToc = false,
                        currentTocIndex = -1,
                    )
                }
            }

            is ChangeChapterSourceIntent.SelectChapter -> {
                selectChapter(intent.chapter)
            }
            // Options
            is ChangeChapterSourceIntent.SetCheckAuthor -> {
                if (_uiState.value.checkAuthor == intent.enabled) return
                _uiState.update { it.copy(checkAuthor = intent.enabled) }
                viewModelScope.launch {
                    changeSourceSettingsGateway.update { it.copy(checkAuthor = intent.enabled) }
                    if (sessionKey.isNotEmpty()) sessionManager.refreshAndSearch(sessionKey)
                }
            }

            is ChangeChapterSourceIntent.SetLoadInfo -> {
                _uiState.update { it.copy(loadInfo = intent.enabled) }
                val key = sessionKey
                viewModelScope.launch {
                    changeSourceSettingsGateway.update { it.copy(loadInfo = intent.enabled) }
                    if (intent.enabled && key.isNotEmpty()) {
                        sessionManager.enrichReturnedResults(key)
                    }
                }
            }

            is ChangeChapterSourceIntent.SetLoadToc -> {
                _uiState.update { it.copy(loadToc = intent.enabled) }
                val key = sessionKey
                viewModelScope.launch {
                    changeSourceSettingsGateway.update { it.copy(loadToc = intent.enabled) }
                    if (intent.enabled && key.isNotEmpty()) {
                        sessionManager.enrichReturnedResults(key)
                    }
                }
            }

            is ChangeChapterSourceIntent.SetLoadWordCount -> {
                _uiState.update { it.copy(loadWordCount = intent.enabled) }
                val key = sessionKey
                viewModelScope.launch {
                    changeSourceSettingsGateway.update { it.copy(loadWordCount = intent.enabled) }
                    if (intent.enabled && key.isNotEmpty()) {
                        sessionManager.enrichReturnedResults(key)
                    }
                }
            }

            is ChangeChapterSourceIntent.SetSortMode -> {
                if (_uiState.value.sortMode == intent.mode) return
                _uiState.update { it.copy(sortMode = intent.mode) }
                viewModelScope.launch {
                    changeSourceSettingsGateway.update { it.copy(sortMode = intent.mode) }
                }
            }
            is ChangeChapterSourceIntent.SetChapterMatchMode -> {
                if (_uiState.value.chapterMatchMode == intent.mode) return
                _uiState.update { it.copy(chapterMatchMode = intent.mode) }
                viewModelScope.launch {
                    changeSourceSettingsGateway.update { it.copy(chapterMatchMode = intent.mode) }
                    if (sessionKey.isNotEmpty()) sessionManager.enrichReturnedResults(sessionKey)
                }
            }
            // Source actions
            is ChangeChapterSourceIntent.TopSource -> {
                changeSourceSearchUseCase.topSource(intent.searchBook)
                scoreVersion.value++
            }

            is ChangeChapterSourceIntent.BottomSource -> {
                changeSourceSearchUseCase.bottomSource(intent.searchBook)
                scoreVersion.value++
            }

            is ChangeChapterSourceIntent.DisableSource -> {
                sessionManager.removeResult(sessionKey, intent.searchBook)
                viewModelScope.launch(Dispatchers.IO) {
                    changeSourceSearchUseCase.disableSource(intent.searchBook)
                }
            }

            is ChangeChapterSourceIntent.DeleteSource -> {
                sessionManager.removeResult(sessionKey, intent.searchBook)
                viewModelScope.launch(Dispatchers.IO) {
                    changeSourceSearchUseCase.deleteSource(intent.searchBook)
                }
            }
            // Scope
            is ChangeChapterSourceIntent.ShowFilterSheet -> {
                // Handled by UI
            }

            is ChangeChapterSourceIntent.DismissFilterSheet -> {
                // Handled by UI
            }

            is ChangeChapterSourceIntent.SelectAllScope -> {
                searchScope.update("")
                updateScopeState()
            }

            is ChangeChapterSourceIntent.ToggleScopeGroup -> {
                if (searchScope.isSource()) {
                    searchScope.update("")
                }
                val selected = searchScope.displayNames.toMutableSet()
                if (selected.contains(intent.groupName)) {
                    selected.remove(intent.groupName)
                } else {
                    selected.add(intent.groupName)
                }
                searchScope.update(selected.toList())
                updateScopeState()
            }

            is ChangeChapterSourceIntent.ToggleScopeSource -> {
                val selectedUrls = if (searchScope.isSource()) {
                    searchScope.sourceUrls.toMutableSet()
                } else {
                    mutableSetOf()
                }
                if (selectedUrls.contains(intent.source.bookSourceUrl)) {
                    selectedUrls.remove(intent.source.bookSourceUrl)
                } else {
                    selectedUrls.add(intent.source.bookSourceUrl)
                }
                if (selectedUrls.isEmpty()) {
                    searchScope.update("")
                } else {
                    val selectedSources = _uiState.value.enabledSources.filter {
                        selectedUrls.contains(it.bookSourceUrl)
                    }
                    searchScope.updateSources(selectedSources)
                }
                updateScopeState()
            }

            is ChangeChapterSourceIntent.ApplyScope -> {
                val selection = intent.selection
                when {
                    selection.isSourceScope && selection.sources.isNotEmpty() ->
                        searchScope.updateSources(selection.sources)
                    selection.groupNames.isNotEmpty() -> searchScope.update(selection.groupNames)
                    else -> searchScope.update("")
                }
                val value = searchScope.toString()
                if (value == changeSourceSettingsGateway.currentSettings.searchScope) return
                val key = sessionKey
                viewModelScope.launch {
                    changeSourceSettingsGateway.update { it.copy(searchScope = value) }
                    sessionManager.refreshAndSearch(key)
                }
            }
        }
    }

    private fun startSearch() {
        if (sessionKey.isEmpty()) return
        sessionManager.startSearch(sessionKey)
    }

    private fun cancelSearch() {
        if (sessionKey.isEmpty()) return
        sessionManager.cancel(sessionKey, markCancelled = true)
    }

    /** 页面销毁只解除观察，搜索会话由应用级管理器继续托管。 */
    fun dispose() {
        stateCollectJob?.cancel()
    }

    private fun selectSource(searchBook: SearchBook) {
        selectedBook = null
        val book = sessionManager.getBookFromMap(sessionKey, searchBook.primaryStr()) ?: searchBook.toBook()
        val requestSessionKey = sessionKey
        val targetIndex = target.chapterIndex
        val targetTitle = target.chapterTitle
        val totalChapters = oldBook?.totalChapterNum ?: 0
        val version = ++requestVersion
        tocJob?.cancel()
        contentJob?.cancel()
        _uiState.update {
            it.copy(
                showToc = true,
                selectedSourceName = searchBook.originName,
                isLoadingToc = true,
                currentTocIndex = -1,
                tocItems = persistentListOf(),
            )
        }
        tocJob = viewModelScope.launch {
            try {
                val toc = withContext(Dispatchers.IO) {
                    sessionManager.getToc(requestSessionKey, book).first
                }
                val mode = changeSourceSettingsGateway.currentSettings.chapterMatchMode
                val (items, currentTocIndex) = withContext(Dispatchers.Default) {
                    val index = getChapterContentUseCase.getDurChapterIndex(
                        chapterIndex = targetIndex,
                        chapterTitle = targetTitle,
                        toc = toc,
                        totalChapterNum = totalChapters,
                        matchMode = mode,
                    ).takeIf { it in toc.indices } ?: -1
                    toc.toImmutableList() to index
                }
                if (version != requestVersion || requestSessionKey != sessionKey) return@launch
                selectedBook = book
                _uiState.update {
                    it.copy(
                        tocItems = items,
                        isLoadingToc = false,
                        currentTocIndex = currentTocIndex,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (version != requestVersion || requestSessionKey != sessionKey) return@launch
                _uiState.update {
                    it.copy(
                        showToc = false,
                        isLoadingToc = false,
                        currentTocIndex = -1,
                    )
                }
                _effects.tryEmit(e.localizedMessage?.let(ChangeChapterSourceEffect::ShowToast)
                    ?: ChangeChapterSourceEffect.ShowToastResource(R.string.error_load_toc))
            }
        }
    }

    private fun selectChapter(chapter: BookChapter) {
        val destination = target
        val targetBook = selectedBook ?: return

        val version = ++requestVersion
        contentJob?.cancel()
        _uiState.update { it.copy(isLoadingToc = true) }
        contentJob = viewModelScope.launch {
            try {
                val result = destination.selectionEffect(targetBook.origin, targetBook.originName) {
                    val nextChapterUrl = _uiState.value.tocItems.getOrNull(chapter.index + 1)?.url
                    withContext(Dispatchers.IO) {
                        getChapterContentUseCase.getContentForReplacement(targetBook, chapter, nextChapterUrl)
                    }
                }
                if (version != requestVersion) return@launch
                _uiState.update { it.copy(isLoadingToc = false) }
                _effects.emit(result)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (version != requestVersion) return@launch
                _uiState.update { it.copy(isLoadingToc = false) }
                _effects.tryEmit(
                    e.localizedMessage?.let(ChangeChapterSourceEffect::ShowToast)
                        ?: ChangeChapterSourceEffect.ShowToastResource(R.string.error_get_content)
                )
            }
        }
    }

    private fun updateScopeState() {
        _uiState.update {
            it.copy(
                scopeState = ScopeUiState(
                    isAll = searchScope.isAll(),
                    isSource = searchScope.isSource(),
                    displayNames = searchScope.displayNames,
                    sourceUrls = searchScope.sourceUrls
                )
            )
        }
    }

    fun bookScoreFlow(searchBook: SearchBook) = ObservableSourceConfig.bookScoreFlow(searchBook)

    fun onBookScoreClick(searchBook: SearchBook) {
        val currentScore = ObservableSourceConfig.getBookScore(searchBook)
        ObservableSourceConfig.setBookScore(searchBook, if (currentScore > 0) 0 else 1)
        scoreVersion.value++
    }
}

internal suspend fun ChapterSourceTarget.selectionEffect(
    origin: String,
    originName: String,
    fetch: suspend () -> ChapterContentResult,
): ChangeChapterSourceEffect {
    // 默认源目录可能已刷新，不能依赖候选章 URL 或面板首次组合时的显示状态。
    if (origin == defaultOrigin) return ChangeChapterSourceEffect.RestoreDefault(this)
    val result = fetch()
    return ChangeChapterSourceEffect.ReplaceContent(this, result.content, origin, originName, result.themeFingerprint)
}
