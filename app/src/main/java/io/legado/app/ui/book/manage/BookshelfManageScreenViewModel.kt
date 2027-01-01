package io.legado.app.ui.book.manage

import android.app.Application
import androidx.lifecycle.viewModelScope
import io.legado.app.base.BaseViewModel
import io.legado.app.constant.BookType
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookGroup
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.BookSourcePart
import io.legado.app.data.repository.BookGroupRepository
import io.legado.app.data.repository.BookCacheManageRepository
import io.legado.app.data.repository.BookRepository
import io.legado.app.data.repository.BookSourceRepository
import io.legado.app.data.repository.BookshelfRepository
import io.legado.app.data.repository.SearchRepository
import io.legado.app.domain.gateway.BookExportSettingsGateway
import io.legado.app.domain.gateway.BookshelfSettingsGateway
import io.legado.app.domain.gateway.DownloadCacheSettingsGateway
import io.legado.app.domain.model.LocalBookshelfSort
import io.legado.app.domain.model.settings.BookExportSettings
import io.legado.app.domain.model.manga.MangaExportFormat
import io.legado.app.feature.bookexport.BookExportOptions
import io.legado.app.domain.usecase.BatchCacheDownloadUseCase
import io.legado.app.domain.usecase.BatchChangeSourceCandidate
import io.legado.app.domain.usecase.BatchChangeSourcePreviewItem
import io.legado.app.domain.usecase.BatchChangeSourcePreviewStatus
import io.legado.app.domain.usecase.CacheBookChaptersUseCase
import io.legado.app.domain.usecase.ChangeBookSourceUseCase
import io.legado.app.domain.usecase.ChangeSourceMigrationOptions
import io.legado.app.domain.usecase.ClearBookCacheUseCase
import io.legado.app.domain.usecase.DeleteBooksUseCase
import io.legado.app.domain.usecase.UpdateBooksGroupUseCase
import io.legado.app.help.book.isLocal
import io.legado.app.help.book.removeType
import io.legado.app.help.config.LocalConfig
import io.legado.app.model.CacheBook
import io.legado.app.service.ExportBookService
import io.legado.app.ui.main.bookshelf.toLightBook
import io.legado.app.utils.move
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.ImmutableSet
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentSetOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toImmutableSet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.koin.core.context.GlobalContext
import java.util.concurrent.ConcurrentHashMap

private val bookshelfSettingsGateway get() = GlobalContext.get().get<BookshelfSettingsGateway>()

/**
 * 全选：只覆盖当前列表内的选择，其他分组里已选的书保留（跨分组多选的关键）。
 */
internal fun selectionOfSelectVisible(
    selected: Set<String>,
    visibleBookUrls: Set<String>
): Set<String> = (selected - visibleBookUrls) + visibleBookUrls

/**
 * 反选：只翻转当前列表内的选择，其他分组里已选的书不受影响。
 */
internal fun selectionOfInvertVisible(
    selected: Set<String>,
    visibleBookUrls: Set<String>
): Set<String> = (selected - visibleBookUrls) + (visibleBookUrls - selected)

data class BookshelfManageScreenUiState(
    val groupId: Long = -1,
    val groupName: String? = null,
    val groupList: List<BookGroup> = emptyList(),
    val books: List<Book> = emptyList(),
    /**
     * 跨分组选中的书（只以 bookUrl 为准，不按分组分桶）。
     * 切换分组、进入书籍详情再返回都不会清空它，批量操作因此可以横跨多个分组；
     * 只有显式清除或书籍本身被删除才会移除。
     */
    val selectedBookUrls: ImmutableSet<String> = persistentSetOf(),
    /**
     * [selectedBookUrls] 解析出的实体快照，包含不在当前分组列表里的书。
     * 导出 / 分组掩码 / 删除确认需要实体而不是 url，所以这里从库里回查一次。
     */
    val selectedBooks: ImmutableList<Book> = persistentListOf(),
    val bookSort: Int = bookshelfSettingsGateway.currentSettings.bookshelfSort,
    val bookSortOrder: Int = bookshelfSettingsGateway.currentSettings.bookshelfSortOrder,
    val isDownloadRunning: Boolean = false,
    val isChangingSource: Boolean = false,
    val changeSourceProgress: String? = null,
    val changeSourceMessage: String? = null,
    val changeSourceError: String? = null,
    val batchChangePreviewItems: List<BatchChangeSourcePreviewItem> = emptyList(),
    val batchChangeOptions: ChangeSourceMigrationOptions = ChangeSourceMigrationOptions(),
    val cacheVersion: Long = 0,
    val deleteBookOriginal: Boolean = LocalConfig.deleteBookOriginal,
    val exportConfig: BookExportOptions = BookExportOptions(),
    val bookSources: ImmutableList<BookSourcePart> = persistentListOf(),
)

