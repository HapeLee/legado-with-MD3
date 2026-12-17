package io.legado.app.ui.book.toc

import android.app.Application
import android.util.Log
import android.net.Uri
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import io.legado.app.R
import io.legado.app.base.BaseRuleViewModel
import io.legado.app.constant.AppLog
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookMarking
import io.legado.app.data.entities.Bookmark
import io.legado.app.data.entities.ReadAloudAudioDownload
import io.legado.app.data.entities.ReplaceRule
import io.legado.app.data.repository.BookRepository
import io.legado.app.data.repository.BookSourceRepository
import io.legado.app.data.repository.BookmarkRepository
import io.legado.app.data.repository.ReadSettingsRepository
import io.legado.app.domain.gateway.BookMarkingGateway
import io.legado.app.domain.gateway.OtherSettingsGateway
import io.legado.app.domain.model.TextProcessAnchor
import io.legado.app.domain.usecase.CacheBookChaptersUseCase
import io.legado.app.help.book.BookHelp
import io.legado.app.help.book.ContentProcessor
import io.legado.app.help.book.isEpub
import io.legado.app.help.book.isLocal
import io.legado.app.help.book.isMarkdown
import io.legado.app.help.book.isMobi
import io.legado.app.help.bookmark.BookmarkExporter
import io.legado.app.help.readaloud.cast.CastAssignmentStore
import io.legado.app.help.readaloud.playback.ReadAloudAudioStore
import io.legado.app.model.CacheBook
import io.legado.app.model.ReadAloud
import io.legado.app.model.ReadBook
import io.legado.app.model.cache.CacheBookDownloadState
import io.legado.app.model.localBook.EpubFile
import io.legado.app.model.localBook.LocalBook
import io.legado.app.model.localBook.MobiFile
import io.legado.app.model.webBook.WebBook
import io.legado.app.ui.widget.components.importComponents.BaseImportUiState
import io.legado.app.ui.widget.components.list.ListUiState
import io.legado.app.ui.widget.components.list.SelectableItem
import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonObject
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.ImmutableSet
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentSetOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toImmutableSet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flatMapMerge
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class TocAudioDownloadState { None, Complete, Partial, Unverified }

internal fun ReadAloudAudioDownload.toTocAudioDownloadState(): TocAudioDownloadState = when {
    sentenceCount <= 0 -> TocAudioDownloadState.None
    isComplete -> TocAudioDownloadState.Complete
    expectedSentenceCount == null -> TocAudioDownloadState.Unverified
    else -> TocAudioDownloadState.Partial
}

@Immutable
data class TocItemUi(
    override val id: Int,
    val title: String,
    val tag: String?,
    val isVolume: Boolean,
    val tocLevel: Int,
    val isVip: Boolean,
    val isPay: Boolean,
    val isDur: Boolean,
    val isSelected: Boolean,
    val downloadState: DownloadState,
    val wordCount: String?,
    val hasCastAssignment: Boolean,
    val audioDownloadState: TocAudioDownloadState = TocAudioDownloadState.None,
) : SelectableItem<Int>

@Immutable
data class TocBookmarkItemUi(
    val id: Long,
    val chapterIndex: Int,
    val chapterPos: Int,
    val content: String,
    val chapterName: String,
    val isDur: Boolean,
    val raw: Bookmark
)

/** 划线/高亮笔记（book_marks 表）在目录 Sheet 里的展示项。 */
@Immutable
data class TocMarkingItemUi(
    val id: String,
    val chapterIndex: Int,
    val chapterPos: Int,
    val text: String,
    val note: String,
    val chapterName: String,
    /** 创建时的源（源指纹），用于在笔记页标出跨源笔记。 */
    val bookUrl: String,
    val isDur: Boolean,
    val raw: BookMarking
)

@Stable
data class TocActionState(
    override val items: ImmutableList<TocItemUi> = persistentListOf(),
    override val selectedIds: ImmutableSet<Int> = persistentSetOf(),
    override val searchKey: String = "",
    override val isSearch: Boolean = false,
    override val isLoading: Boolean = false,
    val downloadSummary: String = "",
    val useReplace: Boolean = false,
    val showWordCount: Boolean = true,
    val titleReplaceProgress: Float? = null,
) : ListUiState<TocItemUi>

@Stable
data class TocUiState(
    val action: TocActionState = TocActionState(),
    val book: Book? = null,
    val collapsedVolumes: ImmutableSet<Int> = persistentSetOf(),
    val bookmarks: ImmutableList<TocBookmarkItemUi> = persistentListOf(),
    val markings: ImmutableList<TocMarkingItemUi> = persistentListOf(),
    val isSplitLongChapter: Boolean = false,
    val isReverse: Boolean = false,
    /** 章节表尚未首次发射。用于区分「加载中」与「目录确实为空」。 */
    val isLoading: Boolean = true,
)

