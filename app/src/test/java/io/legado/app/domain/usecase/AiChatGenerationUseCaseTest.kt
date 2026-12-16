package io.legado.app.domain.usecase

import android.app.Application
import androidx.room.Room
import io.legado.app.data.AppDatabase
import io.legado.app.data.entities.AiMemory
import io.legado.app.data.entities.AiModelProfile
import io.legado.app.data.entities.AiProviderProfile
import io.legado.app.data.repository.AiChatRepository
import io.legado.app.data.repository.AiMemoryRepository
import io.legado.app.data.repository.AiProfileRepository
import io.legado.app.domain.gateway.AiTextGateway
import io.legado.app.domain.gateway.AiToolGateway
import io.legado.app.domain.model.AiChatReadingContext
import io.legado.app.domain.model.AiGenerateRequest
import io.legado.app.domain.model.AiMessageRole
import io.legado.app.domain.model.AiPromptTemplate
import io.legado.app.domain.model.AiProtocol
import io.legado.app.domain.model.AiProviderConfig
import io.legado.app.domain.model.AiReasoningLevel
import io.legado.app.domain.model.AiTaskType
import io.legado.app.domain.model.AiToolCall
import io.legado.app.domain.model.AiToolDefinition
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
class AiChatGenerationUseCaseTest {

    private lateinit var database: AppDatabase
    private lateinit var profiles: AiProfileRepository
    private lateinit var memory: AiMemoryRepository
    private lateinit var useCase: AiChatGenerationUseCase

    @Before
    fun setUp() = runBlocking {
        database = Room.inMemoryDatabaseBuilder(
            RuntimeEnvironment.getApplication(), AppDatabase::class.java
        ).build()
        val dao = database.aiProfileDao
        dao.insertProvider(
            AiProviderProfile("provider", "Provider", AiProtocol.OPENAI_CHAT_COMPLETIONS, "https://example.com")
        )
        dao.insertModel(AiModelProfile("first", "provider", "First", "gpt-4o-mini"))
        dao.insertModel(AiModelProfile("second", "provider", "Second", "gpt-4o", sortNumber = 1))
        profiles = AiProfileRepository(dao)
        memory = AiMemoryRepository(database.aiMemoryDao)
        useCase = AiChatGenerationUseCase(
            aiTextGateway = object : AiTextGateway {
                override suspend fun generate(request: AiGenerateRequest) = error("Unexpected AI call")
                override fun generateStream(request: AiGenerateRequest) = error("Unexpected AI call")
                override suspend fun fetchModels(provider: AiProviderConfig) = error("Unexpected AI call")
            },
            aiToolGateway = object : AiToolGateway {
                override fun availableTools() = emptyList<AiToolDefinition>()
                override fun requiresConfirmation(toolName: String) = error("Unexpected tool call")
                override suspend fun execute(call: AiToolCall) = error("Unexpected tool call")
            },
            aiProfileGateway = profiles,
            aiChatGateway = AiChatRepository(database.aiChatDao),
            aiMemoryGateway = memory,
        )
    }

    @After
    fun tearDown() = database.close()

    @Test
    fun `uses the saved chat prompt with reading context and memory`() = runBlocking {
        profiles.setDefaultModel("first")
        profiles.saveTaskPreset(AiTaskType.CHAT, "End each reply with TEST-OK.", 0.7f, 0)
        memory.upsert(AiMemory("chat", "preferences", "Use concise replies"))

        val request = useCase.buildRequest(
            userContent = "Hello",
            history = emptyList(),
            reasoningLevel = AiReasoningLevel.AUTO,
            conversationId = "chat",
            readingContext = AiChatReadingContext("https://example.com/book", "Test Book"),
        )

        val systemPrompt = request.messages.single { it.role == AiMessageRole.SYSTEM }.content
        assertEquals("End each reply with TEST-OK.", systemPrompt.lineSequence().first())
        assertTrue(systemPrompt.contains("- Book: Test Book"))
        assertTrue(systemPrompt.contains("- preferences: Use concise replies"))
    }

    @Test
    fun `keeps the saved chat prompt when switching models`() = runBlocking {
        profiles.setDefaultModel("first")
        profiles.saveTaskPreset(AiTaskType.CHAT, "My chat prompt", 0.7f, 0)

        profiles.setDefaultModel("second")

        assertEquals("My chat prompt", profiles.getTaskPreset(AiTaskType.CHAT)?.promptTemplate)
        val request = useCase.buildRequest("Hello", emptyList(), AiReasoningLevel.AUTO)
        assertEquals("second", request.model.id)
        assertEquals("My chat prompt", request.messages.first().content)
    }

    @Test
    fun `uses the built-in chat prompt with a translation-only preset`() = runBlocking {
        profiles.saveTaskPreset(AiTaskType.TRANSLATE_CHAPTER, "Translate this text", 0.7f, 0)

        val request = useCase.buildRequest("Hello", emptyList(), AiReasoningLevel.AUTO)

        assertEquals("first", request.model.id)
        assertEquals(AiPromptTemplate.DEFAULT_CHAT, request.messages.first().content)
    }

    @Test
    fun `uses the built-in chat prompt for old default values`() = runBlocking {
        profiles.setDefaultModel("first")
        val dao = database.aiProfileDao
        val chat = checkNotNull(dao.getDefaultPreset(AiTaskType.CHAT))
        assertEquals(AiPromptTemplate.DEFAULT_CHAT, chat.promptTemplate)

        val oldDefaults = listOf(
            " ",
            "You are a helpful AI assistant.",
            "你是一个有帮助的 AI 助手。",
            "你是一個有幫助的 AI 助手。",
        )
        for (prompt in oldDefaults) {
            dao.insertPreset(chat.copy(promptTemplate = prompt))

            val request = useCase.buildRequest("Hello", emptyList(), AiReasoningLevel.AUTO)

            assertEquals(AiPromptTemplate.DEFAULT_CHAT, request.messages.first().content)
        }

        val saved = profiles.saveTaskPreset(AiTaskType.CHAT, "", 0.7f, 0)
        assertEquals(AiPromptTemplate.DEFAULT_CHAT, saved.promptTemplate)
    }
}
