package io.legado.app.domain.usecase

import android.app.Application
import androidx.room.Room
import io.legado.app.data.AppDatabase
import io.legado.app.data.entities.AiArtifact
import io.legado.app.data.entities.AiModelProfile
import io.legado.app.data.entities.AiProviderProfile
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.repository.AiArtifactRepository
import io.legado.app.data.repository.AiProfileRepository
import io.legado.app.domain.gateway.AiStreamEvent
import io.legado.app.domain.gateway.AiTextGateway
import io.legado.app.domain.gateway.AiToolGateway
import io.legado.app.domain.model.AiGenerateRequest
import io.legado.app.domain.model.AiMessageRole
import io.legado.app.domain.model.AiProtocol
import io.legado.app.domain.model.AiProviderConfig
import io.legado.app.domain.model.AiTaskType
import io.legado.app.domain.model.AiToolCall
import io.legado.app.domain.model.AiToolDefinition
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class GenerateReaderAiInsightUseCaseTest {

    private lateinit var database: AppDatabase
    private lateinit var profiles: AiProfileRepository
    private lateinit var artifacts: AiArtifactRepository
    private lateinit var taskManager: AiTaskManager
    private val capturedRequests = mutableListOf<AiGenerateRequest>()
    private var nextResponse = "Insight Result 1"
    private lateinit var useCase: GenerateReaderAiInsightUseCase

    private val book = Book(bookUrl = "https://example.com/book", name = "测试小说")
    private val chapter = BookChapter(
        url = "https://example.com/book/ch2",
        title = "第二章 风起",
        bookUrl = book.bookUrl,
        index = 1,
    )

    @Before
    fun setUp() = runBlocking {
        database = Room.inMemoryDatabaseBuilder(
            RuntimeEnvironment.getApplication(),
            AppDatabase::class.java,
        ).build()
        val dao = database.aiProfileDao
        dao.insertProvider(
            AiProviderProfile("provider", "Provider", AiProtocol.OPENAI_CHAT_COMPLETIONS, "https://example.com"),
        )
        dao.insertModel(AiModelProfile("model-1", "provider", "Model 1", "gpt-4.1-mini"))
        profiles = AiProfileRepository(dao)
        artifacts = AiArtifactRepository(database.aiArtifactDao)
        taskManager = AiTaskManager(artifacts)

        val textGateway = object : AiTextGateway {
            override suspend fun generate(request: AiGenerateRequest) = error("Unexpected")

            override fun generateStream(request: AiGenerateRequest): Flow<AiStreamEvent> {
                capturedRequests += request
                return flowOf(AiStreamEvent.Content(nextResponse))
            }

            override suspend fun fetchModels(provider: AiProviderConfig) = error("Unexpected")
        }
        val toolGateway = object : AiToolGateway {
            override fun availableTools() = emptyList<AiToolDefinition>()
            override fun requiresConfirmation(toolName: String) = false
            override suspend fun execute(call: AiToolCall) = error("Unexpected tool call")
        }
        useCase = GenerateReaderAiInsightUseCase(
            aiProfileGateway = profiles,
            aiToolAwareGenerationUseCase = AiToolAwareGenerationUseCase(textGateway, toolGateway),
            aiArtifactGateway = artifacts,
            aiTaskManager = taskManager,
        )
    }

    @After
    fun tearDown() = database.close()

    @Test
    fun `falls back to default model with built-in prompt when task preset is not customized`() = runBlocking {
        profiles.setDefaultModel("model-1")

        val taskId = useCase.start(
            book = book,
            bookChapter = chapter,
            kind = ReaderAiInsightKind.ChapterForeshadowing,
            userContent = "当前章节正文内容",
            defaultPrompt = "内置伏笔解析提示词",
        )
        val finished = taskManager.observeTask(taskId)
            .filterNotNull()
            .first { it.status == AiArtifact.STATUS_SUCCESS || it.status == AiArtifact.STATUS_FAILED }

        assertEquals(AiArtifact.STATUS_SUCCESS, finished.status)
        assertEquals("Insight Result 1", finished.output)
        assertEquals(1, capturedRequests.size)
        val systemMsg = capturedRequests.single().messages.first { it.role == AiMessageRole.SYSTEM }
        assertEquals("内置伏笔解析提示词", systemMsg.content)
    }

    @Test
    fun `uses customized prompt saved in prompt settings`() = runBlocking {
        profiles.setDefaultModel("model-1")
        profiles.saveTaskPreset(
            taskType = AiTaskType.RECAP_PREVIOUS_CHAPTERS,
            promptTemplate = "用户自定义前情回顾提示词",
            temperature = 0.5f,
            maxOutputTokens = 0,
        )

        val taskId = useCase.start(
            book = book,
            bookChapter = chapter,
            kind = ReaderAiInsightKind.RecapPreviousChapters,
            userContent = "前情章节资料",
            defaultPrompt = "内置前情回顾提示词",
        )
        val finished = taskManager.observeTask(taskId)
            .filterNotNull()
            .first { it.status == AiArtifact.STATUS_SUCCESS || it.status == AiArtifact.STATUS_FAILED }

        assertEquals(AiArtifact.STATUS_SUCCESS, finished.status)
        val systemMsg = capturedRequests.single().messages.first { it.role == AiMessageRole.SYSTEM }
        assertEquals("用户自定义前情回顾提示词", systemMsg.content)
    }

    @Test
    fun `reuses cache by default and bypasses cache when forceRegenerate is true`() = runBlocking {
        profiles.setDefaultModel("model-1")

        val firstId = useCase.start(
            book = book,
            bookChapter = chapter,
            kind = ReaderAiInsightKind.ChapterCharacters,
            userContent = "出场人物测试正文",
            defaultPrompt = "内置人物提示词",
        )
        val firstDone = taskManager.observeTask(firstId)
            .filterNotNull()
            .first { it.status == AiArtifact.STATUS_SUCCESS || it.status == AiArtifact.STATUS_FAILED }
        assertEquals("Insight Result 1", firstDone.output)
        assertEquals(1, capturedRequests.size)

        nextResponse = "Insight Result 2"
        val cachedId = useCase.start(
            book = book,
            bookChapter = chapter,
            kind = ReaderAiInsightKind.ChapterCharacters,
            userContent = "出场人物测试正文",
            defaultPrompt = "内置人物提示词",
            forceRegenerate = false,
        )
        val cachedDone = taskManager.observeTask(cachedId)
            .filterNotNull()
            .first { it.status == AiArtifact.STATUS_SUCCESS || it.status == AiArtifact.STATUS_FAILED }
        assertEquals("Insight Result 1", cachedDone.output)
        assertEquals(1, capturedRequests.size)

        val regenId = useCase.start(
            book = book,
            bookChapter = chapter,
            kind = ReaderAiInsightKind.ChapterCharacters,
            userContent = "出场人物测试正文",
            defaultPrompt = "内置人物提示词",
            forceRegenerate = true,
        )
        val regenDone = taskManager.observeTask(regenId)
            .filterNotNull()
            .first { it.status == AiArtifact.STATUS_SUCCESS || it.status == AiArtifact.STATUS_FAILED }
        assertEquals("Insight Result 2", regenDone.output)
        assertEquals(2, capturedRequests.size)
    }

    @Test
    fun `throws clear error when no AI model is configured`() = runBlocking {
        val result = runCatching {
            useCase.start(
                book = book,
                bookChapter = chapter,
                kind = ReaderAiInsightKind.ChapterForeshadowing,
                userContent = "正文",
                defaultPrompt = "提示词",
            )
        }
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()?.message?.contains("No AI model configured") == true)
    }
}