sealed interface TocIntent {
    data class LoadBook(val bookUrl: String, val book: Book? = null) : TocIntent
    data class SetSearchMode(val enabled: Boolean) : TocIntent
    data class SetSearchQuery(val query: String) : TocIntent
    data class ToggleVolume(val id: Int) : TocIntent
    data class ToggleSelection(val id: Int) : TocIntent
    data class SaveTocRegex(val regex: String) : TocIntent
    data class ExportBookmarks(val uri: Uri, val isMarkdown: Boolean) : TocIntent
    data class UpdateBookmark(val bookmark: Bookmark) : TocIntent
    data class DeleteBookmark(val bookmark: Bookmark) : TocIntent
    data class DownloadChapter(val id: Int) : TocIntent
    data object DownloadAll : TocIntent
    data object DownloadSelected : TocIntent
    data object SelectAll : TocIntent
    data object InvertSelection : TocIntent
    data object ClearSelection : TocIntent
    data object SelectFromLast : TocIntent
    data object AddBookmarksForSelected : TocIntent
    data object DeleteAssignmentsForSelected : TocIntent
    data object DeleteAudioDownloadsForSelected : TocIntent
    data object ToggleUseReplace : TocIntent
    data object ToggleShowWordCount : TocIntent
    data object ReverseToc : TocIntent
    data object ToggleSplitLongChapter : TocIntent
    data object ExpandAllVolumes : TocIntent
    data object CollapseAllVolumes : TocIntent
    data object UpdateToc : TocIntent
}

sealed interface TocEffect {
    data class ShowMessage(val message: String) : TocEffect
}

data class TocDomainItem(
    val chapter: BookChapter,
    val displayTitle: String,
    val downloadState: DownloadState,
    val hasCastAssignment: Boolean = false,
    val audioDownloadState: TocAudioDownloadState = TocAudioDownloadState.None,
)

private data class DownloadContext(
    val downloadState: CacheBookDownloadState?,
    val cachedChapterIndices: Set<Int>
)

private data class TocUiConfig(
    val collapsedVolumes: Set<Int>,
    val useReplace: Boolean,
    val showWordCount: Boolean,
    val isReverse: Boolean,
    val defaultReplaceEnabled: Boolean,
    val chineseConverterType: Int,
)

private data class TocPreferences(
    val useReplace: Boolean,
    val showWordCount: Boolean
)

internal data class TitleCacheKey(
    val bookUrl: String,
    val useReplace: Boolean,
    val rulesFingerprint: Int,
    val chineseConverterType: Int,
    val chapterCount: Int,
    val chaptersFingerprint: Long
)

internal object TocTitleCache {
    private const val MAX_ENTRIES = 8
    private val entries = object : LinkedHashMap<TitleCacheKey, Map<Int, String>>(
        MAX_ENTRIES,
        0.75f,
        true
    ) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<TitleCacheKey, Map<Int, String>>?
        ): Boolean = size > MAX_ENTRIES
    }

    @Synchronized
    fun get(key: TitleCacheKey): Map<Int, String>? = entries[key]

    @Synchronized
    fun put(key: TitleCacheKey, titles: Map<Int, String>) {
        entries[key] = titles.toMap()
    }

    @Synchronized
    fun clear() = entries.clear()
}

private data class TitleReplaceState(
    val cacheKey: TitleCacheKey? = null,
    val titles: Map<Int, String> = emptyMap(),
    val completed: Int = 0,
    val total: Int = 0,
    val isRunning: Boolean = false
)