sealed interface BookshelfManageScreenIntent {
    data class Initialize(val groupId: Long) : BookshelfManageScreenIntent
    data class ChangeGroup(val groupId: Long) : BookshelfManageScreenIntent
    data class StartDownloadForVisibleBooks(
        val books: List<Book>,
        val downloadAllChapters: Boolean
    ) : BookshelfManageScreenIntent
    data object StopDownload : BookshelfManageScreenIntent
    data class ToggleBookDownload(val book: Book) : BookshelfManageScreenIntent
    data class DeleteBookDownload(val bookUrl: String) : BookshelfManageScreenIntent
    data class ClearBookCache(val book: Book) : BookshelfManageScreenIntent
    data class ToggleBookSelection(val bookUrl: String) : BookshelfManageScreenIntent
    data class SelectVisibleBooks(val visibleBookUrls: Set<String>) : BookshelfManageScreenIntent
    data class InvertVisibleBooks(val visibleBookUrls: Set<String>) : BookshelfManageScreenIntent
    data object ClearBookSelection : BookshelfManageScreenIntent
    data class MoveBooksToGroup(val bookUrls: Set<String>, val groupId: Long) : BookshelfManageScreenIntent
    data class DeleteBooks(val bookUrls: Set<String>, val deleteOriginal: Boolean) : BookshelfManageScreenIntent
    data class ClearCachesForBooks(val bookUrls: Set<String>) : BookshelfManageScreenIntent
    data class MoveBookOrder(val fromIndex: Int, val toIndex: Int) : BookshelfManageScreenIntent
    data class DownloadBooks(val bookUrls: Set<String>, val downloadAllChapters: Boolean) : BookshelfManageScreenIntent
    data class ChangeBookSource(
        val oldBookUrl: String,
        val source: BookSource,
        val book: Book,
        val chapters: List<BookChapter>,
        val options: ChangeSourceMigrationOptions,
    ) : BookshelfManageScreenIntent
    data class BatchChangeBookSource(
        val bookUrls: Set<String>,
        val sources: List<BookSource>,
        val options: ChangeSourceMigrationOptions,
    ) : BookshelfManageScreenIntent
    data class MigratePreviewItem(val oldBookUrl: String) : BookshelfManageScreenIntent
    data class SkipPreviewItem(val oldBookUrl: String) : BookshelfManageScreenIntent
    data class SelectPreviewCandidate(val oldBookUrl: String, val candidateIndex: Int) : BookshelfManageScreenIntent
    data class UpdatePreviewItem(
        val oldBookUrl: String,
        val source: BookSource,
        val book: Book,
        val chapterCount: Int,
    ) : BookshelfManageScreenIntent
    data class AddPreviewItemToShelf(val oldBookUrl: String) : BookshelfManageScreenIntent
    data class OpenBookInfoPreview(val book: Book, val inBookshelf: Boolean) : BookshelfManageScreenIntent
    data object MigrateAllPreviewItems : BookshelfManageScreenIntent
    data object AddAllPreviewItemsToShelf : BookshelfManageScreenIntent
    data object DismissChangeSourceStatus : BookshelfManageScreenIntent
    data object DismissBatchChangePreview : BookshelfManageScreenIntent
    data class SetExportUseReplace(val enabled: Boolean) : BookshelfManageScreenIntent
    data class SetEnableCustomExport(val enabled: Boolean) : BookshelfManageScreenIntent
    data class SetExportNoChapterName(val enabled: Boolean) : BookshelfManageScreenIntent
    data class SetExportToWebDav(val enabled: Boolean) : BookshelfManageScreenIntent
    data class SetExportPictureFile(val enabled: Boolean) : BookshelfManageScreenIntent
    data class SetParallelExportBook(val enabled: Boolean) : BookshelfManageScreenIntent
    data class SetExportType(val type: Int) : BookshelfManageScreenIntent
    data class SetMangaExportFormat(val format: MangaExportFormat) : BookshelfManageScreenIntent
    data class SetExportCharset(val charset: String) : BookshelfManageScreenIntent
    data class SetBookExportFileName(val fileName: String?) : BookshelfManageScreenIntent
    data class SetEpisodeExportFileName(val fileName: String) : BookshelfManageScreenIntent
}

sealed interface BookshelfManageScreenEffect {
    data class NotifyBookChanged(val bookUrl: String) : BookshelfManageScreenEffect
    data class ShowMessage(val message: String) : BookshelfManageScreenEffect
    data class OpenBookInfo(val bookUrl: String, val name: String, val author: String) : BookshelfManageScreenEffect
}

