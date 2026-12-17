package io.legado.app.ui.config.backupConfig

import io.legado.app.R
import io.legado.app.domain.gateway.BackupRestoreGateway
import io.legado.app.domain.gateway.BackupSettingsGateway
import io.legado.app.domain.gateway.WebDavBackupGateway
import io.legado.app.domain.model.BackupIgnoreConfigSnapshot
import io.legado.app.domain.model.BackupOperationResult
import io.legado.app.domain.model.BackupRestoreProgress
import io.legado.app.domain.model.BackupRestoreStage
import io.legado.app.domain.model.RestoreMode
import io.legado.app.domain.model.RestoreOperationResult
import io.legado.app.domain.model.RestorePreview
import io.legado.app.domain.model.WebDavBackup
import io.legado.app.domain.model.settings.BackupSettings
import io.legado.app.domain.usecase.BackupRestoreUseCase
import io.legado.app.domain.usecase.WebDavBackupUseCase
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.persistentSetOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BackupConfigViewModelTest {

    private val mainDispatcher = UnconfinedTestDispatcher()
    private lateinit var settingsGateway: FakeBackupSettingsGateway
    private lateinit var restoreGateway: FakeBackupRestoreGateway
    private lateinit var webDavGateway: FakeWebDavBackupGateway

    @Before
    fun setUp() {
        Dispatchers.setMain(mainDispatcher)
        settingsGateway = FakeBackupSettingsGateway()
        restoreGateway = FakeBackupRestoreGateway()
        webDavGateway = FakeWebDavBackupGateway()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun createViewModel(): BackupConfigViewModel = BackupConfigViewModel(
        settingsGateway = settingsGateway,
        webDavBackupUseCase = WebDavBackupUseCase(webDavGateway),
        backupRestoreUseCase = BackupRestoreUseCase(restoreGateway),
    )

    @Test
    fun `progress events from superseded operationId do not hijack active loading dialog`() = runBlocking {
        val previewGate = CompletableDeferred<RestorePreview>()
        val backupGate = CompletableDeferred<BackupOperationResult>()
        restoreGateway.previewHandler = { _, opId ->
            val previewId = requireNotNull(opId)
            restoreGateway.progressFlow.emit(
                BackupRestoreProgress(
                    operationId = previewId,
                    stage = BackupRestoreStage.PREPARE,
                    current = 1,
                    total = 3,
                )
            )
            previewGate.await()
        }
        restoreGateway.backupHandler = { _, _, _ ->
            backupGate.await()
        }

        val viewModel = createViewModel()
        viewModel.onIntent(BackupConfigIntent.RequestLocalRestore(RestoreMode.USE_BACKUP))
        viewModel.onIntent(BackupConfigIntent.RestoreLocal("file:///tmp/backup.zip"))

        waitUntil { (viewModel.uiState.value.activeDialog as? BackupConfigDialog.Loading)?.progress != null }
        val firstOpId = (viewModel.uiState.value.activeDialog as BackupConfigDialog.Loading).operationId
        assertNotNull(firstOpId)

        viewModel.onIntent(BackupConfigIntent.CancelActiveOperation)
        assertNull(viewModel.uiState.value.activeDialog)

        viewModel.onIntent(BackupConfigIntent.PerformBackup("content://tree/backup", "local"))
        waitUntil { viewModel.uiState.value.activeDialog is BackupConfigDialog.Loading }
        val secondLoading = viewModel.uiState.value.activeDialog as BackupConfigDialog.Loading
        val secondOpId = requireNotNull(secondLoading.operationId)
        assertTrue(firstOpId != secondOpId)

        // Emit a late progress event belonging to the cancelled first operation.
        restoreGateway.progressFlow.emit(
            BackupRestoreProgress(
                operationId = firstOpId!!,
                stage = BackupRestoreStage.READ_BACKUP,
                current = 2,
                total = 3,
            )
        )
        val afterStale = viewModel.uiState.value.activeDialog as BackupConfigDialog.Loading
        assertEquals(secondOpId, afterStale.operationId)
        assertNull(afterStale.progress)

        // Emit progress for the active second operation and confirm it updates.
        restoreGateway.progressFlow.emit(
            BackupRestoreProgress(
                operationId = secondOpId,
                stage = BackupRestoreStage.EXPORT_DATABASE,
                current = 2,
                total = 6,
            )
        )
        waitUntil {
            (viewModel.uiState.value.activeDialog as? BackupConfigDialog.Loading)?.progress?.stage ==
                BackupRestoreStage.EXPORT_DATABASE
        }

        previewGate.complete(RestorePreview(legacyFormat = false))
        backupGate.complete(BackupOperationResult(success = true))
        waitUntil { viewModel.uiState.value.activeDialog is BackupConfigDialog.BackupResult }
    }

    @Test
    fun `batchRestoreMode stays synchronized across selectAll, toggle, clear, and SetRestoreMode`() = runBlocking {
        restoreGateway.previewHandler = { _, _ ->
            RestorePreview(
                legacyFormat = false,
                categories = persistentMapOf(
                    "bookshelf" to 3,
                    "bookSource" to 5,
                    "bookmark" to 0,
                ),
                emptyCategories = persistentSetOf("bookmark"),
            )
        }
        val viewModel = createViewModel()
        viewModel.onIntent(BackupConfigIntent.RequestLocalRestore(RestoreMode.BY_CATEGORY))
        viewModel.onIntent(BackupConfigIntent.RestoreLocal("file:///tmp/test.zip"))
        waitUntil { viewModel.uiState.value.showRestorePreview }

        // Initially all categories are KEEP_APPLICATION.
        assertEquals(RestoreMode.KEEP_APPLICATION, viewModel.uiState.value.restorePreview?.batchRestoreMode)

        // Set batch mode to USE_BACKUP while default selection is non-empty (bookshelf, bookSource).
        viewModel.onIntent(BackupConfigIntent.SetAllRestoreCategoryModes(RestoreMode.USE_BACKUP))
        assertEquals(RestoreMode.USE_BACKUP, viewModel.uiState.value.restorePreview?.batchRestoreMode)

        // Clear all leaves selection empty -> batchRestoreMode evaluates all visible categories (currently USE_BACKUP).
        viewModel.onIntent(BackupConfigIntent.ClearRestoreCategories)
        assertEquals(RestoreMode.USE_BACKUP, viewModel.uiState.value.restorePreview?.batchRestoreMode)
        viewModel.onIntent(BackupConfigIntent.SelectAllRestoreCategories)
        assertEquals(RestoreMode.USE_BACKUP, viewModel.uiState.value.restorePreview?.batchRestoreMode)
        viewModel.onIntent(BackupConfigIntent.SetRestoreMode(RestoreMode.CLEAR_THEN_RESTORE))
        assertEquals(RestoreMode.CLEAR_THEN_RESTORE, viewModel.uiState.value.restorePreview?.mode)
        viewModel.onIntent(BackupConfigIntent.SetRestoreMode(RestoreMode.BY_CATEGORY))

        // Select a single category and switch it to KEEP_APPLICATION;
        // selecting the other category makes selected modes mixed -> batchRestoreMode must clear to null.
        viewModel.onIntent(BackupConfigIntent.ClearRestoreCategories)
        viewModel.onIntent(BackupConfigIntent.ToggleRestoreCategory("bookshelf", true))
        viewModel.onIntent(
            BackupConfigIntent.SetRestoreCategoryMode("bookshelf", RestoreMode.KEEP_APPLICATION)
        )
        assertEquals(RestoreMode.KEEP_APPLICATION, viewModel.uiState.value.restorePreview?.batchRestoreMode)

        viewModel.onIntent(BackupConfigIntent.ToggleRestoreCategory("bookSource", true))
        assertNull(viewModel.uiState.value.restorePreview?.batchRestoreMode)

        // Setting all back to USE_BACKUP restores batchRestoreMode = USE_BACKUP.
        viewModel.onIntent(BackupConfigIntent.SetAllRestoreCategoryModes(RestoreMode.USE_BACKUP))
        assertEquals(RestoreMode.USE_BACKUP, viewModel.uiState.value.restorePreview?.batchRestoreMode)
    }

    @Test
    fun `saveWebDavAuth guards concurrent double taps and emits effect`() = runBlocking {
        val testGate = CompletableDeferred<Boolean>()
        webDavGateway.testHandler = { testGate.await() }

        val viewModel = createViewModel()
        val collectedEffects = mutableListOf<BackupConfigEffect>()
        val collectJob = launch(start = CoroutineStart.UNDISPATCHED) {
            viewModel.effects.collect { collectedEffects += it }
        }
        try {
            viewModel.onIntent(BackupConfigIntent.OpenWebDavAuth)
            viewModel.onIntent(BackupConfigIntent.EditWebDavAccount("user"))
            viewModel.onIntent(BackupConfigIntent.EditWebDavPassword("pass"))

            viewModel.onIntent(BackupConfigIntent.SaveWebDavAuth)
            viewModel.onIntent(BackupConfigIntent.SaveWebDavAuth)

            waitUntil {
                viewModel.uiState.value.activeDialog is BackupConfigDialog.Loading &&
                    webDavGateway.testCalls.get() == 1
            }
            assertEquals(1, webDavGateway.testCalls.get())

            testGate.complete(true)
            waitUntil { viewModel.uiState.value.activeDialog == null }
            waitUntil { collectedEffects.isNotEmpty() }

            assertEquals("user", settingsGateway.currentSettings.webDavAccount)
            assertEquals("pass", settingsGateway.currentSettings.webDavPassword)
            val effect = collectedEffects.single() as BackupConfigEffect.ShowMessage
            assertEquals(BackupConfigMessageSeverity.SUCCESS, effect.severity)
        } finally {
            collectJob.cancel()
        }
    }

    @Test
    fun `importOldData catches failure and emits error ShowMessage without crashing`() = runBlocking {
        restoreGateway.importOldDataHandler = { throw IllegalArgumentException("invalid tree uri") }
        val viewModel = createViewModel()
        val collectedEffects = mutableListOf<BackupConfigEffect>()
        val collectJob = launch(start = CoroutineStart.UNDISPATCHED) {
            viewModel.effects.collect { collectedEffects += it }
        }
        try {
            viewModel.onIntent(BackupConfigIntent.ImportOldData("content://invalid/tree"))
            waitUntil { collectedEffects.isNotEmpty() }

            val effect = collectedEffects.single() as BackupConfigEffect.ShowMessage
            assertEquals(R.string.restore_fail, effect.messageRes)
            assertEquals(BackupConfigMessageSeverity.ERROR, effect.severity)
        } finally {
            collectJob.cancel()
        }
    }

    @Test
    fun `effects emitted before collector subscribes are delivered in order once subscribed`() = runBlocking {
        val viewModel = createViewModel()

        viewModel.onIntent(BackupConfigIntent.BackupDirectorySelectionCancelled)
        viewModel.onIntent(BackupConfigIntent.RestoreFileSelectionCancelled)

        val collectedEffects = mutableListOf<BackupConfigEffect>()
        val collectJob = launch(start = CoroutineStart.UNDISPATCHED) {
            viewModel.effects.collect { collectedEffects += it }
        }
        try {
            waitUntil { collectedEffects.size == 2 }
            assertEquals(
                listOf(
                    BackupConfigEffect.BackupDirectorySelectionCancelled,
                    BackupConfigEffect.RestoreFileSelectionCancelled,
                ),
                collectedEffects,
            )
        } finally {
            collectJob.cancel()
        }
    }

    @Test
    fun `invalid categories cannot be selected by default, selectAll, or manual toggle`() = runBlocking {
        restoreGateway.previewHandler = { _, _ ->
            RestorePreview(
                legacyFormat = false,
                categories = persistentMapOf(
                    "bookshelf" to 0,
                    "bookSource" to 4,
                    "bookmark" to 0,
                ),
                missingCategories = persistentSetOf("bookmark"),
                invalidCategories = persistentSetOf("bookshelf"),
            )
        }

        val viewModel = createViewModel()
        viewModel.onIntent(BackupConfigIntent.RequestLocalRestore(RestoreMode.CLEAR_THEN_RESTORE))
        viewModel.onIntent(BackupConfigIntent.RestoreLocal("file:///tmp/broken.zip"))
        waitUntil { viewModel.uiState.value.showRestorePreview }

        assertEquals(setOf("bookSource"), viewModel.uiState.value.restorePreview?.selectedCategories)

        viewModel.onIntent(BackupConfigIntent.SelectAllRestoreCategories)
        assertEquals(setOf("bookSource"), viewModel.uiState.value.restorePreview?.selectedCategories)

        viewModel.onIntent(BackupConfigIntent.ToggleRestoreCategory("bookshelf", true))
        viewModel.onIntent(BackupConfigIntent.ToggleRestoreCategory("bookmark", true))
        assertEquals(setOf("bookSource"), viewModel.uiState.value.restorePreview?.selectedCategories)
    }

    private suspend fun waitUntil(predicate: () -> Boolean) {
        withTimeout(3_000) {
            while (!predicate()) {
                kotlinx.coroutines.delay(10)
            }
        }
    }

    private class FakeBackupSettingsGateway : BackupSettingsGateway {
        private val state = MutableStateFlow(BackupSettings())
        override val currentSettings: BackupSettings get() = state.value
        override val settings: Flow<BackupSettings> = state
        override suspend fun update(transform: (BackupSettings) -> BackupSettings) {
            state.value = transform(state.value)
        }
    }

    private class FakeBackupRestoreGateway : BackupRestoreGateway {
        val progressFlow = MutableSharedFlow<BackupRestoreProgress>(extraBufferCapacity = 32)
        override val progressEvents: Flow<BackupRestoreProgress> = progressFlow
        var previewHandler: (suspend (String, String?) -> RestorePreview)? = null
        var backupHandler: (suspend (String?, String, String?) -> BackupOperationResult)? = null
        var importOldDataHandler: (suspend (String) -> Unit)? = null

        override suspend fun loadIgnoreConfig(): BackupIgnoreConfigSnapshot = BackupIgnoreConfigSnapshot()
        override suspend fun saveRestoreIgnoreConfig(configIgnored: Map<String, Boolean>, dbIgnored: Map<String, Boolean>) = Unit
        override suspend fun saveBackupIgnoreConfig(configIgnored: Map<String, Boolean>, dbIgnored: Map<String, Boolean>) = Unit

        override suspend fun backup(path: String?, mode: String, operationId: String?): BackupOperationResult =
            backupHandler?.invoke(path, mode, operationId) ?: BackupOperationResult(success = true)

        override suspend fun restoreLocal(uri: String): RestoreOperationResult = RestoreOperationResult(success = true)

        override suspend fun restoreLocal(
            uri: String,
            mode: RestoreMode,
            selectedCategories: Set<String>,
            categoryModes: Map<String, RestoreMode>,
            operationId: String?,
        ): RestoreOperationResult = RestoreOperationResult(success = true)

        override suspend fun previewLocal(uri: String, operationId: String?): RestorePreview =
            previewHandler?.invoke(uri, operationId) ?: RestorePreview(legacyFormat = false)

        override suspend fun importOldData(uri: String) {
            importOldDataHandler?.invoke(uri)
        }
    }

    private class FakeWebDavBackupGateway : WebDavBackupGateway {
        override val isJianGuoYun: Boolean = false
        val testCalls = AtomicInteger(0)
        var testHandler: (suspend () -> Boolean)? = null

        override suspend fun syncConfig() = Unit
        override suspend fun test(): Boolean {
            testCalls.incrementAndGet()
            return testHandler?.invoke() ?: true
        }
        override suspend fun backup(operationId: String?): BackupOperationResult = BackupOperationResult(success = true)
        override suspend fun getBackupNames(): List<String> = emptyList()
        override suspend fun getLatestBackup(): WebDavBackup? = null
        override suspend fun restore(name: String): RestoreOperationResult = RestoreOperationResult(success = true)
        override suspend fun restore(
            name: String,
            mode: RestoreMode,
            selectedCategories: Set<String>,
            categoryModes: Map<String, RestoreMode>,
            operationId: String?,
        ): RestoreOperationResult = RestoreOperationResult(success = true)
        override suspend fun preview(name: String, operationId: String?): RestorePreview =
            RestorePreview(legacyFormat = false)
    }
}
