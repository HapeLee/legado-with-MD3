package io.legado.app.ui.book.search

import androidx.compose.runtime.Stable
import io.legado.app.data.entities.BookSourcePart
import io.legado.app.data.entities.SearchBook
import io.legado.app.data.entities.SearchKeyword
import io.legado.app.domain.model.BookShelfState
import io.legado.app.domain.model.BookshelfConflict
import io.legado.app.domain.model.ConflictBookSummary
import io.legado.app.domain.model.ContentQualityStage
import io.legado.app.domain.model.MatchMode
import io.legado.app.domain.usecase.ChangeSourceMigrationOptions
import io.legado.app.ui.main.bookshelf.BookShelfItem
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.ImmutableMap
import kotlinx.collections.immutable.ImmutableSet
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.persistentSetOf

@Stable
data class SearchResultItemUi(
    val book: SearchBook,
    val shelfState: BookShelfState = BookShelfState.NOT_IN_SHELF,
)

@Stable
data class ContentQualityResultUi(
    val sourceName: String,
    val sampledChapterCount: Int,
    val matchedChapterCount: Int,
    val keywordHits: Int,
    val excluded: Boolean,
    val errorMessage: String? = null,
)

@Stable
data class ContentQualityUiState(
    val showSheet: Boolean = false,
    val chapterSpec: String = "1,3,5",
    val keywords: String = "主角",
    val skipHeadChars: String = "300",
    val isRunning: Boolean = false,
    val stage: ContentQualityStage? = null,
    val processedBooks: Int = 0,
    val totalBooks: Int = 0,
    val currentBookName: String = "",
    val results: ImmutableMap<String, ContentQualityResultUi> = persistentMapOf(),
)

@Stable
data class SearchUiState(
    val query: String = "",
    val committedQuery: String = "",
    val results: ImmutableList<SearchResultItemUi> = persistentListOf(),
    val history: ImmutableList<SearchKeyword> = persistentListOf(),
    val bookshelfHints: ImmutableList<BookShelfItem> = persistentListOf(),
    val enabledGroups: ImmutableList<String> = persistentListOf(),
    val enabledSources: ImmutableList<BookSourcePart> = persistentListOf(),
    val scopeDisplay: String = "",
    val scopeDisplayNames: ImmutableList<String> = persistentListOf(),
    val selectedScopeSourceUrls: ImmutableSet<String> = persistentSetOf(),
    val isAllScope: Boolean = true,
    val isSourceScope: Boolean = false,
    val matchMode: MatchMode = MatchMode.DEFAULT,
    val isSearching: Boolean = false,
    val isManualStop: Boolean = false,
    val hasMore: Boolean = true,
    val processedSources: Int = 0,
    val totalSources: Int = 0,
    /** 本轮失败的书源数量与「源名：错误摘要」名单，供结果页底栏查看。 */
    val failedSources: Int = 0,
    val failedSourceNames: ImmutableList<String> = persistentListOf(),
    val showFailedSourcesDialog: Boolean = false,
    val selectedSourceTypes: ImmutableSet<Int> = persistentSetOf(),
    val showScopeSheet: Boolean = false,
    val showSettingsSheet: Boolean = false,
    val showClearHistoryDialog: Boolean = false,
    val showSuggestions: Boolean = true,
    val emptyScopeAction: SearchEmptyScopeAction? = null,
    val savedScrollIndex: Int = 0,
    val savedScrollOffset: Int = 0,
    val expandedSourceUrl: String? = null,
    val expandedSourceName: String? = null,
    val expandedSourceBooks: ImmutableList<SearchBook> = persistentListOf(),
    val expandedSourceLoading: Boolean = false,
    val expandedSourceEnd: Boolean = false,
    val expandedSourceError: String? = null,
    val expandedSourcePage: Int = 1,
    val showExpandedSource: Boolean = false,
    val layoutMode: Int = 0,
    val expandedSourceSavedScrollIndex: Int = 0,
    val expandedSourceSavedScrollOffset: Int = 0,
    val contentQuality: ContentQualityUiState = ContentQualityUiState(),
    val bookshelfConflict: BookshelfConflict? = null,
    val isResolvingBookshelfConflict: Boolean = false,
)

