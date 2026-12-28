package io.legado.app.ui.book.search

import android.app.Application
import androidx.lifecycle.ViewModelStore
import io.legado.app.data.entities.BookSourcePart
import io.legado.app.data.repository.BookRepository
import io.legado.app.data.repository.BookSourceRepository
import io.legado.app.data.repository.DownloadCacheSettingsRepository
import io.legado.app.data.repository.ExploreRepositoryImpl
import io.legado.app.data.repository.OtherSettingsRepository
import io.legado.app.data.repository.ReadRecordRepository
import io.legado.app.data.repository.ReadSettingsRepository
import io.legado.app.data.repository.SearchRepositoryImpl
import io.legado.app.data.repository.SettingsRepository
import io.legado.app.domain.gateway.BookSearchGateway
import io.legado.app.domain.model.BookSearchScope
import io.legado.app.domain.model.MatchMode
import io.legado.app.domain.usecase.AddToBookshelfUseCase
import io.legado.app.domain.usecase.BookSearchRequest
import io.legado.app.domain.usecase.BookSearchSessionManager
import io.legado.app.domain.usecase.ChangeBookSourceUseCase
import io.legado.app.domain.usecase.CheckBookContentQualityUseCase
import io.legado.app.domain.usecase.ExploreBooksUseCase
import io.legado.app.domain.usecase.FindBookshelfConflictUseCase
import io.legado.app.domain.usecase.GetChapterContentUseCase
import io.legado.app.domain.usecase.ResolveBookShelfStateUseCase
import io.legado.app.domain.usecase.ResolveBookshelfConflictUseCase
import io.legado.app.domain.usecase.SearchBooksUseCase
import io.legado.app.help.config.AppConfigStore
import io.legado.app.support.InMemoryAppDatabaseFixture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import splitties.init.injectAsAppCtx

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class SearchViewModelTest {
    @Test
    fun recreatedViewModelUsesSessionFiltersAndOnlyDeliversNewErrors() = runBlocking {
        val app = RuntimeEnvironment.getApplication().also { it.injectAsAppCtx(); AppConfigStore.init(it) }
        val main = StandardTestDispatcher()
        val store = ViewModelStore()
        Dispatchers.setMain(main)
        try {
            InMemoryAppDatabaseFixture(app).use { fixture ->
                val db = fixture.database
                val repository = SearchRepositoryImpl(db)
                val settings = SettingsRepository()
                val books = BookRepository(db.bookDao, db.bookChapterDao, db)
                val visible = MutableStateFlow(false)
                val gateway = object : BookSearchGateway by repository {
                    override suspend fun getBookSourceParts(scope: BookSearchScope): List<BookSourcePart> =
                        error("source unavailable")
                }
                val manager = BookSearchSessionManager(
                    SearchBooksUseCase(gateway), visible, CoroutineScope(SupervisorJob() + Dispatchers.Default),
                )
                fun model(key: String) = SearchViewModel(
                    repository, ResolveBookShelfStateUseCase(), manager,
                    ExploreBooksUseCase(ExploreRepositoryImpl(db)),
                    AddToBookshelfUseCase(books, FindBookshelfConflictUseCase(books)),
                    ResolveBookshelfConflictUseCase(
                        books, BookSourceRepository(db.bookSourceDao),
                        ChangeBookSourceUseCase(
                            db, db.bookDao, db.bookChapterDao, OtherSettingsRepository(),
                            ReadSettingsRepository(settings), ReadRecordRepository(db.readRecordDao, db, settings),
                        ),
                    ),
                    CheckBookContentQualityUseCase(GetChapterContentUseCase(db.bookSourceDao, db.bookChapterDao)),
                    settings, DownloadCacheSettingsRepository(),
                ).also { store.put(key, it) }

                try {
                    val request = BookSearchRequest(
                        "book", 1, BookSearchScope(BookSearchScope.encodeSource("Source", "url")),
                        MatchMode.EXACT, 3, setOf(1, 2),
                    )
                    manager.start(request)
                    val id = manager.state.value.sessionId
                    model("old")
                    main.scheduler.runCurrent()
                    store.clear()
                    val restored = model("restored")
                    restored.onIntent(SearchIntent.Initialize(null, null))
                    main.scheduler.runCurrent()
                    val state = restored.uiState.value
                    assertEquals(request.keyword, state.committedQuery)
                    assertEquals(request.matchMode, state.matchMode)
                    assertEquals(request.types, state.selectedSourceTypes)
                    assertEquals(setOf("url"), state.selectedScopeSourceUrls)
                    assertEquals("Source", state.scopeDisplay)
                    assertTrue(state.isPaused)
                    restored.onIntent(SearchIntent.SubmitSearch)
                    assertEquals(id, manager.state.value.sessionId)

                    visible.value = true
                    withTimeout(5000) { manager.state.first { it.errorMessage != null } }
                    val observer = model("observer")
                    val effects = mutableListOf<SearchEffect>()
                    val collector = launch(start = CoroutineStart.UNDISPATCHED) {
                        observer.effects.collect { effects.add(it) }
                    }
                    try {
                        main.scheduler.runCurrent()
                        assertTrue(observer.uiState.value.searchFailed)
                        assertTrue(effects.isEmpty())
                        manager.start(request)
                        withTimeout(5000) { manager.state.first { it.errorMessage != null } }
                        main.scheduler.runCurrent()
                        kotlinx.coroutines.yield()
                        assertEquals(listOf(SearchEffect.ShowMessage("source unavailable")), effects)
                        restored.onIntent(SearchIntent.ClearSearchResults)
                        main.scheduler.runCurrent()
                        assertEquals("", observer.uiState.value.committedQuery)
                        assertTrue(observer.uiState.value.showSuggestions)
                        assertFalse(observer.uiState.value.searchFailed)
                    } finally {
                        collector.cancel()
                    }
                } finally {
                    store.clear()
                    manager.close()
                    main.scheduler.runCurrent()
                }
            }
        } finally {
            Dispatchers.resetMain()
        }
    }
}
