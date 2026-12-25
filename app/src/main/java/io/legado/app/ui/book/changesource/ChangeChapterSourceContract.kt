package io.legado.app.ui.book.changesource

import androidx.compose.runtime.Immutable
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookSourcePart
import io.legado.app.data.entities.SearchBook
import io.legado.app.domain.model.ChapterMatchMode
import io.legado.app.domain.model.ChangeSourceSortMode
import io.legado.app.ui.book.search.ScopeSelection
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf

@Immutable
data class ChangeChapterSourceUiState(
    val searchQuery: String = "",
    val isSearching: Boolean = false,
    val isPaused: Boolean = false,
    val isCancelled: Boolean = false,
    val chapterMatchMode: ChapterMatchMode = ChapterMatchMode.PROGRESS,
    val sortMode: ChangeSourceSortMode = ChangeSourceSortMode.DEFAULT,
    val searchProgress: Pair<Int, String> = 0 to "",
    val totalSourceCount: Int = 0,
    val searchResults: ImmutableList<ChangeSourceRow> = persistentListOf(),
    val selectedBookKey: String = "",
    // Options
    val checkAuthor: Boolean = false,
    val loadInfo: Boolean = false,
    val loadToc: Boolean = false,
    val loadWordCount: Boolean = false,
    // TOC view
    val showToc: Boolean = false,
    val selectedSourceName: String = "",
    val tocItems: ImmutableList<BookChapter> = persistentListOf(),
    val isLoadingToc: Boolean = false,
    val currentTocIndex: Int = -1,
    // Scope filter
    val scopeState: ScopeUiState = ScopeUiState(
        isAll = true,
        isSource = false,
        displayNames = emptyList(),
        sourceUrls = emptyList()
    ),
    val enabledGroups: ImmutableList<String> = persistentListOf(),
    val enabledSources: ImmutableList<BookSourcePart> = persistentListOf(),
)

@Immutable
data class ScopeUiState(
    val isAll: Boolean,
    val isSource: Boolean,
    val displayNames: List<String>,
    val sourceUrls: List<String>
)

sealed interface ChangeChapterSourceIntent {
    // Search
    data class UpdateQuery(val query: String) : ChangeChapterSourceIntent
    data object StartStopSearch : ChangeChapterSourceIntent
    data object Refresh : ChangeChapterSourceIntent
    data object PauseSearch : ChangeChapterSourceIntent
    data object ResumeSearch : ChangeChapterSourceIntent
    data object CancelSearch : ChangeChapterSourceIntent

    // Source selection
    data class SelectSource(val searchBook: SearchBook) : ChangeChapterSourceIntent
    data object BackFromToc : ChangeChapterSourceIntent

    // Chapter selection
    data class SelectChapter(val chapter: BookChapter) : ChangeChapterSourceIntent

    // Options menu
    data class SetCheckAuthor(val enabled: Boolean) : ChangeChapterSourceIntent
    data class SetLoadInfo(val enabled: Boolean) : ChangeChapterSourceIntent
    data class SetLoadToc(val enabled: Boolean) : ChangeChapterSourceIntent
    data class SetLoadWordCount(val enabled: Boolean) : ChangeChapterSourceIntent
    data class SetChapterMatchMode(val mode: ChapterMatchMode) : ChangeChapterSourceIntent
    data class SetSortMode(val mode: ChangeSourceSortMode) : ChangeChapterSourceIntent

    // Source actions
    data class TopSource(val searchBook: SearchBook) : ChangeChapterSourceIntent
    data class BottomSource(val searchBook: SearchBook) : ChangeChapterSourceIntent
    data class DisableSource(val searchBook: SearchBook) : ChangeChapterSourceIntent
    data class DeleteSource(val searchBook: SearchBook) : ChangeChapterSourceIntent

    // Scope filter
    data object ShowFilterSheet : ChangeChapterSourceIntent
    data object DismissFilterSheet : ChangeChapterSourceIntent
    data object SelectAllScope : ChangeChapterSourceIntent
    data class ToggleScopeGroup(val groupName: String) : ChangeChapterSourceIntent
    data class ToggleScopeSource(val source: BookSourcePart) : ChangeChapterSourceIntent
    data class ApplyScope(val selection: ScopeSelection) : ChangeChapterSourceIntent
}

/** 面板打开时的目标章；与候选源目录中的章节地址、阅读器之后翻到的位置无关。 */
@Immutable
data class ChapterSourceTarget(
    val bookUrl: String,
    val chapterIndex: Int,
    val chapterTitle: String,
    val chapterUrl: String,
    val defaultOrigin: String,
)

sealed interface ChangeChapterSourceEffect {
    data class RestoreDefault(val target: ChapterSourceTarget) : ChangeChapterSourceEffect
    data class ReplaceContent(
        val target: ChapterSourceTarget,
        val content: String,
        val origin: String,
        val originName: String,
        val themeFingerprint: String?,
    ) : ChangeChapterSourceEffect
    data class ShowToastResource(@androidx.annotation.StringRes val messageRes: Int) : ChangeChapterSourceEffect
    data class ShowToast(val message: String) : ChangeChapterSourceEffect
}