class BookshelfManageScreenViewModel(
    application: Application,
    private val bookRepository: BookRepository,
    private val cacheRepository: BookCacheManageRepository,
    private val bookshelfRepository: BookshelfRepository,
    private val bookSourceRepository: BookSourceRepository,
    private val bookGroupRepository: BookGroupRepository,
    private val searchRepository: SearchRepository,
    private val bookExportSettingsGateway: BookExportSettingsGateway,
    private val batchCacheDownloadUseCase: BatchCacheDownloadUseCase,
    private val cacheBookChaptersUseCase: CacheBookChaptersUseCase,
    private val changeBookSourceUseCase: ChangeBookSourceUseCase,
    private val clearBookCacheUseCase: ClearBookCacheUseCase,
    private val deleteBooksUseCase: DeleteBooksUseCase,
    private val updateBooksGroupUseCase: UpdateBooksGroupUseCase,
    private val downloadCacheSettingsGateway: DownloadCacheSettingsGateway,
) : BaseViewModel(application) {

    private companion object {
        const val DOWNLOAD_STATUS_REFRESH_INTERVAL_MILLIS = 2_000L
    }

    private val _uiState = MutableStateFlow(BookshelfManageScreenUiState())
    val uiState = _uiState.asStateFlow()

    private val _effects = MutableSharedFlow<BookshelfManageScreenEffect>(extraBufferCapacity = 32)
    val effects = _effects.asSharedFlow()

    private val cacheCounts = ConcurrentHashMap<String, Int>()
    private val pendingDownloadBookUrls = ConcurrentHashMap.newKeySet<String>()
    private val downloadFailureMessages = ConcurrentHashMap<String, String>()
    private var booksJob: Job? = null
    private var groupsJob: Job? = null
    private var selectionResolveJob: Job? = null
    private var cacheLoadJob: Job? = null
    private var observersStarted = false
    private val pendingDownloadStatusBookUrls = ConcurrentHashMap.newKeySet<String>()
    private val pendingCacheCountRefreshBookUrls = ConcurrentHashMap.newKeySet<String>()

    init {
        viewModelScope.launch {
            bookExportSettingsGateway.settings.collect(::syncExportConfig)
        }
        viewModelScope.launch {
            bookSourceRepository.flowEnabled().collect { sources ->
                _uiState.update { it.copy(bookSources = sources.toImmutableList()) }
            }
        }
    }
    @Volatile
    private var pendingDownloadRunningRefresh = false

    fun dispatch(intent: BookshelfManageScreenIntent) {
        when (intent) {
            is BookshelfManageScreenIntent.Initialize -> initialize(intent.groupId)
            is BookshelfManageScreenIntent.ChangeGroup -> changeGroup(intent.groupId)
            is BookshelfManageScreenIntent.StartDownloadForVisibleBooks -> startDownloadForVisibleBooks(
                intent.books,
                intent.downloadAllChapters
            )

            BookshelfManageScreenIntent.StopDownload -> CacheBook.stop(context)
            is BookshelfManageScreenIntent.ToggleBookDownload -> toggleBookDownload(intent.book)
            is BookshelfManageScreenIntent.DeleteBookDownload -> CacheBook.remove(context, intent.bookUrl)
            is BookshelfManageScreenIntent.ClearBookCache -> clearCacheForBook(intent.book)
            is BookshelfManageScreenIntent.ToggleBookSelection -> toggleBookSelection(intent.bookUrl)
            is BookshelfManageScreenIntent.SelectVisibleBooks -> applySelection(
                selectionOfSelectVisible(_uiState.value.selectedBookUrls, intent.visibleBookUrls)
            )

            is BookshelfManageScreenIntent.InvertVisibleBooks -> applySelection(
                selectionOfInvertVisible(_uiState.value.selectedBookUrls, intent.visibleBookUrls)
            )

            BookshelfManageScreenIntent.ClearBookSelection -> applySelection(emptySet())
            is BookshelfManageScreenIntent.MoveBooksToGroup -> moveBooksToGroup(intent.bookUrls, intent.groupId)
            is BookshelfManageScreenIntent.DeleteBooks -> deleteBooks(intent.bookUrls, intent.deleteOriginal)
            is BookshelfManageScreenIntent.ClearCachesForBooks -> clearCachesForBooks(intent.bookUrls)
            is BookshelfManageScreenIntent.MoveBookOrder -> moveBookOrder(intent.fromIndex, intent.toIndex)
            is BookshelfManageScreenIntent.DownloadBooks -> downloadBooks(intent.bookUrls, intent.downloadAllChapters)
            is BookshelfManageScreenIntent.ChangeBookSource -> changeBookSource(
                intent.oldBookUrl,
                intent.source,
                intent.book,
                intent.chapters,
                intent.options
            )

            is BookshelfManageScreenIntent.BatchChangeBookSource -> batchChangeBookSource(
                intent.bookUrls,
                intent.sources,
                intent.options
            )

            is BookshelfManageScreenIntent.MigratePreviewItem -> migratePreviewItem(intent.oldBookUrl)
            is BookshelfManageScreenIntent.SkipPreviewItem -> skipPreviewItem(intent.oldBookUrl)
            is BookshelfManageScreenIntent.SelectPreviewCandidate -> selectPreviewCandidate(
                intent.oldBookUrl,
                intent.candidateIndex
            )

            is BookshelfManageScreenIntent.UpdatePreviewItem -> updatePreviewItem(
                intent.oldBookUrl,
                intent.source,
                intent.book,
                intent.chapterCount
            )

            is BookshelfManageScreenIntent.AddPreviewItemToShelf -> addPreviewItemToShelf(intent.oldBookUrl)
            is BookshelfManageScreenIntent.OpenBookInfoPreview -> openBookInfoPreview(
                intent.book,
                intent.inBookshelf
            )

            BookshelfManageScreenIntent.MigrateAllPreviewItems -> migrateAllPreviewItems()

            BookshelfManageScreenIntent.AddAllPreviewItemsToShelf -> addAllPreviewItemsToShelf()

            BookshelfManageScreenIntent.DismissChangeSourceStatus -> {
                _uiState.update {
                    it.copy(
                        changeSourceProgress = null,
                        changeSourceMessage = null,
                        changeSourceError = null,
                    )
                }
            }

            BookshelfManageScreenIntent.DismissBatchChangePreview -> {
                _uiState.update { it.copy(batchChangePreviewItems = emptyList()) }
            }

            is BookshelfManageScreenIntent.SetExportUseReplace -> {
                updateExportSetting { it.copy(exportUseReplace = intent.enabled) }
                val msg = if (intent.enabled) "替换净化功能已开启" else "替换净化功能已关闭"
                _effects.tryEmit(BookshelfManageScreenEffect.ShowMessage(msg))
            }

            is BookshelfManageScreenIntent.SetEnableCustomExport -> {
                updateExportSetting { it.copy(enableCustomExport = intent.enabled) }
            }

            is BookshelfManageScreenIntent.SetExportNoChapterName -> {
                updateExportSetting { it.copy(exportNoChapterName = intent.enabled) }
            }

            is BookshelfManageScreenIntent.SetExportToWebDav -> {
                updateExportSetting { it.copy(exportToWebDav = intent.enabled) }
            }

            is BookshelfManageScreenIntent.SetExportPictureFile -> {
                updateExportSetting { it.copy(exportPictureFile = intent.enabled) }
            }

            is BookshelfManageScreenIntent.SetParallelExportBook -> {
                updateExportSetting { it.copy(parallelExportBook = intent.enabled) }
            }

            is BookshelfManageScreenIntent.SetExportType -> {
                updateExportSetting { it.copy(exportType = intent.type) }
            }

            is BookshelfManageScreenIntent.SetMangaExportFormat -> {
                updateExportSetting { it.copy(mangaExportFormat = intent.format) }
            }

            is BookshelfManageScreenIntent.SetExportCharset -> {
                updateExportSetting { it.copy(exportCharset = intent.charset) }
            }

            is BookshelfManageScreenIntent.SetBookExportFileName -> {
                updateExportSetting { it.copy(bookExportFileName = intent.fileName) }
            }

            is BookshelfManageScreenIntent.SetEpisodeExportFileName -> {
                updateExportSetting { it.copy(episodeExportFileName = intent.fileName) }
            }
        }
    }

    private fun toggleBookSelection(bookUrl: String) {
        val selected = _uiState.value.selectedBookUrls
        applySelection(if (selected.contains(bookUrl)) selected - bookUrl else selected + bookUrl)
    }

    /**
     * 提交新的选中集合。选中状态由 ViewModel 持有，因此切换分组、进入详情再返回、
     * 配置变更都不会丢；只有 [ClearBookSelection] 或书籍被删除才会变化。
     */
    private fun applySelection(bookUrls: Set<String>) {
        _uiState.update { it.copy(selectedBookUrls = bookUrls.toImmutableSet()) }
        resolveSelectedBooks()
    }

    /**
     * 回查选中书籍的实体。查询顺带做一次存在性校验：书可能在本页之外被删掉
     * （书籍详情页删除、换源失败回滚等），这时它的 url 不能继续留在选中集合里。
     * 分组不影响存在性，所以跨分组选中不会被这里清掉。
     */
    private fun resolveSelectedBooks() {
        selectionResolveJob?.cancel()
        val bookUrls = _uiState.value.selectedBookUrls
        if (bookUrls.isEmpty()) {
            _uiState.update { it.copy(selectedBooks = persistentListOf()) }
            return
        }
        selectionResolveJob = viewModelScope.launch {
            val books = bookRepository.getBooksByUrls(bookUrls)
            val existingUrls = books.mapTo(hashSetOf()) { it.bookUrl }
            _uiState.update { state ->
                state.copy(
                    selectedBookUrls = state.selectedBookUrls.intersect(existingUrls)
                        .toImmutableSet(),
                    selectedBooks = books.toImmutableList()
                )
            }
        }
    }

    fun getCacheCount(bookUrl: String): Int? = cacheCounts[bookUrl]

    fun isBookDownloading(bookUrl: String): Boolean {
        if (CacheBook.pendingAdmissionFlow.value[bookUrl].orZero() > 0) return true
        val bookState = CacheBook.downloadStateFlow.value.books[bookUrl] ?: return false
        return bookState.waitingCount > 0 || bookState.runningIndices.isNotEmpty()
    }

    fun getDownloadFailureMessage(bookUrl: String): String? {
        return downloadFailureMessages[bookUrl]
    }

    fun isBookPreparingDownload(bookUrl: String): Boolean {
        return pendingDownloadBookUrls.contains(bookUrl)
    }

    private fun initialize(groupId: Long) {
        cacheLoadJob?.cancel()
        cacheCounts.clear()
        _uiState.update { it.copy(groupId = groupId) }
        syncExportConfig(bookExportSettingsGateway.currentSettings)
        observeGroups()
        observeBooks(groupId)
        observeDownloadAndExportChanges()
        refreshGroupName(groupId)
        // 从书籍详情返回时 Initialize 会重跑，这里顺带清掉在别处被删掉的选中项
        resolveSelectedBooks()
    }

    private fun changeGroup(groupId: Long) {
        _uiState.update { it.copy(groupId = groupId) }
        observeBooks(groupId)
        refreshGroupName(groupId)
    }

    private fun observeGroups() {
        groupsJob?.cancel()
        groupsJob = viewModelScope.launch {
            bookGroupRepository.flowAll().collect { groups ->
                _uiState.update { it.copy(groupList = groups) }
            }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun observeBooks(groupId: Long) {
        booksJob?.cancel()
        booksJob = viewModelScope.launch {
            val groupFlow = bookGroupRepository.flowAll()
                .map { groups -> groups.find { it.groupId == groupId } }
                .distinctUntilChanged()
            val sortParamsFlow = combine(
                groupFlow,
                bookshelfRepository.flowSortSettings(),
            ) { group, settings ->
                Triple(group, settings.bookshelfSort, settings.bookshelfSortOrder)
            }.distinctUntilChanged()
            sortParamsFlow.flatMapLatest { (group, globalSort, sortOrder) ->
                val effectiveSort = LocalBookshelfSort.resolveEffectiveSort(group?.bookSort, globalSort)
                bookshelfRepository.flowBooksWithLocalMetrics(
                    booksFlow = bookRepository.flowBookShelfByGroup(groupId),
                    effectiveSort = effectiveSort,
                ).map { (shelfItems, localMetrics) ->
                    val sorted = bookshelfRepository.sortBooks(
                        list = shelfItems,
                        group = group,
                        sort = globalSort,
                        sortOrder = sortOrder,
                        localMetrics = localMetrics,
                    ).map { it.toLightBook() }
                    Triple(effectiveSort, sortOrder, sorted)
                }
            }.collect { (bookSort, sortOrder, books) ->
                _uiState.update {
                    it.copy(
                        books = books,
                        bookSort = bookSort,
                        bookSortOrder = sortOrder
                    )
                }
                loadCacheCounts(books)
            }
        }
    }

    private fun observeDownloadAndExportChanges() {
        if (observersStarted) return
        observersStarted = true
        viewModelScope.launch {
            CacheBook.cacheSuccessFlow.collect { chapter ->
                scheduleCacheCountRefresh(chapter.bookUrl)
            }
        }
        viewModelScope.launch {
            CacheBook.downloadStateFlow.collect { downloadState ->
                val successfulBookUrls = downloadState.books
                    .filterValues {
                        it.successCount > 0 &&
                                it.failedIndices.isEmpty() &&
                                it.failureMessage == null
                    }
                    .keys
                val failureMsgs = downloadState.books.mapNotNull { (bookUrl, bookState) ->
                    val message = bookState.failureMessage ?: if (bookState.failedIndices.isNotEmpty()) {
                        "${bookState.failedIndices.size} 章"
                    } else {
                        null
                    }
                    message?.let { bookUrl to it }
                }.toMap()
                pendingDownloadBookUrls.removeAll(downloadState.books.keys)
                successfulBookUrls.forEach { downloadFailureMessages.remove(it) }
                downloadFailureMessages.putAll(failureMsgs)
                _uiState.update {
                    it.copy(isDownloadRunning = downloadState.isRunning || CacheBook.pendingAdmissionFlow.value.isNotEmpty())
                }
                downloadState.books.keys.forEach { bookUrl ->
                    scheduleDownloadStatusRefresh(bookUrl)
                }
                scheduleDownloadStatusRefresh()
            }
        }
        viewModelScope.launch {
            CacheBook.pendingAdmissionFlow.collect { pending ->
                pending.keys.forEach { bookUrl ->
                    scheduleDownloadStatusRefresh(bookUrl)
                }
                scheduleDownloadStatusRefresh()
            }
        }
        viewModelScope.launch {
            CacheBook.queueChangedFlow.collect { bookUrl ->
                scheduleDownloadStatusRefresh(bookUrl)
            }
        }
        viewModelScope.launch(Dispatchers.IO) {
            while (isActive) {
                delay(DOWNLOAD_STATUS_REFRESH_INTERVAL_MILLIS)
                flushDownloadStatusRefresh()
            }
        }
        viewModelScope.launch {
            ExportBookService.exportBookUpdateFlow.collect { bookUrl ->
                emitBookChanged(bookUrl)
            }
        }
    }

    private fun syncExportConfig(settings: BookExportSettings) {
        _uiState.update {
            it.copy(
                exportConfig = BookExportOptions(
                    exportUseReplace = settings.exportUseReplace,
                    enableCustomExport = settings.enableCustomExport,
                    exportNoChapterName = settings.exportNoChapterName,
                    exportToWebDav = settings.exportToWebDav,
                    exportPictureFile = settings.exportPictureFile,
                    parallelExportBook = settings.parallelExportBook,
                    exportType = settings.exportType,
                    mangaExportFormat = settings.mangaExportFormat,
                    exportCharset = settings.exportCharset,
                    bookExportFileName = settings.bookExportFileName,
                    episodeExportFileName = settings.episodeExportFileName,
                )
            )
        }
    }

    private fun updateExportSetting(transform: (BookExportSettings) -> BookExportSettings) {
        viewModelScope.launch {
            bookExportSettingsGateway.update(transform)
        }
    }

    private fun syncDownloadRunning() {
        _uiState.update {
            it.copy(isDownloadRunning = CacheBook.isRun || CacheBook.pendingAdmissionFlow.value.isNotEmpty())
        }
    }

    private fun refreshGroupName(groupId: Long) {
        execute {
            val title = bookGroupRepository.getByID(groupId)?.groupName
            title ?: context.getString(io.legado.app.R.string.no_group)
        }.onSuccess { groupName ->
            _uiState.update { it.copy(groupName = groupName) }
        }
    }

    private fun loadCacheCounts(books: List<Book>) {
        cacheLoadJob?.cancel()
        cacheLoadJob = viewModelScope.launch(Dispatchers.IO) {
            val visibleBookUrls = books.mapTo(hashSetOf()) { it.bookUrl }
            cacheCounts.keys.toList().forEach { bookUrl ->
                if (!visibleBookUrls.contains(bookUrl)) {
                    cacheCounts.remove(bookUrl)
                }
            }
            val changedBookUrls = linkedSetOf<String>()
            books.forEach { book ->
                if (!book.isLocal && !cacheCounts.containsKey(book.bookUrl)) {
                    cacheCounts[book.bookUrl] = calculateCacheCount(book)
                    changedBookUrls.add(book.bookUrl)
                }
                ensureActive()
            }
            if (changedBookUrls.isNotEmpty()) {
                _uiState.update { it.copy(cacheVersion = it.cacheVersion + 1) }
            }
        }
    }

    private fun scheduleCacheCountRefresh(bookUrl: String) {
        if (bookUrl.isNotBlank()) {
            pendingCacheCountRefreshBookUrls.add(bookUrl)
        }
        pendingDownloadRunningRefresh = true
    }

    private fun scheduleDownloadStatusRefresh(bookUrl: String = "") {
        if (bookUrl.isNotBlank()) {
            pendingDownloadStatusBookUrls.add(bookUrl)
        }
        pendingDownloadRunningRefresh = true
    }

    private suspend fun flushDownloadStatusRefresh() {
        val cacheRefreshBookUrls = pendingCacheCountRefreshBookUrls.toList()
        cacheRefreshBookUrls.forEach { pendingCacheCountRefreshBookUrls.remove(it) }
        val statusBookUrls = pendingDownloadStatusBookUrls.toList()
        statusBookUrls.forEach { pendingDownloadStatusBookUrls.remove(it) }
        val shouldSyncDownloadRunning = pendingDownloadRunningRefresh ||
            cacheRefreshBookUrls.isNotEmpty() ||
            statusBookUrls.isNotEmpty()
        pendingDownloadRunningRefresh = false
        val changedBookUrls = linkedSetOf<String>()
        val visibleBookUrls = uiState.value.books.mapTo(hashSetOf()) { it.bookUrl }
        cacheRefreshBookUrls.forEach { bookUrl ->
            if (visibleBookUrls.contains(bookUrl)) {
                bookRepository.getBook(bookUrl)?.let { book ->
                    cacheCounts[bookUrl] = calculateCacheCount(book)
                    changedBookUrls.add(bookUrl)
                }
            }
        }
        statusBookUrls.forEach { bookUrl ->
            if (visibleBookUrls.contains(bookUrl)) {
                changedBookUrls.add(bookUrl)
            }
        }
        if (shouldSyncDownloadRunning) {
            syncDownloadRunning()
        }
        emitBooksChanged(changedBookUrls)
    }

    private suspend fun calculateCacheCount(book: Book): Int =
        cacheRepository.chapterCacheInventory(book).cachedChapters().count()

    private fun Int?.orZero(): Int = this ?: 0

    private fun startDownloadForVisibleBooks(books: List<Book>, downloadAllChapters: Boolean) {
        val bookUrls = books.mapTo(hashSetOf()) { it.bookUrl }
        bookUrls.forEach { downloadFailureMessages.remove(it) }
        execute {
            batchCacheDownloadUseCase.execute(
                bookUrls = bookUrls,
                downloadAllChapters = downloadAllChapters,
                skipAudioBooks = true
            )
        }.onFinally {
            syncDownloadRunning()
        }
    }

    private fun toggleBookDownload(book: Book) {
        if (book.isLocal) return
        if (isBookDownloading(book.bookUrl) || pendingDownloadBookUrls.contains(book.bookUrl)) {
            CacheBook.remove(context, book.bookUrl)
            pendingDownloadBookUrls.remove(book.bookUrl)
            emitBookChanged(book.bookUrl)
            syncDownloadRunning()
        } else {
            pendingDownloadBookUrls.add(book.bookUrl)
            downloadFailureMessages.remove(book.bookUrl)
            emitBookChanged(book.bookUrl)
            execute {
                cacheBookChaptersUseCase.executeRange(book.bookUrl, 0, book.lastChapterIndex)
            }.onSuccess { count ->
                if (count <= 0) {
                    pendingDownloadBookUrls.remove(book.bookUrl)
                    downloadFailureMessages[book.bookUrl] = "没有可缓存的章节"
                    emitBookChanged(book.bookUrl)
                    _effects.tryEmit(BookshelfManageScreenEffect.ShowMessage("没有可缓存的章节"))
                }
            }.onError { error ->
                pendingDownloadBookUrls.remove(book.bookUrl)
                downloadFailureMessages[book.bookUrl] = error.localizedMessage ?: "未知错误"
                emitBookChanged(book.bookUrl)
                _effects.tryEmit(BookshelfManageScreenEffect.ShowMessage("缓存失败\n${error.localizedMessage}"))
            }.onFinally {
                syncDownloadRunning()
            }
        }
    }

    private fun moveBooksToGroup(bookUrls: Set<String>, groupId: Long) {
        if (bookUrls.isEmpty()) return
        val safeGroupId = groupId.coerceAtLeast(0L)
        execute {
            updateBooksGroupUseCase.replaceGroup(bookUrls, safeGroupId)
        }.onError {
            _effects.tryEmit(BookshelfManageScreenEffect.ShowMessage("移动分组失败\n${it.localizedMessage}"))
        }
    }

    private fun deleteBooks(bookUrls: Set<String>, deleteOriginal: Boolean) {
        if (bookUrls.isEmpty()) return
        execute {
            LocalConfig.deleteBookOriginal = deleteOriginal
            deleteBooksUseCase.execute(bookUrls, deleteOriginal)
        }.onSuccess { deletedBookUrls ->
            _uiState.update { it.copy(deleteBookOriginal = deleteOriginal) }
            deletedBookUrls.forEach { cacheCounts.remove(it) }
            // 书已经不在书架里了，选中集合不能再留着它的 url（跨分组选中时它可能根本不在当前列表）
            val remaining = _uiState.value.selectedBookUrls - deletedBookUrls
            if (remaining.size != _uiState.value.selectedBookUrls.size) {
                applySelection(remaining)
            }
            _effects.tryEmit(BookshelfManageScreenEffect.ShowMessage("删除成功"))
        }.onError {
            _effects.tryEmit(BookshelfManageScreenEffect.ShowMessage("删除失败\n${it.localizedMessage}"))
        }
    }

    private fun clearCachesForBooks(bookUrls: Set<String>) {
        if (bookUrls.isEmpty()) return
        execute {
            clearBookCacheUseCase.execute(bookUrls)
        }.onSuccess { clearedBookUrls ->
            clearedBookUrls.forEach { bookUrl ->
                cacheCounts[bookUrl] = 0
                emitBookChanged(bookUrl)
            }
            _effects.tryEmit(BookshelfManageScreenEffect.ShowMessage("缓存已清理"))
        }.onError {
            _effects.tryEmit(BookshelfManageScreenEffect.ShowMessage("清理缓存失败\n${it.localizedMessage}"))
        }
    }

    private fun moveBookOrder(fromIndex: Int, toIndex: Int) {
        val books = uiState.value.books
        if (fromIndex !in books.indices || toIndex !in books.indices || fromIndex == toIndex) {
            return
        }
        val reorderedBooks = books.toMutableList().apply { move(fromIndex, toIndex) }
        val isDescending = uiState.value.bookSortOrder == 1
        val maxOrder = reorderedBooks.size
        reorderedBooks.forEachIndexed { index, book ->
            book.order = if (isDescending) maxOrder - index else index + 1
        }
        _uiState.update {
            it.copy(
                books = reorderedBooks,
                cacheVersion = it.cacheVersion + 1
            )
        }
        execute {
            // uiState.books 是 toLightBook() 裁剪过的展示模型，直接整行 update 会把简介、目录、阅读进度等
            // 未携带字段写回默认值；先按 bookUrl 取完整实体，只改 order 再写库。
            val updates = reorderedBooks.mapNotNull { book ->
                bookRepository.getBook(book.bookUrl)?.apply { order = book.order }
            }
            if (updates.isNotEmpty()) {
                bookRepository.update(*updates.toTypedArray())
            }
        }.onError {
            _effects.tryEmit(BookshelfManageScreenEffect.ShowMessage("排序保存失败\n${it.localizedMessage}"))
        }
    }

    private fun downloadBooks(bookUrls: Set<String>, downloadAllChapters: Boolean) {
        if (bookUrls.isEmpty()) return
        bookUrls.forEach { downloadFailureMessages.remove(it) }
        execute {
            batchCacheDownloadUseCase.execute(
                bookUrls = bookUrls,
                downloadAllChapters = downloadAllChapters,
                skipAudioBooks = true
            )
        }.onSuccess { count ->
            if (count > 0) {
                _effects.tryEmit(BookshelfManageScreenEffect.ShowMessage("已加入缓存队列: $count 本"))
            } else {
                _effects.tryEmit(BookshelfManageScreenEffect.ShowMessage("没有可缓存的书籍"))
            }
            syncDownloadRunning()
        }.onError {
            _effects.tryEmit(BookshelfManageScreenEffect.ShowMessage("批量缓存失败\n${it.localizedMessage}"))
        }
    }

    private fun changeBookSource(
        oldBookUrl: String,
        source: BookSource,
        book: Book,
        chapters: List<BookChapter>,
        options: ChangeSourceMigrationOptions,
    ) {
        execute {
            val oldBook = bookRepository.getBook(oldBookUrl) ?: return@execute null
            changeBookSourceUseCase.changeTo(oldBook, book, chapters, options)
        }.onSuccess { result ->
            result ?: return@onSuccess
            cacheCounts.remove(result.oldBookUrl)
            cacheCounts[result.book.bookUrl] = 0
            emitBookChanged(result.book.bookUrl)
            _effects.tryEmit(BookshelfManageScreenEffect.ShowMessage("换源完成"))
        }.onError {
            _effects.tryEmit(BookshelfManageScreenEffect.ShowMessage("换源失败\n${it.localizedMessage}"))
        }
    }

    private fun batchChangeBookSource(
        bookUrls: Set<String>,
        sources: List<BookSource>,
        options: ChangeSourceMigrationOptions,
    ) {
        if (bookUrls.isEmpty()) {
            _uiState.update { it.copy(changeSourceError = "未选择书籍") }
            return
        }
        if (sources.isEmpty()) {
            _uiState.update { it.copy(changeSourceError = "未选择书源") }
            return
        }
        execute {
            val concurrency = downloadCacheSettingsGateway.currentSettings.threadCount.coerceAtLeast(1)
            _uiState.update {
                it.copy(
                    isChangingSource = true,
                    changeSourceProgress = "0 / ${bookUrls.size}",
                    changeSourceMessage = "开始查找：${bookUrls.size} 本，${sources.size} 个书源，并发 $concurrency",
                    changeSourceError = null,
                    batchChangeOptions = options,
                    batchChangePreviewItems = emptyList()
                )
            }
            val books = bookUrls.mapNotNull { bookRepository.getBook(it) }
            changeBookSourceUseCase.prepareBatchChange(
                books = books,
                sources = sources,
                concurrency = concurrency,
            ) { current, total, bookName ->
                _uiState.update {
                    it.copy(changeSourceProgress = "$current / $total  $bookName")
                }
            }
        }.onSuccess { previewItems ->
            _uiState.update {
                it.copy(
                    batchChangePreviewItems = previewItems,
                    isChangingSource = false,
                    changeSourceProgress = null
                )
            }
            val matchedCount = previewItems.count { it.canMigrate }
            val skippedCount = previewItems.count {
                it.status == BatchChangeSourcePreviewStatus.Skipped
            }
            val notFoundCount = previewItems.size - matchedCount - skippedCount
            _uiState.update {
                it.copy(
                    changeSourceMessage = "查找完成：可迁移 $matchedCount 本，未找到 $notFoundCount 本，跳过 $skippedCount 本",
                    changeSourceError = null
                )
            }
        }.onError {
            val progress = uiState.value.changeSourceProgress.orEmpty()
            _uiState.update { state ->
                state.copy(
                    changeSourceError = "批量换源查找失败${if (progress.isBlank()) "" else "\n进度：$progress"}\n${it.localizedMessage}"
                )
            }
        }.onFinally {
            _uiState.update {
                it.copy(
                    isChangingSource = false,
                    changeSourceProgress = null
                )
            }
        }
    }

    private fun migratePreviewItem(oldBookUrl: String) {
        val item = uiState.value.batchChangePreviewItems.firstOrNull {
            it.oldBook.bookUrl == oldBookUrl
        } ?: return
        val candidate = item.selectedCandidate ?: return
        execute {
            val oldBook = bookRepository.getBook(oldBookUrl) ?: item.oldBook
            val chapters = changeBookSourceUseCase.loadCandidateChapters(
                candidate.source,
                candidate.book
            ) ?: error("获取目录失败")
            changeBookSourceUseCase.changeTo(
                oldBook = oldBook,
                newBook = candidate.book,
                chapters = chapters,
                options = uiState.value.batchChangeOptions,
            )
        }.onSuccess { result ->
            cacheCounts.remove(result.oldBookUrl)
            cacheCounts[result.book.bookUrl] = 0
            removePreviewItem(oldBookUrl)
            emitBookChanged(result.book.bookUrl)
            _effects.tryEmit(BookshelfManageScreenEffect.ShowMessage("迁移完成"))
        }.onError {
            _effects.tryEmit(BookshelfManageScreenEffect.ShowMessage("迁移失败\n${it.localizedMessage}"))
        }
    }

    private fun skipPreviewItem(oldBookUrl: String) {
        _uiState.update { state ->
            state.copy(
                batchChangePreviewItems = state.batchChangePreviewItems.map { item ->
                    if (item.oldBook.bookUrl == oldBookUrl) {
                        item.copy(status = BatchChangeSourcePreviewStatus.Skipped)
                    } else {
                        item
                    }
                }
            )
        }
    }

    private fun selectPreviewCandidate(oldBookUrl: String, candidateIndex: Int) {
        _uiState.update { state ->
            state.copy(
                batchChangePreviewItems = state.batchChangePreviewItems.map { item ->
                    if (item.oldBook.bookUrl == oldBookUrl) {
                        item.copy(
                            selectedCandidateIndex = candidateIndex.coerceIn(
                                0,
                                (item.candidates.size - 1).coerceAtLeast(0)
                            ),
                            status = BatchChangeSourcePreviewStatus.Matched
                        )
                    } else {
                        item
                    }
                }
            )
        }
    }

    private fun updatePreviewItem(
        oldBookUrl: String,
        source: BookSource,
        book: Book,
        chapterCount: Int,
    ) {
        _uiState.update { state ->
            state.copy(
                batchChangePreviewItems = state.batchChangePreviewItems.map { item ->
                    if (item.oldBook.bookUrl == oldBookUrl) {
                        book.totalChapterNum = chapterCount
                        item.copy(
                            candidates = listOf(
                                BatchChangeSourceCandidate(
                                    source = source,
                                    book = book,
                                    chapterCount = chapterCount
                                )
                            ) +
                                    item.candidates,
                            selectedCandidateIndex = 0,
                            status = BatchChangeSourcePreviewStatus.Matched
                        )
                    } else {
                        item
                    }
                }
            )
        }
    }

    private fun addPreviewItemToShelf(oldBookUrl: String) {
        val item = uiState.value.batchChangePreviewItems.firstOrNull {
            it.oldBook.bookUrl == oldBookUrl
        } ?: return
        val candidate = item.selectedCandidate ?: return
        execute {
            val chapters = changeBookSourceUseCase.loadCandidateChapters(
                candidate.source,
                candidate.book
            ) ?: error("获取目录失败")
            candidate.book.removeType(BookType.notShelf)
            if (candidate.book.order == 0) {
                candidate.book.order = bookRepository.getMinOrder() - 1
            }
            bookRepository.insert(candidate.book)
            bookRepository.insertChapters(*chapters.toTypedArray())
            candidate.book
        }.onSuccess {
            _effects.tryEmit(BookshelfManageScreenEffect.ShowMessage("已添加到书架"))
        }.onError {
            _effects.tryEmit(BookshelfManageScreenEffect.ShowMessage("添加书籍失败\n${it.localizedMessage}"))
        }
    }

    private fun openBookInfoPreview(book: Book, inBookshelf: Boolean) {
        execute {
            if (!inBookshelf) {
                searchRepository.saveSearchBooks(listOf(book.toSearchBook()))
            }
            book
        }.onSuccess {
            _effects.tryEmit(BookshelfManageScreenEffect.OpenBookInfo(it.bookUrl, it.name, it.author))
        }
    }

    private fun removePreviewItem(oldBookUrl: String) {
        _uiState.update {
            it.copy(
                batchChangePreviewItems = it.batchChangePreviewItems.filterNot { item ->
                    item.oldBook.bookUrl == oldBookUrl
                },
                cacheVersion = it.cacheVersion + 1
            )
        }
    }

    private fun migrateAllPreviewItems() {
        val items = uiState.value.batchChangePreviewItems.filter { it.canMigrate }
        if (items.isEmpty()) return
        execute {
            _uiState.update {
                it.copy(isChangingSource = true, changeSourceProgress = "0 / ${items.size}")
            }
            items.forEachIndexed { index, item ->
                _uiState.update {
                    it.copy(changeSourceProgress = "${index + 1} / ${items.size}  ${item.oldBook.name}")
                }
                val candidate = item.selectedCandidate ?: return@forEachIndexed
                val oldBook = bookRepository.getBook(item.oldBook.bookUrl) ?: item.oldBook
                val chapters = changeBookSourceUseCase.loadCandidateChapters(
                    candidate.source,
                    candidate.book
                ) ?: return@forEachIndexed
                changeBookSourceUseCase.changeTo(
                    oldBook = oldBook,
                    newBook = candidate.book,
                    chapters = chapters,
                    options = uiState.value.batchChangeOptions,
                )
            }
        }.onSuccess {
            cacheCounts.clear()
            _uiState.update { it.copy(batchChangePreviewItems = emptyList()) }
            _effects.tryEmit(BookshelfManageScreenEffect.ShowMessage("批量迁移完成"))
        }.onError {
            _effects.tryEmit(BookshelfManageScreenEffect.ShowMessage("批量迁移失败\n${it.localizedMessage}"))
        }.onFinally {
            _uiState.update {
                it.copy(
                    isChangingSource = false,
                    changeSourceProgress = null,
                    cacheVersion = it.cacheVersion + 1
                )
            }
        }
    }

    private fun addAllPreviewItemsToShelf() {
        val items = uiState.value.batchChangePreviewItems.filter { it.canMigrate }
        if (items.isEmpty()) return
        execute {
            _uiState.update {
                it.copy(isChangingSource = true, changeSourceProgress = "0 / ${items.size}")
            }
            items.forEachIndexed { index, item ->
                _uiState.update {
                    it.copy(changeSourceProgress = "${index + 1} / ${items.size}  ${item.oldBook.name}")
                }
                val candidate = item.selectedCandidate ?: return@forEachIndexed
                val chapters = changeBookSourceUseCase.loadCandidateChapters(
                    candidate.source,
                    candidate.book
                ) ?: return@forEachIndexed
                candidate.book.removeType(BookType.notShelf)
                if (candidate.book.order == 0) {
                    candidate.book.order = bookRepository.getMinOrder() - 1
                }
                bookRepository.insert(candidate.book)
                bookRepository.insertChapters(*chapters.toTypedArray())
            }
        }.onSuccess {
            _uiState.update { it.copy(batchChangePreviewItems = emptyList()) }
            _effects.tryEmit(BookshelfManageScreenEffect.ShowMessage("批量添加完成"))
        }.onError {
            _effects.tryEmit(BookshelfManageScreenEffect.ShowMessage("批量添加失败\n${it.localizedMessage}"))
        }.onFinally {
            _uiState.update {
                it.copy(
                    isChangingSource = false,
                    changeSourceProgress = null,
                    cacheVersion = it.cacheVersion + 1
                )
            }
        }
    }

    private fun clearCacheForBook(book: Book) {
        execute {
            clearBookCacheUseCase.execute(book.bookUrl)
        }.onSuccess { bookUrl ->
            bookUrl ?: return@onSuccess
            cacheCounts[bookUrl] = 0
            emitBookChanged(bookUrl)
        }
    }

    private fun emitBookChanged(bookUrl: String) {
        _uiState.update { it.copy(cacheVersion = it.cacheVersion + 1) }
        _effects.tryEmit(BookshelfManageScreenEffect.NotifyBookChanged(bookUrl))
    }

    private fun emitBooksChanged(bookUrls: Set<String>) {
        if (bookUrls.isEmpty()) return
        _uiState.update { it.copy(cacheVersion = it.cacheVersion + 1) }
    }

}
