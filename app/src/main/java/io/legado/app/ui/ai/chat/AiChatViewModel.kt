package io.legado.app.ui.ai.chat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.gson.JsonObject
import io.legado.app.data.entities.AiChatConversation
import io.legado.app.data.entities.AiChatMessage
import io.legado.app.domain.gateway.AiChatGateway
import io.legado.app.domain.gateway.AiProfileGateway
import io.legado.app.domain.model.AiChatRunNotice
import io.legado.app.domain.model.AiChatRunSnapshot
import io.legado.app.domain.model.AiChatRunState
import io.legado.app.domain.model.AiMessagePart
import io.legado.app.domain.model.AiMessagePartJson
import io.legado.app.domain.model.AiMessageRole
import io.legado.app.domain.model.AiReasoningLevel
import io.legado.app.domain.model.AiTaskType
import io.legado.app.domain.model.AiToolApprovalState
import io.legado.app.domain.model.reasoningContent
import io.legado.app.domain.model.textContent
import io.legado.app.domain.model.toolParts
import io.legado.app.domain.usecase.AiChatRunManager
import io.legado.app.utils.GSON
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@OptIn(ExperimentalCoroutinesApi::class)
class AiChatViewModel(
    private val aiChatGateway: AiChatGateway,
    private val aiProfileGateway: AiProfileGateway,
    private val runManager: AiChatRunManager
) : ViewModel() {

    private val currentConversationId = MutableStateFlow<String?>(null)
    private var creatingConversation = false
    private var pendingCreatedConversationId: String? = null
    private var streamingToolTraceCache: StreamingToolTraceCache? = null
    private var handoffMessage: AiChatMessageUi? = null
    private var handoffConversationId: String? = null

    private val _uiState = MutableStateFlow(AiChatUiState())
    val uiState = _uiState.asStateFlow()

    private val _effects = MutableSharedFlow<AiChatEffect>(extraBufferCapacity = 16)
    val effects = _effects.asSharedFlow()

    init {
        observeConversations()
        observeCurrentMessages()
        observePendingNotices()
    }

    fun onIntent(intent: AiChatIntent) {
        when (intent) {
            AiChatIntent.NewConversation -> createConversation()
            is AiChatIntent.SelectConversation -> selectConversation(intent.id)
            is AiChatIntent.SendMessage -> sendMessage(intent.content)
            is AiChatIntent.StopGenerating -> stopGenerating(intent.runId)
            is AiChatIntent.ConfirmPendingTool -> confirmPendingTool(intent.runId)
            is AiChatIntent.RejectPendingTool -> rejectPendingTool(intent.runId)
            is AiChatIntent.AcknowledgeNotice -> acknowledgeNotice(intent.noticeId)
            is AiChatIntent.UpdateReasoningLevel -> updateReasoningLevel(intent.level)
            is AiChatIntent.RegenerateMessage -> regenerateMessage(intent.messageId)
            is AiChatIntent.SwitchBranch -> switchBranch(intent.messageId)
            is AiChatIntent.DeleteConversation -> deleteConversation(intent.id)
            is AiChatIntent.RenameConversation -> renameConversation(intent.id, intent.title)
            is AiChatIntent.SetReadingContext -> _uiState.update {
                it.copy(readingContext = intent.context)
            }
        }
    }

    private fun observeConversations() {
        viewModelScope.launch {
            val conversationFlow = combine(
                aiChatGateway.observeConversations(),
                runManager.deletingConversations
            ) { conversations, deleting ->
                conversations.filterNot { it.id in deleting }
            }
                .onEach(::ensureValidConversationSelection)
            combine(conversationFlow, runManager.activeRuns) { conversations, runs ->
                conversations to runs
            }.collect { (conversations, runs) ->
                val selectedId = currentConversationId.value
                _uiState.update { current ->
                    val previousConversations = current.conversations.associateBy { it.id }
                    current.copy(
                        conversations = conversations.map { conversation ->
                            val previous = previousConversations[conversation.id]
                            val activity = when (runs[conversation.id]?.state) {
                                null -> AiChatConversationActivity.Idle
                                is AiChatRunState.Running ->
                                    AiChatConversationActivity.Generating
                                is AiChatRunState.AwaitingToolConfirmation ->
                                    AiChatConversationActivity.AwaitingConfirmation
                            }
                            AiChatConversationUi(
                                id = conversation.id,
                                title = conversation.title,
                                updatedAt = conversation.updatedAt,
                                isSelected = conversation.id == selectedId,
                                providerName = previous?.providerName.orEmpty(),
                                modelName = previous?.modelName.orEmpty(),
                                activity = activity
                            )
                        }.toImmutableList()
                    )
                }
            }
        }
    }

    private fun ensureValidConversationSelection(conversations: List<AiChatConversation>) {
        val pendingId = pendingCreatedConversationId
        if (pendingId != null && conversations.any { it.id == pendingId }) {
            pendingCreatedConversationId = null
        }
        val selectedId = currentConversationId.value
        if (selectedId != null &&
            (selectedId == pendingCreatedConversationId || conversations.any { it.id == selectedId })
        ) {
            return
        }
        val next = conversations.firstOrNull()
        if (next != null) {
            selectConversation(next.id)
        } else {
            if (selectedId != null) {
                clearConversationSelection()
            }
            createConversation()
        }
    }

    private fun clearConversationSelection() {
        currentConversationId.value = null
        streamingToolTraceCache = null
        handoffMessage = null
        handoffConversationId = null
        _uiState.update {
            it.copy(
                messages = persistentListOf(),
                currentConversationId = null,
                streamingMessage = null,
                pendingToolConfirmation = null,
                pendingNotice = null,
                isSending = false,
                isRunActive = false,
                activeRunId = null
            )
        }
    }

    private fun observeCurrentMessages() {
        viewModelScope.launch {
            currentConversationId
                .flatMapLatest<String?, SelectedContent?> { conversationId ->
                    if (conversationId == null) {
                        flowOf(null)
                    } else {
                        val persistedMessages = aiChatGateway
                            .observeSelectedMessages(conversationId)
                            .map { messages ->
                                val branchCounts = runCatching {
                                    aiChatGateway.getBranchCounts(conversationId)
                                }.getOrNull()
                                messages.map { it.toUiMessage(branchCounts) }
                            }
                        val activeRun = runManager.activeRuns
                            .map { it[conversationId] }
                            .distinctUntilChanged()
                        val failedSave = runManager.failedSaveMessageIds
                            .map { it[conversationId] }
                            .distinctUntilChanged()
                        combine(persistedMessages, activeRun, failedSave) { messages, run, failedId ->
                            SelectedContent(conversationId, messages, run, failedId)
                        }
                    }
                }
                .collect { content ->
                    if (content == null) return@collect
                    if (currentConversationId.value != content.conversationId) return@collect
                    val active = content.activeRun
                    val activeMessage = active?.toUiMessage()
                    if (active == null) {
                        streamingToolTraceCache = null
                    }
                    if (activeMessage != null) {
                        handoffMessage = activeMessage
                        handoffConversationId = content.conversationId
                    } else {
                        val handoff = handoffMessage?.takeIf {
                            handoffConversationId == content.conversationId
                        }
                        if (handoff != null &&
                            (content.messages.any { it.id == handoff.id } ||
                                handoff.id == content.failedSaveMessageId ||
                                !handoff.hasMeaningfulContent())
                        ) {
                            handoffMessage = null
                            handoffConversationId = null
                        }
                    }
                    val handoff = handoffMessage?.takeIf {
                        active == null && handoffConversationId == content.conversationId
                    }
                    val visibleMessages = if (active != null) {
                        content.messages.filterNot { it.id == active.assistantMessageId }
                    } else {
                        content.messages
                    }
                    _uiState.update { state ->
                        state.copy(
                            messages = visibleMessages.toImmutableList(),
                            isSending = active?.state is AiChatRunState.Running,
                            isRunActive = active != null,
                            activeRunId = active?.runId,
                            streamingMessage = activeMessage ?: handoff,
                            pendingToolConfirmation = active.toPendingConfirmation()
                        )
                    }
                }
        }
    }

    private fun observePendingNotices() {
        viewModelScope.launch {
            combine(currentConversationId, runManager.notices) { conversationId, notices ->
                conversationId
                    ?.let { notices[it]?.firstOrNull() }
                    ?.toUiNotice()
            }
                .distinctUntilChanged()
                .collect { notice ->
                    _uiState.update { it.copy(pendingNotice = notice) }
                }
        }
    }

    private fun acknowledgeNotice(noticeId: String) {
        val conversationId = currentConversationId.value ?: return
        runManager.acknowledgeNotice(conversationId, noticeId)
    }

    private fun AiChatRunNotice.toUiNotice(): AiChatNoticeUi =
        AiChatNoticeUi(id = id, message = message)

    private fun createConversation() {
        if (creatingConversation) return
        creatingConversation = true
        viewModelScope.launch {
            try {
                val conversation = aiChatGateway.createConversation()
                pendingCreatedConversationId = conversation.id
                selectConversation(conversation.id)
            } catch (e: Exception) {
                _effects.tryEmit(AiChatEffect.ShowMessage(e.message ?: "Failed to create chat"))
            } finally {
                creatingConversation = false
            }
        }
    }

    private fun selectConversation(id: String) {
        if (currentConversationId.value == id) return
        currentConversationId.value = id
        streamingToolTraceCache = null
        handoffMessage = null
        handoffConversationId = null
        val active = runManager.activeRuns.value[id]
        val pendingNotice = runManager.notices.value[id]?.firstOrNull()?.toUiNotice()
        _uiState.update { current ->
            current.copy(
                messages = persistentListOf(),
                currentConversationId = id,
                streamingMessage = active?.toUiMessage(),
                pendingToolConfirmation = active.toPendingConfirmation(),
                pendingNotice = pendingNotice,
                isSending = active?.state is AiChatRunState.Running,
                isRunActive = active != null,
                activeRunId = active?.runId,
                conversations = current.conversations.map {
                    it.copy(isSelected = it.id == id)
                }.toImmutableList()
            )
        }
        viewModelScope.launch {
            val conversation = aiChatGateway.getConversation(id) ?: return@launch
            val preset = aiProfileGateway.getTaskPreset(AiTaskType.CHAT)
                ?: aiProfileGateway.getTaskPreset(AiTaskType.TRANSLATE_CHAPTER)
            val providerName = preset?.model?.provider?.name.orEmpty()
            val modelName = preset?.model?.displayName.orEmpty()
            val level = conversation.reasoningLevel.toReasoningLevel()
            if (currentConversationId.value != id) return@launch
            _uiState.update { current ->
                current.copy(
                    reasoningLevel = level ?: current.reasoningLevel,
                    conversations = current.conversations.map {
                        if (it.id == id) {
                            it.copy(providerName = providerName, modelName = modelName)
                        } else {
                            it
                        }
                    }.toImmutableList()
                )
            }
        }
    }

    private fun sendMessage(rawContent: String) {
        val content = rawContent.trim()
        if (content.isBlank() || _uiState.value.isRunActive) return
        val conversationId = currentConversationId.value
        if (conversationId == null) {
            if (creatingConversation) return
            creatingConversation = true
            viewModelScope.launch {
                try {
                    val conversation = aiChatGateway.createConversation()
                    pendingCreatedConversationId = conversation.id
                    selectConversation(conversation.id)
                    runManager.startNewMessage(
                        conversationId = conversation.id,
                        content = content,
                        reasoningLevel = conversation.reasoningLevel.toReasoningLevel()
                            ?: _uiState.value.reasoningLevel,
                        readingContext = _uiState.value.readingContext
                    )
                } catch (e: Exception) {
                    _effects.tryEmit(AiChatEffect.ShowMessage(e.message ?: "Failed to create chat"))
                } finally {
                    creatingConversation = false
                }
            }
            return
        }
        runManager.startNewMessage(
            conversationId = conversationId,
            content = content,
            reasoningLevel = _uiState.value.reasoningLevel,
            readingContext = _uiState.value.readingContext
        )
    }

    private fun stopGenerating(runId: String) {
        val conversationId = currentConversationId.value ?: return
        runManager.stop(conversationId, runId)
    }

    private fun confirmPendingTool(runId: String) {
        val conversationId = currentConversationId.value ?: return
        runManager.confirmTool(conversationId, runId)
    }

    private fun rejectPendingTool(runId: String) {
        val conversationId = currentConversationId.value ?: return
        runManager.rejectTool(conversationId, runId)
    }

    private fun updateReasoningLevel(level: AiReasoningLevel) {
        _uiState.update { it.copy(reasoningLevel = level) }
        val conversationId = currentConversationId.value ?: return
        viewModelScope.launch {
            aiChatGateway.updateReasoningLevel(conversationId, level.name.lowercase())
        }
    }

    private fun regenerateMessage(messageId: String) {
        if (_uiState.value.isRunActive) return
        val conversationId = currentConversationId.value ?: return
        runManager.regenerate(
            conversationId = conversationId,
            assistantMessageId = messageId,
            reasoningLevel = _uiState.value.reasoningLevel,
            readingContext = _uiState.value.readingContext
        )
    }

    private fun switchBranch(messageId: String) {
        if (_uiState.value.isRunActive) return
        viewModelScope.launch {
            runCatching {
                aiChatGateway.selectBranch(messageId)
            }.onFailure { error ->
                _effects.tryEmit(AiChatEffect.ShowMessage(error.message ?: "Failed to switch branch"))
            }
        }
    }

    private fun deleteConversation(conversationId: String) {
        if (pendingCreatedConversationId == conversationId) {
            pendingCreatedConversationId = null
        }
        runManager.deleteConversation(conversationId)
    }

    private fun renameConversation(conversationId: String, title: String) {
        viewModelScope.launch {
            aiChatGateway.updateConversationTitle(conversationId, title)
        }
    }

    private fun AiChatMessage.toUiMessage(branchCounts: Map<String, Int>?): AiChatMessageUi {
        val parts = AiMessagePartJson.decode(partsJson)
        return AiChatMessageUi(
            id = id,
            role = role,
            parts = parts.toImmutableList(),
            content = parts.textContent(),
            reasoning = parts.reasoningContent(),
            toolTrace = parts.toolTraceText(),
            createdAt = createdAt,
            thinkingDuration = thinkingDuration,
            bookResults = parts.bookResults().toImmutableList(),
            branchIndex = branchIndex,
            totalBranches = if (role == AiMessageRole.ASSISTANT && parentMessageId != null) {
                branchCounts?.get(parentMessageId) ?: 1
            } else {
                1
            },
            parentMessageId = parentMessageId
        )
    }

    private fun AiChatRunSnapshot.toUiMessage(): AiChatMessageUi {
        val tools = parts.toolParts()
        return AiChatMessageUi(
            id = assistantMessageId,
            role = AiMessageRole.ASSISTANT,
            parts = parts.toImmutableList(),
            content = parts.textContent(),
            reasoning = parts.reasoningContent(),
            toolTrace = cachedStreamingToolTrace(runId, tools),
            createdAt = startedAt,
            thinkingDuration = thinkingDuration,
            bookResults = parts.bookResults(includeToolOutputFallback = false).toImmutableList()
        )
    }

    private fun cachedStreamingToolTrace(
        runId: String,
        tools: List<AiMessagePart.Tool>
    ): String? {
        if (tools.isEmpty()) {
            streamingToolTraceCache = null
            return null
        }
        val cached = streamingToolTraceCache
        if (cached != null &&
            cached.runId == runId &&
            cached.tools.size == tools.size &&
            cached.tools.indices.all { cached.tools[it] === tools[it] }
        ) {
            return cached.text
        }
        val text = tools.formatToolTrace()
        streamingToolTraceCache = StreamingToolTraceCache(runId, tools, text)
        return text
    }

    private fun AiChatRunSnapshot?.toPendingConfirmation(): AiToolConfirmationUi? {
        val run = this ?: return null
        val confirmation = run.state as? AiChatRunState.AwaitingToolConfirmation ?: return null
        return AiToolConfirmationUi(
            runId = run.runId,
            title = confirmation.title,
            description = confirmation.description
        )
    }

    private fun List<AiMessagePart>.bookResults(
        includeToolOutputFallback: Boolean = true
    ): List<AiChatBookResultUi> {
        val explicit = filterIsInstance<AiMessagePart.BookResult>().map {
            AiChatBookResultUi(
                bookUrl = it.bookUrl,
                name = it.name,
                author = it.author,
                origin = it.origin,
                coverPath = it.coverPath,
                latestChapterTitle = it.latestChapterTitle,
                currentChapterTitle = it.currentChapterTitle,
                intro = it.intro
            )
        }
        if (explicit.isNotEmpty() || !includeToolOutputFallback) {
            return explicit.distinctBy { it.bookUrl }
        }
        val books = linkedMapOf<String, AiChatBookResultUi>()
        toolParts().forEach { tool ->
            val root = runCatching {
                GSON.fromJson(tool.output, JsonObject::class.java)
            }.getOrNull() ?: return@forEach
            root.getAsJsonArrayOrNull("books")?.forEach { element ->
                element.asJsonObjectOrNull()?.toBookResultUi()?.let { books.putIfAbsent(it.bookUrl, it) }
            }
            root.getAsJsonObjectOrNull("book")?.toBookResultUi()?.let {
                books.putIfAbsent(it.bookUrl, it)
            }
        }
        return books.values.toList()
    }

    private fun List<AiMessagePart>.toolTraceText(): String? = toolParts().formatToolTrace()

    private fun List<AiMessagePart.Tool>.formatToolTrace(): String? {
        if (isEmpty()) return null
        return joinToString("\n\n") { tool ->
            buildString {
                append("Tool: ")
                append(tool.toolName.ifBlank { tool.rawType.ifBlank { tool.toolCallId } })
                append('\n')
                append("ID: ")
                append(tool.toolCallId)
                if (tool.input.isNotBlank()) {
                    append('\n')
                    append(tool.input)
                }
                if (tool.approvalState != AiToolApprovalState.AUTO) {
                    append('\n')
                    append("Approval: ")
                    append(tool.approvalState.name.lowercase())
                }
                if (tool.output.isNotBlank()) {
                    append('\n')
                    append("Result: ")
                    append(tool.output.take(2000))
                }
            }
        }.takeIf { it.isNotBlank() }
    }

    private fun AiChatMessageUi.hasMeaningfulContent(): Boolean {
        return parts.any { part ->
            when (part) {
                is AiMessagePart.Text -> part.text.isNotBlank()
                is AiMessagePart.Reasoning -> part.text.isNotBlank()
                is AiMessagePart.Tool -> {
                    part.output.isNotBlank() ||
                        part.approvalState == AiToolApprovalState.AUTO ||
                        part.approvalState == AiToolApprovalState.APPROVED
                }
                is AiMessagePart.BookResult -> true
                else -> false
            }
        }
    }

    private fun String.toReasoningLevel(): AiReasoningLevel? =
        runCatching { AiReasoningLevel.valueOf(uppercase()) }.getOrNull()

    private data class SelectedContent(
        val conversationId: String,
        val messages: List<AiChatMessageUi>,
        val activeRun: AiChatRunSnapshot?,
        val failedSaveMessageId: String?
    )

    private data class StreamingToolTraceCache(
        val runId: String,
        val tools: List<AiMessagePart.Tool>,
        val text: String?
    )
}

private fun JsonObject.toBookResultUi(): AiChatBookResultUi? {
    val bookUrl = string("bookUrl")?.takeIf { it.isNotBlank() } ?: return null
    return AiChatBookResultUi(
        bookUrl = bookUrl,
        name = string("name").orEmpty(),
        author = string("author").orEmpty(),
        origin = string("origin") ?: string("originName"),
        coverPath = string("coverPath") ?: string("coverUrl"),
        latestChapterTitle = string("latestChapterTitle"),
        currentChapterTitle = string("currentChapterTitle"),
        intro = string("intro")
    )
}

private fun JsonObject.string(name: String): String? =
    get(name)?.takeIf { !it.isJsonNull }?.asString

private fun JsonObject.getAsJsonObjectOrNull(name: String): JsonObject? =
    get(name)?.let { if (it.isJsonObject) it.asJsonObject else null }

private fun JsonObject.getAsJsonArrayOrNull(name: String) = runCatching {
    get(name)?.takeIf { !it.isJsonNull && it.isJsonArray }?.asJsonArray
}.getOrNull()

private fun com.google.gson.JsonElement.asJsonObjectOrNull(): JsonObject? =
    takeIf { !it.isJsonNull && it.isJsonObject }?.asJsonObject