data class SearchEmptyScopeAction(
    val scopeDisplay: String,
    val wasMatchMode: MatchMode,
)

sealed interface SearchIntent {
    data class Initialize(val key: String?, val scopeRaw: String?) : SearchIntent
    data class UpdateQuery(val query: String, val showSuggestions: Boolean = true) : SearchIntent
    data object SubmitSearch : SearchIntent
    data object LoadMore : SearchIntent
    data object StopSearch : SearchIntent
    data object ClearSearchResults : SearchIntent
    data object PauseEngine : SearchIntent
    data object ResumeEngine : SearchIntent
    data class UseHistoryKeyword(val keyword: String) : SearchIntent
    data class OpenSearchBook(val book: SearchBook, val sharedCoverKey: String?) : SearchIntent
    data class AddToShelf(val book: SearchBook) : SearchIntent
    data class OpenBookshelfBook(val book: BookShelfItem) : SearchIntent
    data class ExpandSource(val sourceUrl: String, val sourceName: String) : SearchIntent
    data object DismissExpandedSource : SearchIntent
    data object LoadMoreExpandedSource : SearchIntent
    data class OpenExpandedSourceBook(val book: SearchBook, val sharedCoverKey: String?) :
        SearchIntent
    data class DeleteHistory(val item: SearchKeyword) : SearchIntent
    data class SetClearHistoryDialogVisible(val visible: Boolean) : SearchIntent

    /** 结果页底栏的「N 个书源失败」点开后的名单弹层。 */
    data class SetFailedSourcesDialogVisible(val visible: Boolean) : SearchIntent
    data object ConfirmClearHistory : SearchIntent
    data class SetScopeSheetVisible(val visible: Boolean) : SearchIntent
    data class SetSettingsSheetVisible(val visible: Boolean) : SearchIntent
    data object OpenContentQuality : SearchIntent
    data object CloseContentQuality : SearchIntent
    data class UpdateContentQualityChapterSpec(val value: String) : SearchIntent
    data class UpdateContentQualityKeywords(val value: String) : SearchIntent
    data class UpdateContentQualitySkipHeadChars(val value: String) : SearchIntent
    data object StartContentQuality : SearchIntent
    data class SetLayoutMode(val mode: Int) : SearchIntent
    data class ToggleSourceType(val type: Int) : SearchIntent
    data object ClearAllSourceTypes : SearchIntent
    data object SelectAllScope : SearchIntent
    data class ApplyScopeSelection(
        val groupNames: List<String>,
        val sources: List<BookSourcePart>,
        val isSourceScope: Boolean,
    ) : SearchIntent
    data class ToggleScopeGroup(val groupName: String) : SearchIntent
    data class ToggleScopeSource(val source: BookSourcePart) : SearchIntent
    data class RemoveScopeItem(val scopeName: String) : SearchIntent
    data class SetMatchMode(val mode: MatchMode) : SearchIntent
    data object ConfirmEmptyScopeAction : SearchIntent
    data object DismissEmptyScopeAction : SearchIntent
    data object OpenSourceManage : SearchIntent
    data class SaveScrollState(val index: Int, val offset: Int) : SearchIntent
    data class SaveExpandedSourceScrollState(val index: Int, val offset: Int) : SearchIntent
    data object DismissBookshelfConflict : SearchIntent
    data class OpenBookshelfConflictBook(val summary: ConflictBookSummary) : SearchIntent
    data class CoexistWithBookshelfConflict(
        val existingBookUrl: String,
        val options: ChangeSourceMigrationOptions,
    ) : SearchIntent

    data class MigrateBookshelfConflict(
        val existingBookUrl: String,
        val options: ChangeSourceMigrationOptions,
    ) : SearchIntent
}

sealed interface SearchEffect {
    data class OpenBookInfo(
        val name: String,
        val author: String,
        val bookUrl: String,
        val origin: String? = null,
        val coverPath: String? = null,
        val sharedCoverKey: String?,
    ) : SearchEffect

    data object OpenSourceManage : SearchEffect

    data class ShowMessage(val message: String) : SearchEffect
}
