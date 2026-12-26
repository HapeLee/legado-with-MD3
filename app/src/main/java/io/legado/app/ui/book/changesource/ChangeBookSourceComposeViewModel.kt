package io.legado.app.ui.book.changesource

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.legado.app.R
import io.legado.app.constant.AppPattern
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.BookSourcePart
import io.legado.app.data.entities.SearchBook
import io.legado.app.data.repository.BookRepository
import io.legado.app.data.repository.SearchRepository
import io.legado.app.domain.gateway.ChangeSourceSettingsGateway
import io.legado.app.domain.model.BookshelfConflict
import io.legado.app.domain.model.ChapterMatchMode
import io.legado.app.domain.model.ChangeSourceSortMode
import io.legado.app.domain.usecase.ChangeSourceMigrationOptions
import io.legado.app.domain.usecase.ChangeSourceSearchUseCase
import io.legado.app.domain.usecase.FindBookshelfConflictUseCase
import io.legado.app.help.book.isWebFile
import io.legado.app.ui.book.search.SearchScope
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.Dispatchers.Main
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface ChangeBookSourceEffect {
    data class ShowMessage(val message: String) : ChangeBookSourceEffect
    data class ShowMessageResource(@StringRes val messageRes: Int) : ChangeBookSourceEffect
}