@OptIn(ExperimentalCoroutinesApi::class)
class TocViewModel(
    application: Application,
    savedStateHandle: SavedStateHandle,
    private val cacheBookChaptersUseCase: CacheBookChaptersUseCase,
    private val bookRepository: BookRepository,
    private val bookSourceRepository: BookSourceRepository,
    private val bookmarkRepository: BookmarkRepository,
    private val bookMarkingGateway: BookMarkingGateway,
    private val readSettingsRepository: ReadSettingsRepository,
    private val otherSettingsGateway: OtherSettingsGateway,
) : BaseRuleViewModel<TocItemUi, TocDomainItem, Int, TocActionState>(
    application,
    initialState = TocActionState()
) {

    private val bookUrlFlow = MutableStateFlow(savedStateHandle.get<String>("bookUrl"))

    /**
     * 阅读页宿主提供的内存 Book。books 表不是可靠的书籍信息来源：未在架/临时书、
     * URL 漂移，或 Room Flow 首帧尚未发射时，flowBook 都可能给不出 Book，而整棵
     * 目录树（章节列表、Header、书签、笔记）原本都卡在 bookState 非 null 上。
     * DB 值优先，保证设置与进度变更仍然能刷新书籍信息。
     */
    private val _hostBook = MutableStateFlow<Book?>(null)
    private val dbBookFlow = bookUrlFlow
        .filterNotNull()
        .flatMapLatest { url ->
            bookRepository.flowBook(url)
        }
    val bookState = combine(_hostBook, dbBookFlow.onStart { emit(null) }) { host, db -> db ?: host }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val isSplitLongChapter: Boolean get() = bookState.value?.getSplitLongChapter() ?: false

    private val _collapsedVolumes = MutableStateFlow<Set<Int>>(emptySet())

    /**
     * 章节表首次发射后置 true。目录首帧靠它区分「还在加载」与「目录确实为空」；
     * 换书时由 [onIntent] 的 LoadBook 复位。
     */
    private val _chaptersLoaded = MutableStateFlow(false)

    /** 折叠卷集合 + 章节加载标记合成一路，让 screenState 保持 5 路 combine。 */
    private val tocMetaFlow = combine(_collapsedVolumes, _chaptersLoaded) { collapsed, loaded ->
        collapsed to loaded
    }
    private val _effects = MutableSharedFlow<TocEffect>(extraBufferCapacity = 16)
    val effects = _effects.asSharedFlow()

    val downloadSummary: StateFlow<String> =
        CacheBook.downloadSummaryFlow
            .stateIn(
                viewModelScope,
                SharingStarted.WhileSubscribed(5000),
                ""
            )

    // 按需阅读写的图片/正文不经过 CacheBook，不会有 cacheSuccessFlow，只能在目录打开时重扫补齐。
    private val cachedChapterRescan = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    private val _cachedChapterIndices: StateFlow<Set<Int>> = bookState.filterNotNull()
        .map { it.bookUrl to it.getFolderName() }
        .distinctUntilChanged()
        .flatMapLatest { (bookUrl, _) ->
            flow {
                suspend fun scanCached(): Set<Int> {
                    val book = bookRepository.getBook(bookUrl) ?: return emptySet()
                    return bookRepository.getChapters(bookUrl)
                        .filter { chapter ->
                            // 显示用宽松判定：有正文即算已缓存（缺图不再判为未缓存）；
                            // 下载是否需要补图仍用严格的 isChapterCacheComplete。
                            chapter.isVolume || withContext(Dispatchers.IO) {
                                BookHelp.hasContent(book, chapter)
                            }
                        }
                        .mapTo(mutableSetOf()) { it.index }
                }

                var cached = scanCached()
                emit(cached)
                merge(
                    CacheBook.cacheSuccessFlow
                        .filter { it.bookUrl == bookUrl }
                        .map { chapter -> chapter },
                    cachedChapterRescan.map { null },
                ).collect { chapter ->
                    cached = if (chapter == null) {
                        scanCached()
                    } else if (chapter.isVolume ||
                        withContext(Dispatchers.IO) {
                            bookRepository.getBook(bookUrl)?.let {
                                BookHelp.hasContent(it, chapter)
                            } == true
                        }
                    ) {
                        cached + chapter.index
                    } else {
                        cached - chapter.index
                    }
                    emit(cached)
                }
            }
        }
        .flowOn(Dispatchers.IO)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = emptySet()
        )

    val bookmarkUiList: StateFlow<List<TocBookmarkItemUi>> =
        combine(
            bookState.filterNotNull(),
            _searchKey
        ) { book, query ->
            book to query
        }
            .flatMapLatest { (book, query) ->
                bookmarkRepository
                    .flowByBook(book.name, book.author)
                    .map { list ->
                        list
                            .asSequence()
                            .filter {
                                query.isBlank() ||
                                        it.content.contains(query, ignoreCase = true)
                            }
                            .map { bookmark ->
                                TocBookmarkItemUi(
                                    id = bookmark.time,
                                    chapterIndex = bookmark.chapterIndex,
                                    chapterPos = bookmark.chapterPos,
                                    content = bookmark.content,
                                    chapterName = bookmark.chapterName,
                                    isDur = bookmark.chapterIndex == book.durChapterIndex,
                                    raw = bookmark
                                )
                            }
                            .toList()
                    }
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5000),
                initialValue = emptyList()
            )

    val markingUiList: StateFlow<List<TocMarkingItemUi>> =
        combine(
            bookState.filterNotNull(),
            _searchKey
        ) { book, query ->
            book to query
        }
            .flatMapLatest { (book, query) ->
                // 按「书名+作者」订阅全部章节的标记：换源后跨源笔记仍列出
                bookMarkingGateway
                    .flowByBook(book.name, book.author)
                    .map { list ->
                        list
                            .asSequence()
                            .mapNotNull { marking ->
                                val anchor = GSON
                                    .fromJsonObject<TextProcessAnchor>(marking.anchorJson)
                                    .getOrNull()
                                    ?: return@mapNotNull null
                                TocMarkingItemUi(
                                    id = marking.id,
                                    chapterIndex = marking.chapterIndex ?: anchor.chapterIndex,
                                    chapterPos = anchor.chapterPosition ?: 0,
                                    text = anchor.selectedText,
                                    note = marking.note,
                                    chapterName = marking.chapterName,
                                    bookUrl = marking.bookUrl,
                                    isDur = marking.chapterIndex == book.durChapterIndex,
                                    raw = marking,
                                )
                            }
                            .filter {
                                query.isBlank() ||
                                        it.text.contains(query, ignoreCase = true) ||
                                        it.note.contains(query, ignoreCase = true)
                            }
                            .toList()
                    }
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5000),
                initialValue = emptyList()
            )

    /**
     * Eagerly：玻璃 sheet 未展开时，其内容所在的 root dialog host 子组合尚未建立，目录
     * 没有订阅者。VM 一旦由宿主绑定 bookUrl 就立即加载，StateFlow 在订阅建立时回放最新
     * 一帧，避免打开瞬间出现空白首帧。
     */
    val screenState: StateFlow<TocUiState> by lazy {
        combine(
            uiState,
            bookState,
            tocMetaFlow,
            bookmarkUiList,
            markingUiList,
        ) { action, book, meta, bookmarks, markings ->
            val (collapsed, chaptersLoaded) = meta
            TocUiState(
                action = action,
                book = book,
                collapsedVolumes = collapsed.toImmutableSet(),
                bookmarks = bookmarks.toImmutableList(),
                markings = markings.toImmutableList(),
                isSplitLongChapter = book?.getSplitLongChapter() ?: false,
                isReverse = book?.getReverseToc() ?: false,
                isLoading = !chaptersLoaded,
            )
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = TocUiState(),
        )
    }

    private val reverseFlow =
        bookState.map { it?.getReverseToc() ?: false }
            .distinctUntilChanged()

    private val tocPreferences = readSettingsRepository.preferences
        .map {
            TocPreferences(
                useReplace = it.tocUiUseReplace,
                showWordCount = it.tocCountWords
            )
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = TocPreferences(useReplace = false, showWordCount = true)
        )

    private val downloadContextFlow = combine(
        bookState.filterNotNull().map { it.bookUrl }.distinctUntilChanged(),
        CacheBook.downloadStateFlow,
        _cachedChapterIndices
    ) { bookUrl, state, cached ->
        DownloadContext(state.books[bookUrl], cached)
    }

    private val uiConfigFlow = combine(
        _collapsedVolumes,
        tocPreferences,
        reverseFlow,
        otherSettingsGateway.settings,
        readSettingsRepository.settings,
    ) { collapsed, tocPreferences, isReverse, otherSettings, readSettings ->
        TocUiConfig(
            collapsedVolumes = collapsed,
            useReplace = tocPreferences.useReplace,
            showWordCount = tocPreferences.showWordCount,
            isReverse = isReverse,
            defaultReplaceEnabled = otherSettings.replaceEnableDefault,
            chineseConverterType = readSettings.chineseConverterType,
        )
    }

    private val titleReplaceState = MutableStateFlow(TitleReplaceState())
    private var titleCacheJob: Job? = null
    private var lastTitleCacheKey: TitleCacheKey? = null

    /** 目录行右侧那两枚状态图标的数据源：本章分配过角色 / 本章下载过听书音频。 */
    private data class TocStatusFlags(
        val assigned: Set<Int> = emptySet(),
        val audioDownloads: Map<Int, TocAudioDownloadState> = emptyMap(),
    )

    private val statusFlagsFlow: Flow<TocStatusFlags> = bookUrlFlow
        .filterNotNull()
        .flatMapLatest { url ->
            combine(
                CastAssignmentStore.flowAssignedChapters(url),
                ReadAloudAudioStore.flowDownloadRecords(url),
            ) { assigned, downloaded ->
                TocStatusFlags(
                    assigned = assigned.toSet(),
                    audioDownloads = downloaded.associate { it.chapterIndex to it.toTocAudioDownloadState() },
                )
            }
        }
        .flowOn(Dispatchers.IO)

    // 章节列表只依赖宿主给定的 bookUrl：books 表查不到（未在架书、URL 漂移、
    // Room Flow 尚未首帧发射）时，整棵目录树不能因此永远不发射。
    // 状态类上游也各带首帧默认值，避免等整书缓存扫描和角色/音频表。
    override val rawDataFlow: Flow<List<TocDomainItem>> = combine(
        bookUrlFlow.filterNotNull().distinctUntilChanged()
            .flatMapLatest { bookRepository.flowChapters(it) },
        downloadContextFlow.onStart {
            emit(
                DownloadContext(
                    downloadState = CacheBook.downloadStateFlow.value
                        .books[bookState.value?.bookUrl],
                    cachedChapterIndices = _cachedChapterIndices.value,
                )
            )
        },
        uiConfigFlow.onStart {
            // 读同步快照而不是 tocPreferences.value：后者是 WhileSubscribed 的 stateIn，
            // 首帧还没订阅时会退回默认值，开启标题替换的书会先闪一版原始标题。
            val settings = readSettingsRepository.currentSettings
            emit(
                TocUiConfig(
                    collapsedVolumes = _collapsedVolumes.value,
                    useReplace = settings.tocUiUseReplace,
                    showWordCount = settings.tocCountWords,
                    isReverse = bookState.value?.getReverseToc() ?: false,
                    defaultReplaceEnabled = otherSettingsGateway.currentSettings.replaceEnableDefault,
                    chineseConverterType = settings.chineseConverterType,
                )
            )
        },
        titleReplaceState,
        statusFlagsFlow.onStart { emit(TocStatusFlags()) }
    ) { originalChapters, downloadCtx, config, titleState, statusFlags ->
        // 兜底 Book 只用于规则/缓存判定，保证即使 books 表无行也先给出章节列表。
        val book = bookState.value ?: Book(bookUrl = bookUrlFlow.value.orEmpty())

        val normalizedChapters = originalChapters.normalizeFlatTocLevels()
        val processedChapters = if (config.isReverse) {
            normalizedChapters.reverseTocHierarchy()
        } else {
            normalizedChapters
        }

        val replaceRules = if (
            config.useReplace && book.getUseReplaceRule(config.defaultReplaceEnabled)
        ) {
            ContentProcessor.get(book.name, book.origin).getTitleReplaceRules()
        } else emptyList()

        updateTitleReplaceCacheIfNeeded(
            book = book,
            chapters = processedChapters,
            replaceRules = replaceRules,
            useReplace = config.useReplace,
            defaultReplaceEnabled = config.defaultReplaceEnabled,
            chineseConverterType = config.chineseConverterType,
        )

        if (book.isLocal) {
            return@combine processedChapters.map { chapter ->
                val baseTitle = chapter.getDisplayTitle(
                    useReplace = false,
                    chineseConverterType = config.chineseConverterType,
                )
                TocDomainItem(
                    chapter = chapter,
                    displayTitle = titleState.titles[chapter.index] ?: baseTitle,
                    downloadState = DownloadState.LOCAL,
                    hasCastAssignment = chapter.index in statusFlags.assigned,
                    audioDownloadState = statusFlags.audioDownloads[chapter.index] ?: TocAudioDownloadState.None,
                )
            }
        }

        val runningIndices = downloadCtx.downloadState?.runningIndices.orEmpty()
        val errorIndices = downloadCtx.downloadState?.failedIndices.orEmpty()
        val cachedChapterIndices = downloadCtx.cachedChapterIndices

        processedChapters.map { chapter ->
            val downloadState = when {
                chapter.index in runningIndices -> DownloadState.DOWNLOADING
                chapter.index in errorIndices -> DownloadState.ERROR
                chapter.index in cachedChapterIndices -> DownloadState.SUCCESS
                else -> DownloadState.NONE
            }

            val baseTitle = chapter.getDisplayTitle(
                useReplace = false,
                chineseConverterType = config.chineseConverterType,
            )
            TocDomainItem(
                chapter,
                titleState.titles[chapter.index] ?: baseTitle,
                downloadState,
                statusFlags.assigned.contains(chapter.index),
                statusFlags.audioDownloads[chapter.index] ?: TocAudioDownloadState.None,
            )
        }

    }.flowOn(Dispatchers.Default)
        .catch { cause ->
            // 上游任一状态流抛异常时，combine 会永远不发射，UI 便无限转圈。
            // 结束加载态并留在日志里，避免无反馈的假死，也便于真机定位。
            Log.e("TocViewModel", "目录数据流失败", cause)
            _chaptersLoaded.value = true
            emit(emptyList())
        }
        .onEach { _chaptersLoaded.value = true }

    val useReplace get() = tocPreferences.value.useReplace
    val showWordCount get() = tocPreferences.value.showWordCount

    @Suppress("OVERRIDE_DEPRECATION")
    override fun filterData(data: List<TocDomainItem>, key: String): List<TocDomainItem> {
        return if (key.isBlank()) {
            filterCollapsedToc(data, _collapsedVolumes.value)
        } else {
            filterSearchedToc(data, key)
        }
    }

    override fun composeUiState(
        items: List<TocItemUi>,
        selectedIds: Set<Int>,
        isSearch: Boolean,
        isUploading: Boolean,
        importState: BaseImportUiState<TocDomainItem>
    ): TocActionState {

        val durIndex = bookState.value?.durChapterIndex ?: -1

        val updatedItems = items.map { uiItem ->
            uiItem.copy(
                isSelected = uiItem.id in selectedIds,
                isDur = uiItem.id == durIndex
            )
        }

        return TocActionState(
            items = updatedItems.toImmutableList(),
            selectedIds = selectedIds.toImmutableSet(),
            searchKey = _searchKey.value,
            isSearch = isSearch,
            isLoading = isUploading,
            downloadSummary = downloadSummary.value,
            useReplace = tocPreferences.value.useReplace,
            showWordCount = tocPreferences.value.showWordCount,
            titleReplaceProgress = titleReplaceState.value
                .takeIf { it.isRunning && it.total > 0 }
                ?.let { it.completed.toFloat() / it.total },
        )
    }

    override fun TocDomainItem.toUiItem(): TocItemUi {
        val wordCountText = if (showWordCount) {
            chapter.wordCount
        } else {
            null
        }

        return TocItemUi(
            id = chapter.index,
            title = displayTitle,
            tag = chapter.tag,
            isVolume = chapter.isVolume,
            tocLevel = chapter.tocLevel,
            isVip = chapter.isVip,
            isPay = chapter.isPay,
            isDur = false,
            isSelected = false,
            downloadState = downloadState,
            wordCount = wordCountText,
            hasCastAssignment = hasCastAssignment,
            audioDownloadState = audioDownloadState,
        )
    }

    override fun ruleItemToEntity(item: TocItemUi): TocDomainItem {
        throw NotImplementedError("TOC 不需要向后反转实体")
    }

    override suspend fun generateJson(entities: List<TocDomainItem>) = ""
    override fun parseImportRules(text: String): List<TocDomainItem> = emptyList()
    override fun hasChanged(newRule: TocDomainItem, oldRule: TocDomainItem) = false
    override suspend fun findOldRule(newRule: TocDomainItem) = null
    override fun saveImportedRules() {}

    /**
     * 组合期同步绑定输入：幂等、无 I/O。screenState 的订阅建立时 bookUrl 与 Book
     * 必须已经就绪，否则首次打开会卡在「等 LaunchedEffect 执行」的单点时序上。
     * 缓存重扫仍只由 [TocIntent.LoadBook] 触发，避免每次重组都全量扫描。
     */
    fun bindBook(bookUrl: String, book: Book?) {
        if (bookUrl.isEmpty()) return
        val changed = bookUrlFlow.value != bookUrl
        if (changed) {
            clearSelection()
            _collapsedVolumes.value = emptySet()
            _chaptersLoaded.value = false
            // 换书必须清掉上一本的兜底，否则 DB 查不到时会显示旧书信息。
            _hostBook.value = book?.takeIf { it.bookUrl == bookUrl }
            bookUrlFlow.value = bookUrl
        } else if (book != null && book.bookUrl == bookUrl &&
            _hostBook.value?.bookUrl != bookUrl
        ) {
            _hostBook.value = book
        }
    }

    fun onIntent(intent: TocIntent) {
        when (intent) {
            is TocIntent.LoadBook -> {
                bindBook(intent.bookUrl, intent.book)
                cachedChapterRescan.tryEmit(Unit)
            }
            is TocIntent.SetSearchMode -> setSearchMode(intent.enabled)
            is TocIntent.SetSearchQuery -> setSearchKey(intent.query)
            is TocIntent.ToggleVolume -> toggleVolume(intent.id)
            is TocIntent.ToggleSelection -> toggleSelection(intent.id)
            is TocIntent.SaveTocRegex -> saveTocRegex(intent.regex)
            is TocIntent.ExportBookmarks -> exportCurrentBookBookmarks(intent.uri, intent.isMarkdown)
            is TocIntent.UpdateBookmark -> updateBookmark(intent.bookmark)
            is TocIntent.DeleteBookmark -> deleteBookmark(intent.bookmark)
            is TocIntent.DownloadChapter -> downloadChapter(intent.id)
            TocIntent.DownloadAll -> downloadAll()
            TocIntent.DownloadSelected -> downloadSelected()
            TocIntent.SelectAll -> selectAll()
            TocIntent.InvertSelection -> invertSelection()
            TocIntent.ClearSelection -> clearSelection()
            TocIntent.SelectFromLast -> selectFromLast()
            TocIntent.AddBookmarksForSelected -> addBookmarksForSelected()
            TocIntent.DeleteAssignmentsForSelected -> deleteAssignmentsForSelected()
            TocIntent.DeleteAudioDownloadsForSelected -> deleteAudioDownloadsForSelected()
            TocIntent.ToggleUseReplace -> toggleUseReplace()
            TocIntent.ToggleShowWordCount -> toggleShowWordCount()
            TocIntent.ReverseToc -> reverseToc()
            TocIntent.ToggleSplitLongChapter -> toggleSplitLongChapter()
            TocIntent.ExpandAllVolumes -> expandAllVolumes()
            TocIntent.CollapseAllVolumes -> collapseAllVolumes()
            TocIntent.UpdateToc -> updateToc()
        }
    }

    fun reverseToc() = execute {
        val currentBook = bookState.value ?: return@execute
        val currentConfig = currentBook.readConfig ?: Book.ReadConfig()
        val newConfig = currentConfig.copy(reverseToc = !currentConfig.reverseToc)
        val newBook = currentBook.copy(readConfig = newConfig)
        bookRepository.update(newBook)
        //bookState.value = newBook
    }

    fun updateToc() = execute {
        val book = bookState.value ?: return@execute
        if (book.isLocal) {
            if (book.isEpub) {
                BookHelp.clearCache(book)
                EpubFile.clear()
            }
            if (book.isMobi) {
                MobiFile.clear()
            }
            if (book.isMarkdown) {
                BookHelp.clearCache(book)
            }
            kotlin.runCatching {
                LocalBook.getChapterList(book).let {
                    bookRepository.replaceChaptersAndUpdateBook(book, it)
                    ReadBook.onChapterListUpdated(book)
                }
            }.onFailure {
                AppLog.put("LoadTocError:${it.localizedMessage}", it)
                _effects.tryEmit(TocEffect.ShowMessage(it.localizedMessage ?: "Error"))
            }
        } else {
            val source = bookSourceRepository.getBookSource(book.origin)
            source?.let {
                val oldBook = book.copy()
                WebBook.getChapterListAwait(it, book, true)
                    .onSuccess { cList ->
                        if (oldBook.bookUrl == book.bookUrl) {
                            bookRepository.update(book)
                        } else {
                            bookRepository.replace(oldBook, book)
                            BookHelp.updateCacheFolder(oldBook, book)
                        }
                        bookRepository.deleteChaptersByBook(oldBook.bookUrl)
                        bookRepository.insertChapters(*cList.toTypedArray())
                        ReadBook.onChapterListUpdated(book, oldBook.bookUrl)
                    }.onFailure {
                        AppLog.put("LoadTocError:${it.localizedMessage}", it)
                        _effects.tryEmit(TocEffect.ShowMessage(it.localizedMessage ?: "Error"))
                    }
            }
        }
    }

    fun toggleUseReplace() {
        viewModelScope.launch {
            readSettingsRepository.setTocUiUseReplace(!tocPreferences.value.useReplace)
        }
    }

    fun toggleShowWordCount() {
        viewModelScope.launch {
            readSettingsRepository.setTocCountWords(!tocPreferences.value.showWordCount)
        }
    }

    fun toggleVolume(volumeIndex: Int) {
        if (_searchKey.value.isNotBlank()) return
        _collapsedVolumes.update { current ->
            if (current.contains(volumeIndex)) current - volumeIndex else current + volumeIndex
        }
    }

    fun expandAllVolumes() {
        if (_searchKey.value.isNotBlank()) return
        _collapsedVolumes.value = emptySet()
    }

    fun collapseAllVolumes() {
        if (_searchKey.value.isNotBlank()) return
        execute {
            val bookUrl = bookState.value?.bookUrl ?: return@execute
            val volumes =
                bookRepository.getChapters(bookUrl).filter { it.isVolume }.map { it.index }
                    .toSet()
            _collapsedVolumes.value = volumes
        }
    }

    fun selectAll() {
        setSelection(uiState.value.items.map { it.id }.toSet())
    }

    fun invertSelection() {
        val allIds = uiState.value.items.map { it.id }.toSet()
        setSelection(allIds - _selectedIds.value)
    }

    fun clearSelection() {
        setSelection(emptySet())
    }

    fun selectFromLast() {
        val currentItems = uiState.value.items
        val maxSelectedId = _selectedIds.value.maxOrNull() ?: return
        val maxIndex = currentItems.indexOfFirst { it.id == maxSelectedId }
        if (maxIndex == -1) return
        setSelection(_selectedIds.value + currentItems.drop(maxIndex + 1).map { it.id })
    }

    fun saveTocRegex(newRegex: String) {
        val book = bookState.value ?: return
        book.tocUrl = newRegex
        upBookTocRule(book) { error ->
            if (error != null) {
                showMessage(context.getString(R.string.toc_rule_update_failed, error.localizedMessage))
            }
            else {
                showMessage(R.string.toc_rule_updated)
                if (ReadBook.book?.bookUrl == book.bookUrl) ReadBook.upMsg(null)
            }
        }
    }

    fun toggleSplitLongChapter() {
        val book = bookState.value ?: return
        val newState = !isSplitLongChapter
        book.setSplitLongChapter(newState)
        upBookTocRule(book) { error ->
            if (error != null) {
                showMessage(context.getString(R.string.setting_failed, error.localizedMessage))
            } else {
                showMessage(
                    if (newState) R.string.split_long_chapters_enabled
                    else R.string.split_long_chapters_disabled
                )
            }
        }
    }

    private fun upBookTocRule(book: Book, complete: (Throwable?) -> Unit) {
        _isUploading.value = true
        execute {
            bookRepository.update(book)
            LocalBook.getChapterList(book).let { chapters ->
                bookRepository.replaceChaptersAndUpdateBook(book, chapters)
                ReadBook.onChapterListUpdated(book)
                //bookState.value = book
            }
        }.onSuccess {
            _isUploading.value = false
            complete.invoke(null)
        }.onError {
            _isUploading.value = false
            complete.invoke(it)
        }
    }

    fun exportCurrentBookBookmarks(fileUri: Uri, isMd: Boolean) = viewModelScope.launch {
        try {
            val book = bookState.value ?: return@launch
            val bookmarks = bookmarkRepository.getByBook(book.name, book.author)
            if (bookmarks.isEmpty()) {
                showMessage(R.string.no_bookmarks_to_export)
                return@launch
            }
            BookmarkExporter.exportToUri(
                context = getApplication(), fileUri = fileUri, bookmarks = bookmarks,
                isMd = isMd, bookName = book.name, author = book.author
            )
            showMessage(R.string.save_success)
        } catch (e: Exception) {
            showMessage(context.getString(R.string.save_failed_with_error, e.message))
        }
    }

    fun updateBookmark(bookmark: Bookmark) =
        viewModelScope.launch(Dispatchers.IO) { bookmarkRepository.save(bookmark) }

    fun deleteBookmark(bookmark: Bookmark) =
        viewModelScope.launch(Dispatchers.IO) { bookmarkRepository.delete(bookmark) }

    fun addBookmarksForSelected() = viewModelScope.launch(Dispatchers.IO) {
        val book = bookState.value ?: return@launch
        val selectedItems = uiState.value.items
            .asSequence()
            .filter { it.id in uiState.value.selectedIds }
            .filterNot { it.isVolume }
            .toList()

        if (selectedItems.isEmpty()) {
            showMessage(R.string.select_chapters)
            return@launch
        }

        val bookmarks = selectedItems.map { item ->
            Bookmark(
                bookName = book.name,
                bookAuthor = book.author,
                // 保留创建时书源，换源后跳转时才能校验章节坐标是否仍可靠。
                bookUrl = book.bookUrl,
                chapterIndex = item.id,
                chapterPos = 0,
                chapterName = item.title,
                bookText = "",
                content = ""
            )
        }

        bookmarkRepository.saveAll(bookmarks)
        showMessage(context.getString(R.string.bookmarks_added_count, bookmarks.size))
        withContext(Dispatchers.Main) {
            clearSelection()
        }
    }

    /** 删除所选章节的角色分配（目录长按菜单「删除分配」）。 */
    fun deleteAssignmentsForSelected() = deleteSelectedChapters(
        { book, index -> CastAssignmentStore.deleteChapter(book.bookUrl, index) },
        R.string.cast_assignment_deleted_chapters,
    )

    /** 删除所选章节的听书音频（目录长按菜单「删除听书」）。 */
    fun deleteAudioDownloadsForSelected() = deleteSelectedChapters(
        { book, index -> ReadAloudAudioStore.delete(book.bookUrl, index) },
        R.string.read_aloud_audio_download_deleted_chapters,
    )

    /**
     * 对所选章节逐章执行 [action]，完成后提示删了几章、清掉选择。
     *
     * 正在朗读这本书时让朗读侧重排队列，否则用户听完这句还在用刚删掉的分配。
     */
    private fun deleteSelectedChapters(
        action: suspend (Book, Int) -> Unit,
        doneMessageRes: Int,
    ) = viewModelScope.launch(Dispatchers.IO) {
        val book = bookState.value ?: return@launch
        val indices = uiState.value.items
            .asSequence()
            .filter { it.id in uiState.value.selectedIds }
            .filterNot { it.isVolume }
            .map { it.id }
            .toList()
        if (indices.isEmpty()) {
            showMessage(R.string.select_chapters)
            return@launch
        }
        indices.forEach { index -> action(book, index) }
        if (ReadBook.book?.bookUrl == book.bookUrl) {
            ReadAloud.refreshCastQueue(context)
        }
        showMessage(context.getString(doneMessageRes, indices.size))
        withContext(Dispatchers.Main) { clearSelection() }
    }

    fun downloadSelected() {
        val book = bookState.value ?: return
        val indices = uiState.value.selectedIds.toList()
        if (indices.isEmpty()) return
        execute {
            cacheBookChaptersUseCase.execute(book.bookUrl, indices)
        }.onSuccess { count ->
            showMessage(context.getString(R.string.start_downloading_chapters, count))
            clearSelection()
        }
    }

    fun downloadChapter(index: Int) {
        val book = bookState.value ?: return
        execute {
            cacheBookChaptersUseCase.execute(book.bookUrl, listOf(index))
        }.onSuccess {
            showMessage(R.string.start_downloading_chapter)
        }
    }

    fun downloadAll() {
        val book = bookState.value ?: return
        val targetIndices = uiState.value.items
            .filter { !it.isVolume && it.downloadState != DownloadState.SUCCESS }
            .map { it.id }

        if (targetIndices.isEmpty()) {
            showMessage(R.string.all_chapters_cached)
            return
        }

        execute {
            cacheBookChaptersUseCase.execute(book.bookUrl, targetIndices)
        }.onSuccess { count ->
            showMessage(context.getString(R.string.start_downloading_remaining_chapters, count))
        }
    }

    private fun showMessage(resId: Int) = showMessage(context.getString(resId))

    private fun showMessage(message: String) {
        _effects.tryEmit(TocEffect.ShowMessage(message))
    }

    private fun updateTitleReplaceCacheIfNeeded(
        book: Book,
        chapters: List<BookChapter>,
        replaceRules: List<ReplaceRule>,
        useReplace: Boolean,
        defaultReplaceEnabled: Boolean,
        chineseConverterType: Int,
    ) {
        val shouldUseReplace = useReplace &&
                book.getUseReplaceRule(defaultReplaceEnabled) &&
                replaceRules.isNotEmpty()
        if (!shouldUseReplace) {
            titleCacheJob?.cancel()
            titleCacheJob = null
            lastTitleCacheKey = null
            if (titleReplaceState.value != TitleReplaceState()) {
                titleReplaceState.value = TitleReplaceState()
            }
            return
        }

        val rulesFingerprint = replaceRules.fold(1) { acc, rule ->
            var hash = acc
            hash = 31 * hash + rule.id.hashCode()
            hash = 31 * hash + rule.pattern.hashCode()
            hash = 31 * hash + rule.replacement.hashCode()
            hash = 31 * hash + rule.isRegex.hashCode()
            hash = 31 * hash + rule.timeoutMillisecond.hashCode()
            hash
        }

        val key = TitleCacheKey(
            bookUrl = book.bookUrl,
            useReplace = true,
            rulesFingerprint = rulesFingerprint,
            chineseConverterType = chineseConverterType,
            chapterCount = chapters.size,
            chaptersFingerprint = chapters.fold(0L) { fingerprint, chapter ->
                fingerprint + 31L * chapter.index + chapter.title.hashCode()
            }
        )

        val currentTitleState = titleReplaceState.value
        val isJobActive = titleCacheJob?.isActive == true
        val isCurrentCacheReady =
            currentTitleState.cacheKey == key &&
                    currentTitleState.completed == chapters.size
        if (key == lastTitleCacheKey &&
            (isJobActive || currentTitleState.isRunning || isCurrentCacheReady)
        ) {
            return
        }

        TocTitleCache.get(key)?.let { cachedTitles ->
            lastTitleCacheKey = key
            titleCacheJob?.cancel()
            titleCacheJob = null
            titleReplaceState.value = TitleReplaceState(
                cacheKey = key,
                titles = cachedTitles,
                completed = chapters.size,
                total = chapters.size,
                isRunning = false
            )
            return
        }

        lastTitleCacheKey = key
        titleCacheJob?.cancel()
        titleReplaceState.value = TitleReplaceState(
            cacheKey = key,
            total = chapters.size,
            isRunning = chapters.isNotEmpty()
        )
        if (chapters.isEmpty()) {
            titleCacheJob = null
            return
        }

        titleCacheJob = viewModelScope.launch(Dispatchers.Default) {
            val newCache = HashMap<Int, String>(chapters.size)
            val workerCount = minOf(TITLE_REPLACE_WORKER_COUNT, chapters.size)
            val publishBatchSize =
                (chapters.size / MAX_TITLE_REPLACE_PROGRESS_UPDATES).coerceAtLeast(1)
            var completed = 0
            var lastPublishedCompleted = 0
            var lastPublishedAt = System.nanoTime()

            chapters.asFlow()
                .flatMapMerge(concurrency = workerCount) { chapter ->
                    flow {
                        emit(
                            chapter.index to chapter.getDisplayTitle(
                                replaceRules,
                                true,
                                chineseConverterType = chineseConverterType,
                            )
                        )
                    }
                }
                .collect { (chapterIndex, displayTitle) ->
                    newCache[chapterIndex] = displayTitle
                    completed++
                    val now = System.nanoTime()
                    val shouldPublish = completed < chapters.size &&
                            (completed - lastPublishedCompleted >= publishBatchSize ||
                                    now - lastPublishedAt >= TITLE_REPLACE_UPDATE_INTERVAL_NANOS)
                    if (shouldPublish) {
                        titleReplaceState.update { current ->
                            if (current.cacheKey != key) {
                                current
                            } else {
                                TitleReplaceState(
                                    cacheKey = key,
                                    titles = HashMap(newCache),
                                    completed = completed,
                                    total = chapters.size,
                                    isRunning = true
                                )
                            }
                        }
                        lastPublishedCompleted = completed
                        lastPublishedAt = now
                    }
                }

            titleReplaceState.update { current ->
                if (current.cacheKey != key) {
                    current
                } else {
                    TitleReplaceState(
                        cacheKey = key,
                        titles = newCache,
                        completed = chapters.size,
                        total = chapters.size,
                        isRunning = false
                    )
                }
            }
            TocTitleCache.put(key, newCache)
        }
    }

    private companion object {
        const val TITLE_REPLACE_WORKER_COUNT = 4
        const val MAX_TITLE_REPLACE_PROGRESS_UPDATES = 100
        const val TITLE_REPLACE_UPDATE_INTERVAL_NANOS = 100_000_000L
    }
}
