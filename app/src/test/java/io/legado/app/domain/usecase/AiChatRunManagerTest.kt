package io.legado.app.domain.usecase

import io.legado.app.data.entities.AiChatConversation
import io.legado.app.data.entities.AiChatMessage
import io.legado.app.data.entities.AiMemory
import io.legado.app.data.entities.AiModelProfile
import io.legado.app.data.entities.AiProviderProfile
import io.legado.app.data.entities.AiTaskPreset
import io.legado.app.domain.gateway.AiChatGateway
import io.legado.app.domain.gateway.AiMemoryGateway
import io.legado.app.domain.gateway.AiProfileGateway
import io.legado.app.domain.gateway.AiStreamEvent
import io.legado.app.domain.gateway.AiTextGateway
import io.legado.app.domain.gateway.AiToolGateway
import io.legado.app.domain.model.AiAvailableModel
import io.legado.app.domain.model.AiGenerateRequest
import io.legado.app.domain.model.AiGenerateResponse
import io.legado.app.domain.model.AiGenerationParams
import io.legado.app.domain.model.AiMessagePart
import io.legado.app.domain.model.AiMessagePartJson
import io.legado.app.domain.model.AiMessageRole
import io.legado.app.domain.model.AiModelConfig
import io.legado.app.domain.model.AiModelDraft
import io.legado.app.domain.model.AiProfileDraft
import io.legado.app.domain.model.AiProviderConfig
import io.legado.app.domain.model.AiProviderDraft
import io.legado.app.domain.model.AiProtocol
import io.legado.app.domain.model.AiReasoningLevel
import io.legado.app.domain.model.AiTaskPresetConfig
import io.legado.app.domain.model.AiTaskType
import io.legado.app.domain.model.AiToolApprovalState
import io.legado.app.domain.model.AiToolCall
import io.legado.app.domain.model.AiToolDefinition
import io.legado.app.domain.model.AiToolResult
import io.legado.app.domain.model.AiChatRunState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class AiChatRunManagerTest {

    @Test
    fun `confirmed tool failure without text persists failed assistant message`() = runBlocking {
        val chat = FakeAiChatGateway()
        val text = FakeAiTextGateway(listOf(toolDelta("call_1")))
        val tool = FakeAiToolGateway(failingIds = setOf("call_1"))
        val manager = newManager(chat, text, tool)

        manager.startNewMessage("chat", "hello", AiReasoningLevel.AUTO, null)
        val awaiting = withTimeout(5_000) {
            manager.activeRuns.first { map ->
                map["chat"]?.state is AiChatRunState.AwaitingToolConfirmation
            }["chat"]!!
        }
        manager.confirmTool("chat", awaiting.runId)
        withTimeout(5_000) {
            manager.activeRuns.first { "chat" !in it }
        }

        val assistant = chat.allMessages.single { it.role == AiMessageRole.ASSISTANT }
        val user = chat.allMessages.single { it.role == AiMessageRole.USER }
        val parts = AiMessagePartJson.decode(assistant.partsJson)
        val content = parts.filterIsInstance<AiMessagePart.Text>().joinToString("\n") { it.text }
        val toolPart = parts.filterIsInstance<AiMessagePart.Tool>().single()

        assertEquals(user.id, assistant.parentMessageId)
        assertTrue(content.contains("请求失败：boom"))
        assertEquals("工具执行失败：boom", toolPart.output)
        assertNotEquals(AiToolApprovalState.PENDING, toolPart.approvalState)
        assertEquals(0, text.generateCalls.get())

        val notice = manager.notices.value["chat"]?.single()
        assertEquals("boom", notice?.message)
        manager.acknowledgeNotice("chat", notice!!.id)
        assertTrue(manager.notices.value["chat"].isNullOrEmpty())
    }

    @Test
    fun `save failure emits notice instead of silently dropping result`() = runBlocking {
        val chat = FakeAiChatGateway().apply { saveFailure = "disk full" }
        val text = FakeAiTextGateway(listOf(AiStreamEvent.Content("answer")))
        val manager = newManager(chat, text, FakeAiToolGateway())

        manager.startNewMessage("chat", "hello", AiReasoningLevel.AUTO, null)
        withTimeout(5_000) {
            manager.activeRuns.first { "chat" !in it }
        }

        val notice = manager.notices.first { !it["chat"].isNullOrEmpty() }["chat"]!!.single()
        assertEquals("消息保存失败：disk full", notice.message)
        assertTrue(manager.failedSaveMessageIds.value["chat"]?.isNotBlank() == true)
        assertTrue(chat.allMessages.none { it.role == AiMessageRole.ASSISTANT })
    }

    @Test
    fun `delete failure notice persists until acknowledged`() = runBlocking {
        val chat = FakeAiChatGateway().apply { deleteFailure = "delete failed" }
        val manager = newManager(chat, FakeAiTextGateway(emptyList()), FakeAiToolGateway())

        manager.deleteConversation("chat")

        val notice = withTimeout(5_000) {
            manager.notices.first { !it["chat"].isNullOrEmpty() }["chat"]!!.single()
        }
        assertEquals("delete failed", notice.message)

        manager.acknowledgeNotice("chat", notice.id)
        assertTrue(manager.notices.value["chat"].isNullOrEmpty())
    }

    @Test
    fun `confirmed tool failure with partial text keeps text and appends reason`() = runBlocking {
        val chat = FakeAiChatGateway()
        val text = FakeAiTextGateway(
            listOf(AiStreamEvent.Content("partial answer"), toolDelta("call_1"))
        )
        val tool = FakeAiToolGateway(failingIds = setOf("call_1"))
        val manager = newManager(chat, text, tool)

        manager.startNewMessage("chat", "hello", AiReasoningLevel.AUTO, null)
        val awaiting = withTimeout(5_000) {
            manager.activeRuns.first { map ->
                map["chat"]?.state is AiChatRunState.AwaitingToolConfirmation
            }["chat"]!!
        }
        manager.confirmTool("chat", awaiting.runId)
        withTimeout(5_000) {
            manager.activeRuns.first { "chat" !in it }
        }

        val assistant = chat.allMessages.single { it.role == AiMessageRole.ASSISTANT }
        val content = AiMessagePartJson.decode(assistant.partsJson)
            .filterIsInstance<AiMessagePart.Text>()
            .joinToString("\n") { it.text }

        assertTrue(content.contains("partial answer"))
        assertTrue(content.contains("请求失败：boom"))
    }

    @Test
    fun `confirmed tool failure preserves successful tool output and marks failed tool`() = runBlocking {
        val chat = FakeAiChatGateway()
        val text = FakeAiTextGateway(
            listOf(
                toolDelta("call_ok", index = 0),
                toolDelta("call_bad", index = 1)
            )
        )
        val tool = FakeAiToolGateway(failingIds = setOf("call_bad"))
        val manager = newManager(chat, text, tool)

        manager.startNewMessage("chat", "hello", AiReasoningLevel.AUTO, null)
        val awaiting = withTimeout(5_000) {
            manager.activeRuns.first { map ->
                map["chat"]?.state is AiChatRunState.AwaitingToolConfirmation
            }["chat"]!!
        }
        manager.confirmTool("chat", awaiting.runId)
        withTimeout(5_000) {
            manager.activeRuns.first { "chat" !in it }
        }

        val assistant = chat.allMessages.single { it.role == AiMessageRole.ASSISTANT }
        val tools = AiMessagePartJson.decode(assistant.partsJson)
            .filterIsInstance<AiMessagePart.Tool>()
            .associateBy { it.toolCallId }

        assertEquals("ok-result", tools.getValue("call_ok").output)
        assertEquals("工具执行失败：boom", tools.getValue("call_bad").output)
        assertTrue(tools.values.none { it.approvalState == AiToolApprovalState.PENDING })
    }

    @Test
    fun `stopping awaiting confirmation cancels without executing tool`() = runBlocking {
        val chat = FakeAiChatGateway()
        val text = FakeAiTextGateway(
            listOf(AiStreamEvent.Content("partial answer"), toolDelta("call_1"))
        )
        val tool = FakeAiToolGateway()
        val manager = newManager(chat, text, tool)

        manager.startNewMessage("chat", "hello", AiReasoningLevel.AUTO, null)
        val awaiting = withTimeout(5_000) {
            manager.activeRuns.first { map ->
                map["chat"]?.state is AiChatRunState.AwaitingToolConfirmation
            }["chat"]!!
        }
        manager.stop("chat", awaiting.runId)
        withTimeout(5_000) {
            manager.activeRuns.first { "chat" !in it }
        }

        assertEquals(0, tool.executeCalls.get())
        val assistant = chat.allMessages.single { it.role == AiMessageRole.ASSISTANT }
        val parts = AiMessagePartJson.decode(assistant.partsJson)
        val content = parts
            .filterIsInstance<AiMessagePart.Text>()
            .joinToString("\n") { it.text }
        val toolPart = parts.filterIsInstance<AiMessagePart.Tool>().single()
        assertTrue(content.contains("partial answer"))
        assertTrue(!content.contains("拒绝"))
        assertEquals(AiToolApprovalState.DENIED, toolPart.approvalState)
        assertTrue(toolPart.output.contains("未执行"))
    }

    @Test
    fun `stopping awaiting confirmation without text leaves no assistant message`() = runBlocking {
        val chat = FakeAiChatGateway()
        val text = FakeAiTextGateway(listOf(toolDelta("call_1")))
        val tool = FakeAiToolGateway()
        val manager = newManager(chat, text, tool)

        manager.startNewMessage("chat", "hello", AiReasoningLevel.AUTO, null)
        val awaiting = withTimeout(5_000) {
            manager.activeRuns.first { map ->
                map["chat"]?.state is AiChatRunState.AwaitingToolConfirmation
            }["chat"]!!
        }
        manager.stop("chat", awaiting.runId)
        withTimeout(5_000) {
            manager.activeRuns.first { "chat" !in it }
        }

        assertEquals(0, tool.executeCalls.get())
        assertTrue(chat.allMessages.none { it.role == AiMessageRole.ASSISTANT })
    }

    private fun newManager(
        chat: FakeAiChatGateway,
        text: FakeAiTextGateway,
        tool: FakeAiToolGateway
    ): AiChatRunManager {
        val generationUseCase = AiChatGenerationUseCase(
            aiTextGateway = text,
            aiToolGateway = tool,
            aiProfileGateway = FakeAiProfileGateway(),
            aiChatGateway = chat,
            aiMemoryGateway = FakeAiMemoryGateway()
        )
        return AiChatRunManager(chat, generationUseCase).apply {
            nowMillis = { 1_000L }
        }
    }

    private fun toolDelta(
        id: String,
        index: Int = 0,
        name: String = "save_memory",
        arguments: String = "{}"
    ) = AiStreamEvent.ToolCallDelta(
        id = id,
        index = index,
        name = name,
        argumentsDelta = arguments,
        rawType = "tool_call"
    )

    private class FakeAiTextGateway(
        private val events: List<AiStreamEvent>
    ) : AiTextGateway {
        val generateCalls = AtomicInteger(0)

        override suspend fun generate(request: AiGenerateRequest): Result<AiGenerateResponse> {
            generateCalls.incrementAndGet()
            return Result.success(AiGenerateResponse("title"))
        }

        override fun generateStream(request: AiGenerateRequest): Flow<AiStreamEvent> = flow {
            events.forEach { emit(it) }
        }

        override suspend fun fetchModels(provider: AiProviderConfig): Result<List<AiAvailableModel>> =
            error("unused")
    }

    private class FakeAiToolGateway(
        private val failingIds: Set<String> = emptySet()
    ) : AiToolGateway {
        val executeCalls = AtomicInteger(0)

        override fun availableTools(): List<AiToolDefinition> = listOf(
            AiToolDefinition(
                name = "save_memory",
                description = "Save memory",
                inputSchema = emptyMap()
            )
        )

        override fun requiresConfirmation(toolName: String): Boolean = toolName == "save_memory"

        override suspend fun execute(call: AiToolCall): AiToolResult {
            executeCalls.incrementAndGet()
            if (call.id in failingIds) error("boom")
            return AiToolResult(call.id, call.name, "ok-result")
        }
    }

    private class FakeAiChatGateway : AiChatGateway {
        private val conversations = mutableListOf(
            AiChatConversation(
                id = "chat",
                title = "New Chat",
                createdAt = 1L,
                updatedAt = 1L
            )
        )
        private val conversationsFlow = MutableStateFlow(conversations.toList())
        private val messages = mutableListOf<AiChatMessage>()
        private var nextId = 1
        private var nextCreatedAt = 10L
        var deleteFailure: String? = null
        var saveFailure: String? = null

        val allMessages: List<AiChatMessage> get() = synchronized(this) { messages.toList() }

        override fun observeConversations(): Flow<List<AiChatConversation>> = conversationsFlow

        override fun observeMessages(conversationId: String): Flow<List<AiChatMessage>> =
            flowOf(allMessages.filter { it.conversationId == conversationId })

        override fun observeSelectedMessages(conversationId: String): Flow<List<AiChatMessage>> =
            flowOf(allMessages.filter { it.conversationId == conversationId && it.isSelected })

        override suspend fun getConversation(id: String): AiChatConversation? =
            synchronized(this) { conversations.firstOrNull { it.id == id } }

        override suspend fun getSelectedMessages(conversationId: String): List<AiChatMessage> =
            synchronized(this) {
                messages.filter { it.conversationId == conversationId && it.isSelected }
                    .sortedBy { it.createdAt }
            }

        override suspend fun createConversation(title: String): AiChatConversation =
            synchronized(this) {
                val now = nextCreatedAt++
                AiChatConversation(
                    id = "chat_${nextId++}",
                    title = title,
                    createdAt = now,
                    updatedAt = now
                ).also {
                    conversations += it
                    conversationsFlow.value = conversations.toList()
                }
            }

        override suspend fun saveMessage(
            conversationId: String,
            role: String,
            parts: List<AiMessagePart>,
            parentMessageId: String?,
            thinkingDuration: Int,
            messageId: String?
        ): AiChatMessage = synchronized(this) {
            if (role == AiMessageRole.ASSISTANT) saveFailure?.let { error(it) }
            val message = AiChatMessage(
                id = messageId ?: "message_${nextId++}",
                conversationId = conversationId,
                role = role,
                partsJson = AiMessagePartJson.encode(parts),
                createdAt = nextCreatedAt++,
                parentMessageId = parentMessageId,
                thinkingDuration = thinkingDuration
            )
            messages += message
            touchConversationLocked(conversationId, message.createdAt)
            message
        }

        override suspend fun saveRegeneratedMessage(
            conversationId: String,
            role: String,
            parts: List<AiMessagePart>,
            parentMessageId: String,
            thinkingDuration: Int,
            messageId: String?
        ): AiChatMessage = saveMessage(
            conversationId = conversationId,
            role = role,
            parts = parts,
            parentMessageId = parentMessageId,
            thinkingDuration = thinkingDuration,
            messageId = messageId
        )

        override suspend fun selectBranch(messageId: String) = Unit

        override suspend fun getBranches(parentMessageId: String): List<AiChatMessage> =
            allMessages.filter { it.parentMessageId == parentMessageId }

        override suspend fun getBranchCounts(conversationId: String): Map<String, Int> = emptyMap()

        override suspend fun updateConversationTitle(conversationId: String, title: String) {
            synchronized(this) {
                val index = conversations.indexOfFirst { it.id == conversationId }
                if (index >= 0) {
                    conversations[index] = conversations[index].copy(title = title)
                    conversationsFlow.value = conversations.toList()
                }
            }
        }

        override suspend fun updateReasoningLevel(conversationId: String, reasoningLevel: String) =
            Unit

        override suspend fun deleteConversation(conversationId: String) {
            synchronized(this) {
                deleteFailure?.let { error(it) }
                conversations.removeAll { it.id == conversationId }
                messages.removeAll { it.conversationId == conversationId }
                conversationsFlow.value = conversations.toList()
            }
        }

        private fun touchConversationLocked(conversationId: String, updatedAt: Long) {
            val index = conversations.indexOfFirst { it.id == conversationId }
            if (index >= 0) {
                conversations[index] = conversations[index].copy(updatedAt = updatedAt)
                conversationsFlow.value = conversations.toList()
            }
        }
    }

    private class FakeAiProfileGateway : AiProfileGateway {
        private val provider = AiProviderConfig(
            id = "provider",
            name = "Provider",
            protocol = AiProtocol.OPENAI_CHAT_COMPLETIONS,
            baseUrl = "https://example.com",
            apiKey = ""
        )
        private val model = AiModelConfig(
            id = "model",
            provider = provider,
            displayName = "Model",
            modelId = "model"
        )
        private val preset = AiTaskPresetConfig(
            id = "chat",
            taskType = AiTaskType.CHAT,
            name = "Chat",
            model = model,
            promptTemplate = "Test prompt",
            params = AiGenerationParams()
        )

        override fun observeProviders(): Flow<List<AiProviderProfile>> = flowOf(emptyList())

        override fun observeModels(): Flow<List<AiModelProfile>> = flowOf(emptyList())

        override fun observePresets(): Flow<List<AiTaskPreset>> = flowOf(emptyList())

        override suspend fun getProvider(id: String): AiProviderProfile? = null

        override suspend fun getModel(id: String): AiModelProfile? = null

        override suspend fun getModelConfig(id: String) = model

        override suspend fun getTaskPreset(taskType: String): AiTaskPresetConfig? = preset

        override suspend fun getProviderApiKey(providerId: String): String = ""

        override suspend fun saveProvider(draft: AiProviderDraft): AiProviderProfile =
            error("unused")

        override suspend fun saveModel(draft: AiModelDraft): AiModelProfile = error("unused")

        override suspend fun importProviderModels(
            providerId: String,
            models: List<AiAvailableModel>
        ): List<AiModelProfile> = error("unused")

        override suspend fun setDefaultModel(modelProfileId: String): AiTaskPresetConfig =
            error("unused")

        override suspend fun saveDefaultChatProfile(draft: AiProfileDraft): AiTaskPresetConfig =
            error("unused")

        override suspend fun saveTaskPreset(
            taskType: String,
            promptTemplate: String,
            temperature: Float,
            maxOutputTokens: Int
        ): AiTaskPresetConfig = error("unused")

        override suspend fun deleteProvider(providerId: String) = error("unused")

        override suspend fun deleteModel(modelId: String) = error("unused")
    }

    private class FakeAiMemoryGateway : AiMemoryGateway {
        override fun observeByConversation(conversationId: String): Flow<List<AiMemory>> =
            flowOf(emptyList())

        override fun observeGlobal(): Flow<List<AiMemory>> = flowOf(emptyList())

        override suspend fun getByConversation(conversationId: String): List<AiMemory> =
            emptyList()

        override suspend fun getGlobal(): List<AiMemory> = emptyList()

        override suspend fun getForPrompt(conversationId: String): List<AiMemory> = emptyList()

        override suspend fun upsert(memory: AiMemory) = Unit

        override suspend fun delete(conversationId: String, key: String) = Unit

        override suspend fun deleteAllForConversation(conversationId: String) = Unit
    }
}