class ChangeBookSourceComposeViewModel(
    private val changeSourceSearchUseCase: ChangeSourceSearchUseCase,
    private val searchRepository: SearchRepository,
    private val bookRepository: BookRepository,
    private val findBookshelfConflictUseCase: FindBookshelfConflictUseCase,
    private val changeSourceSettingsGateway: ChangeSourceSettingsGateway,
    private val sessionManager: ChangeSourceSearchSessionManager,
) : ViewModel() {

    // Public state for the sheet
    val enabledGroups = searchRepository.enabledGroups
    val enabledSources = searchRepository.enabledSources.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(),
        initialValue = emptyList(),
    )

    val settings = changeSourceSettingsGateway.settings.stateIn(
        viewModelScope,
        SharingStarted.Eagerly,
        changeSourceSettingsGateway.currentSettings,
    )
    private val searchScope = SearchScope(settings.value.searchScope)

    data class ScopeUiState(
        val isAll: Boolean,
        val isSource: Boolean,
        val displayNames: List<String>,
        val sourceUrls: List<String>
    )

    private val _scopeUiState = MutableStateFlow(
        ScopeUiState(
            isAll = searchScope.isAll(),
            isSource = searchScope.isSource(),
            displayNames = searchScope.displayNames,
            sourceUrls = searchScope.sourceUrls
        )
    )
    val scopeUiState = _scopeUiState.asStateFlow()

    private val _isSearching = MutableStateFlow(false)
    val isSearching = _isSearching.asStateFlow()

    private val _isPaused = MutableStateFlow(false)
    val isPaused = _isPaused.asStateFlow()

    private val _isCancelled = MutableStateFlow(false)
    val isCancelled = _isCancelled.asStateFlow()

    private val _changeSourceProgress = MutableStateFlow(0 to 0)
    val changeSourceProgress = _changeSourceProgress.asStateFlow()

    private val _searchDataFlow = MutableStateFlow<ImmutableList<ChangeSourceRow>>(persistentListOf())
    val searchDataFlow = _searchDataFlow.asStateFlow()

    private val _emptyScopeName = MutableStateFlow<String?>(null)
    val emptyScopeName = _emptyScopeName.asStateFlow()

    private val _effects =
        MutableSharedFlow<ChangeBookSourceEffect>(extraBufferCapacity = 16)
    val effects = _effects.asSharedFlow()

    fun getBookFromMap(key: String): Book? =
        sessionManager.getBookFromMap(sessionKey, key)

    fun findShelfConflict(book: Book, onResult: (BookshelfConflict?) -> Unit) {
        viewModelScope.launch(IO) {
            val conflict = findBookshelfConflictUseCase.execute(book)
            onMain { onResult(conflict) }
        }
    }

    /** 用户选中某本书架作品后取回完整实体，用于按换源语义执行迁移。 */
    fun loadShelfBook(bookUrl: String, onResult: (Book?) -> Unit) {
        viewModelScope.launch(IO) {
            val book = bookRepository.getBook(bookUrl)
            onMain { onResult(book) }
        }
    }

    // Options
    val checkAuthor: Boolean get() = settings.value.checkAuthor
    val loadInfo: Boolean get() = settings.value.loadInfo
    val loadToc: Boolean get() = settings.value.loadToc
    val loadWordCount: Boolean get() = settings.value.loadWordCount
    val chapterMatchMode: ChapterMatchMode get() = settings.value.chapterMatchMode

    // Internal state
    private var sessionKey: String = ""
    private var stateCollectJob: Job? = null
    private var lastErrorVersion: Long = 0
    private val screenKey = MutableStateFlow("")
    private val scoreVersion = MutableStateFlow(0)

    fun initData(name: String, author: String, book: Book, fromReadBookActivity: Boolean) {
        // 同一本书换源后 bookUrl/origin 会变化，会话身份必须按书名+作者稳定标识，
        // 这样切换书源、从阅读页/详情页重新打开时都能接回进行中的搜索而不重搜。
        val key = changeSourceBookSessionKey(name, author)
        stateCollectJob?.cancel()
        sessionKey = key
        searchScope.update(changeSourceSettingsGateway.currentSettings.searchScope, postValue = false)
        updateScopeState()
        sessionManager.getOrCreateSession(
            key = key,
            book = book,
            bookName = name,
            bookAuthor = author.replace(AppPattern.authorRegex, ""),
            fromReadBookActivity = fromReadBookActivity,
        )
        val session = sessionManager.stateFlow(key)
        stateCollectJob = viewModelScope.launch {
            launch {
                session.visibleResults(
                    screenKey,
                    settings.map { it.loadWordCount },
                    settings.map { it.sortMode },
                    scoreVersion,
                    chapter = false,
                ).collect { _searchDataFlow.value = it }
            }
            session.collect(::applySessionState)
        }
    }

    fun dispose() {
        stateCollectJob?.cancel()
    }

    private fun applySessionState(state: ChangeSourceSearchSessionState) {
        _isSearching.value = state.isSearching
        _isPaused.value = state.isPaused
        _isCancelled.value = state.isCancelled
        _changeSourceProgress.value = state.processedSources to state.totalSources
        _emptyScopeName.value = state.emptyScopeName
        if (state.errorVersion > lastErrorVersion) {
            lastErrorVersion = state.errorVersion
            _effects.tryEmit(
                ChangeBookSourceEffect.ShowMessage(
                    state.errorMessage?.takeIf { it.isNotBlank() } ?: "换源搜索出错"
                )
            )
        }
    }

    fun startSearch() {
        if (sessionKey.isEmpty()) return
        sessionManager.startSearch(sessionKey)
    }

    fun startSearch(origin: String) {
        if (sessionKey.isEmpty()) return
        sessionManager.startSearch(sessionKey, origin)
    }

    fun stopSearch() {
        cancelSearch()
    }

    fun cancelSearch() {
        if (sessionKey.isEmpty()) return
        sessionManager.cancel(sessionKey, markCancelled = true)
    }

    fun pauseSearch() {
        if (sessionKey.isEmpty()) return
        sessionManager.pause(sessionKey)
    }

    fun resumeSearch() {
        if (sessionKey.isEmpty()) return
        sessionManager.resume(sessionKey)
    }

    fun confirmEmptyScopeSearch() {
        if (sessionKey.isEmpty()) return
        searchScope.update("")
        updateScopeState()
        viewModelScope.launch {
            changeSourceSettingsGateway.update { it.copy(searchScope = "") }
            if (sessionKey.isNotEmpty()) {
                sessionManager.confirmEmptyScopeSearch(sessionKey)
            }
        }
    }

    fun dismissEmptyScopeSearch() {
        if (sessionKey.isEmpty()) return
        sessionManager.dismissEmptyScope(sessionKey)
    }

    fun screen(key: String?) {
        screenKey.value = key?.trim().orEmpty()
    }

    fun startOrStopSearch() {
        if (_isSearching.value || _isPaused.value) {
            cancelSearch()
        } else {
            startSearch()
        }
    }

    fun pause() = pauseSearch()

    fun resume() = resumeSearch()

    fun getToc(
        book: Book,
        onSuccess: (toc: List<BookChapter>, source: BookSource) -> Unit,
        onError: (e: Throwable) -> Unit,
    ) {
        val key = sessionKey
        viewModelScope.launch(IO) {
            try {
                if (book.isWebFile) {
                    val source = searchRepository.getBookSource(book.origin)
                        ?: throw io.legado.app.exception.NoStackTraceException("书源不存在")
                    onMain { onSuccess(emptyList(), source) }
                    return@launch
                }
                val (toc, source) = sessionManager.getToc(key, book)
                onMain { onSuccess(toc, source) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onMain { onError(e) }
            }
        }
    }

    // Options
    fun onCheckAuthorChange(enabled: Boolean) {
        if (settings.value.checkAuthor == enabled) return
        viewModelScope.launch {
            changeSourceSettingsGateway.update { it.copy(checkAuthor = enabled) }
            if (sessionKey.isNotEmpty()) sessionManager.refreshAndSearch(sessionKey)
        }
    }

    fun onLoadInfoChange(enabled: Boolean) {
        if (settings.value.loadInfo == enabled) return
        viewModelScope.launch {
            changeSourceSettingsGateway.update { it.copy(loadInfo = enabled) }
            if (enabled && sessionKey.isNotEmpty()) {
                sessionManager.enrichReturnedResults(sessionKey)
            }
        }
    }

    fun onLoadTocChange(enabled: Boolean) {
        if (settings.value.loadToc == enabled) return
        viewModelScope.launch {
            changeSourceSettingsGateway.update { it.copy(loadToc = enabled) }
            if (enabled && sessionKey.isNotEmpty()) {
                sessionManager.enrichReturnedResults(sessionKey)
            }
        }
    }

    fun onLoadWordCountChange(enabled: Boolean) {
        if (settings.value.loadWordCount == enabled) return
        viewModelScope.launch {
            changeSourceSettingsGateway.update { it.copy(loadWordCount = enabled) }
            if (enabled && sessionKey.isNotEmpty()) {
                sessionManager.enrichReturnedResults(sessionKey)
            }
        }
    }

    fun onChapterMatchModeChange(mode: ChapterMatchMode) {
        if (settings.value.chapterMatchMode == mode) return
        viewModelScope.launch {
            changeSourceSettingsGateway.update { it.copy(chapterMatchMode = mode) }
            if (sessionKey.isNotEmpty()) {
                sessionManager.enrichReturnedResults(sessionKey)
            }
        }
    }

    fun onSortModeChange(mode: ChangeSourceSortMode) {
        if (settings.value.sortMode == mode) return
        viewModelScope.launch {
            changeSourceSettingsGateway.update { it.copy(sortMode = mode) }
        }
    }

    fun setMigrationOptions(options: ChangeSourceMigrationOptions) {
        viewModelScope.launch {
            changeSourceSettingsGateway.setMigrationOptions(options)
        }
    }

    // Source actions
    fun topSource(searchBook: SearchBook) {
        changeSourceSearchUseCase.topSource(searchBook)
        scoreVersion.value++
    }

    fun bottomSource(searchBook: SearchBook) {
        changeSourceSearchUseCase.bottomSource(searchBook)
        scoreVersion.value++
    }

    fun disableSource(searchBook: SearchBook) {
        sessionManager.removeResult(sessionKey, searchBook)
        viewModelScope.launch(IO) {
            changeSourceSearchUseCase.disableSource(searchBook)
        }
    }

    fun del(searchBook: SearchBook) {
        sessionManager.removeResult(sessionKey, searchBook)
        viewModelScope.launch(IO) {
            changeSourceSearchUseCase.deleteSource(searchBook)
        }
    }

    fun autoChangeSource(
        bookType: Int?,
        onSuccess: (book: Book, toc: List<BookChapter>, source: BookSource) -> Unit,
    ) {
        val key = sessionKey
        val rows = sessionManager.stateFlow(key).value.results
        viewModelScope.launch(IO) {
            for ((index, row) in rows.withIndex()) {
                val found = row.book
                if (found.type != bookType) continue
                try {
                    val book = found.toBook()
                    val (toc, source) = sessionManager.getToc(key, book)
                    onMain { onSuccess(book, toc, source) }
                    return@launch
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    io.legado.app.constant.AppLog.put("自动换源第 ${index + 1} 项获取目录失败", e)
                }
            }
            _effects.tryEmit(
                ChangeBookSourceEffect.ShowMessageResource(R.string.auto_change_source_failed)
            )
        }
    }

    // Score
    fun bookScoreFlow(searchBook: SearchBook) = ObservableSourceConfig.bookScoreFlow(searchBook)

    fun onBookScoreClick(searchBook: SearchBook) {
        val currentScore = ObservableSourceConfig.getBookScore(searchBook)
        ObservableSourceConfig.setBookScore(searchBook, if (currentScore > 0) 0 else 1)
        scoreVersion.value++
    }

    // Scope
    fun selectAllScope() {
        searchScope.update("")
        saveScope()
    }

    fun toggleScopeGroup(groupName: String) {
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
        saveScope()
    }

    fun toggleScopeSource(source: BookSourcePart) {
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
            val selectedSources = enabledSources.value.filter {
                selectedUrls.contains(it.bookSourceUrl)
            }
            searchScope.updateSources(selectedSources)
        }
        saveScope()
    }

    fun applyScopeSelection(selection: io.legado.app.ui.book.search.ScopeSelection) {
        if (selection.isSourceScope) {
            if (selection.sources.isEmpty()) {
                searchScope.update("")
            } else {
                searchScope.updateSources(selection.sources)
            }
        } else {
            if (selection.groupNames.isEmpty()) {
                searchScope.update("")
            } else {
                searchScope.update(selection.groupNames)
            }
        }
        saveScope()
    }

    private fun saveScope() {
        updateScopeState()
        val key = sessionKey
        val value = searchScope.toString()
        if (key.isEmpty() || value == changeSourceSettingsGateway.currentSettings.searchScope) return
        viewModelScope.launch {
            changeSourceSettingsGateway.update { it.copy(searchScope = value) }
            sessionManager.refreshAndSearch(key)
        }
    }

    private fun updateScopeState() {
        _scopeUiState.value = ScopeUiState(
            isAll = searchScope.isAll(),
            isSource = searchScope.isSource(),
            displayNames = searchScope.displayNames,
            sourceUrls = searchScope.sourceUrls
        )
    }

    private suspend fun onMain(block: () -> Unit) {
        withContext(Main.immediate) {
            block()
        }
    }

    }
