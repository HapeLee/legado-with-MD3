package io.legado.app.domain.usecase

import io.legado.app.data.entities.AiChatMessage
import io.legado.app.domain.gateway.AiChatGateway
import io.legado.app.domain.model.AiChatPromptMessage
import io.legado.app.domain.model.AiChatReadingContext
import io.legado.app.domain.model.AiChatRunNotice
import io.legado.app.domain.model.AiChatRunSnapshot
import io.legado.app.domain.model.AiChatRunState
import io.legado.app.domain.model.AiGenerateRequest
import io.legado.app.domain.model.AiMessagePart
import io.legado.app.domain.model.AiMessagePartJson
import io.legado.app.domain.model.AiMessageRole
import io.legado.app.domain.model.AiReasoningLevel
import io.legado.app.domain.model.textContent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.uuid.Uuid

class AiChatRunManager(
    private val aiChatGateway: AiChatGateway,
    private val generationUseCase: AiChatGenerationUseCase
) {
    internal var nowMillis: () -> Long = System::currentTimeMillis
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val executor = AiChatRunExecutor(generationUseCase) { nowMillis() }
    private val lock = Any()
    private val runs = mutableMapOf<String, ActiveRun>()
    private val deleting = mutableSetOf<String>()

    private val _activeRuns = MutableStateFlow<Map<String, AiChatRunSnapshot>>(emptyMap())
    val activeRuns: StateFlow<Map<String, AiChatRunSnapshot>> = _activeRuns.asStateFlow()

    private val _deletingConversations = MutableStateFlow<Set<String>>(emptySet())
    val deletingConversations: StateFlow<Set<String>> = _deletingConversations.asStateFlow()

    private val _notices = MutableSharedFlow<AiChatRunNotice>(extraBufferCapacity = 16)
    val notices: SharedFlow<AiChatRunNotice> = _notices.asSharedFlow()

    fun startNewMessage(
        conversationId: String,
        content: String,
        reasoningLevel: AiReasoningLevel,
        readingContext: AiChatReadingContext?
    ) {
        val trimmed = content.trim()
        if (trimmed.isEmpty()) return
        startRun(
            ActiveRun(
                conversationId = conversationId,
                runId = newId("run"),
                assistantMessageId = newId("message"),
                kind = RunKind.SEND,
                content = trimmed,
                targetAssistantMessageId = null,
                reasoningLevel = reasoningLevel,
                readingContext = readingContext,
                startedAt = nowMillis()
            )
        )
    }

    fun regenerate(
        conversationId: String,
        assistantMessageId: String,
        reasoningLevel: AiReasoningLevel,
        readingContext: AiChatReadingContext?
    ) {
        startRun(
            ActiveRun(
                conversationId = conversationId,
                runId = newId("run"),
                assistantMessageId = newId("message"),
                kind = RunKind.REGENERATE,
                content = null,
                targetAssistantMessageId = assistantMessageId,
                reasoningLevel = reasoningLevel,
                readingContext = readingContext,
                startedAt = nowMillis()
            )
        )
    }

    fun stop(conversationId: String, runId: String) {
        val watch = synchronized(lock) {
            val run = runs[conversationId]?.takeIf {
                it.runId == runId && it.snapshot.state is AiChatRunState.Running
            } ?: return
            val job = run.job ?: return
            if (run.cancelIntent == null) {
                run.cancelIntent = CancelIntent.STOP
            }
            job.cancel()
            run to job
        }
        watch.second.invokeOnCompletion { removeRun(watch.first) }
    }

    fun confirmTool(conversationId: String, runId: String) {
        synchronized(lock) {
            val run = runs[conversationId]?.takeIf { it.runId == runId } ?: return
            val pending = run.pending ?: return
            if (run.snapshot.state !is AiChatRunState.AwaitingToolConfirmation) return
            run.pending = null
            run.snapshot = run.snapshot.copy(state = AiChatRunState.Running)
            val job = scope.launch(start = CoroutineStart.LAZY) {
                runContinuation(run, pending)
            }
            run.job = job
            publishLocked()
            job.start()
        }
    }

    fun rejectTool(conversationId: String, runId: String) {
        synchronized(lock) {
            val run = runs[conversationId]?.takeIf { it.runId == runId } ?: return
            val pending = run.pending ?: return
            if (run.snapshot.state !is AiChatRunState.AwaitingToolConfirmation) return
            run.pending = null
            run.snapshot = run.snapshot.copy(state = AiChatRunState.Running)
            val job = scope.launch(start = CoroutineStart.LAZY) {
                runRejection(run, pending)
            }
            run.job = job
            publishLocked()
            job.start()
        }
    }

    fun deleteConversation(conversationId: String) {
        val job = synchronized(lock) {
            if (conversationId in deleting) return
            deleting += conversationId
            publishDeletingLocked()
            val run = runs.remove(conversationId)
            if (run != null) {
                run.cancelIntent = CancelIntent.DELETE
                run.job?.cancel()
                publishLocked()
            }
            run?.job
        }
        scope.launch {
            job?.join()
            try {
                aiChatGateway.deleteConversation(conversationId)
                withTimeoutOrNull(1_000L) {
                    aiChatGateway.observeConversations().first { conversations ->
                        conversations.none { it.id == conversationId }
                    }
                }
            } catch (e: Exception) {
                _notices.tryEmit(
                    AiChatRunNotice(
                        conversationId = conversationId,
                        message = e.message ?: "Failed to delete chat"
                    )
                )
            } finally {
                synchronized(lock) {
                    deleting.remove(conversationId)
                    publishDeletingLocked()
                }
            }
        }
    }

    private fun startRun(run: ActiveRun) {
        synchronized(lock) {
            if (run.conversationId in deleting || runs.containsKey(run.conversationId)) return
            runs[run.conversationId] = run
            val job = scope.launch(start = CoroutineStart.LAZY) {
                runInitial(run)
            }
            run.job = job
            publishLocked()
            job.start()
        }
    }

    private suspend fun runInitial(run: ActiveRun) {
        val progress = AiChatRunExecutor.Progress(run.conversationId)
        var titleCandidate: TitleCandidate? = null
        try {
            val turn = prepareTurn(run, progress)
            titleCandidate = turn.titleCandidate
            val pending = try {
                executor.runInitial(
                    conversationId = run.conversationId,
                    request = turn.request,
                    parentMessageId = turn.parentMessageId,
                    progress = progress,
                    onProgress = { publishProgress(run, progress) }
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val message = "Stream interrupted: ${e.message ?: "unknown error"}"
                progress.failureMessage = message
                notify(run, message)
                settleRun(run, progress, RunEnd.FAILED, titleCandidate)
                return
            }
            if (pending == null) {
                settleRun(run, progress, RunEnd.COMPLETED, titleCandidate)
                return
            }
            currentCoroutineContext().ensureActive()
            if (!pauseForConfirmation(run, progress, pending)) {
                settleRun(run, progress, RunEnd.CANCELED, titleCandidate)
            }
        } catch (e: CancellationException) {
            settleRun(run, progress, RunEnd.CANCELED, resolveTitleCandidate(run, progress, titleCandidate))
            throw e
        } catch (e: Exception) {
            val message = e.message ?: "AI chat failed"
            progress.failureMessage = message
            notify(run, message)
            settleRun(run, progress, RunEnd.FAILED, resolveTitleCandidate(run, progress, titleCandidate))
        }
    }

    private fun resolveTitleCandidate(
        run: ActiveRun,
        progress: AiChatRunExecutor.Progress,
        current: TitleCandidate?
    ): TitleCandidate? {
        if (current != null) return current
        if (run.kind != RunKind.SEND || !progress.generateTitle) return null
        return run.content?.let { TitleCandidate(it, run.reasoningLevel) }
    }

    private suspend fun prepareTurn(
        run: ActiveRun,
        progress: AiChatRunExecutor.Progress
    ): PreparedTurn {
        aiChatGateway.getConversation(run.conversationId) ?: error("Chat not found")
        val selectedMessages = aiChatGateway.getSelectedMessages(run.conversationId)
        return when (run.kind) {
            RunKind.SEND -> {
                val content = run.content ?: error("Missing message")
                val history = selectedMessages.map { it.toPromptMessage() }
                val userMessage = aiChatGateway.saveMessage(
                    conversationId = run.conversationId,
                    role = AiMessageRole.USER,
                    parts = listOf(AiMessagePart.Text(content))
                )
                progress.parentMessageId = userMessage.id
                progress.generateTitle = history.none { it.role == AiMessageRole.ASSISTANT }
                val request = generationUseCase.buildRequest(
                    userContent = content,
                    history = history,
                    reasoningLevel = run.reasoningLevel,
                    conversationId = run.conversationId,
                    readingContext = run.readingContext
                )
                val titleCandidate = content.takeIf { progress.generateTitle }
                    ?.let { TitleCandidate(it, run.reasoningLevel) }
                PreparedTurn(
                    request = request,
                    parentMessageId = userMessage.id,
                    titleCandidate = titleCandidate
                )
            }
            RunKind.REGENERATE -> {
                val targetId = run.targetAssistantMessageId ?: error("Missing message")
                val target = selectedMessages.firstOrNull {
                    it.id == targetId && it.role == AiMessageRole.ASSISTANT
                } ?: error("Message not found")
                val parentId = target.parentMessageId ?: error("Missing parent message")
                val parent = selectedMessages.firstOrNull {
                    it.id == parentId && it.role == AiMessageRole.USER
                } ?: error("Message not found")
                progress.parentMessageId = parent.id
                val parentMessage = parent.toPromptMessage()
                val history = selectedMessages
                    .filter { it.createdAt < parent.createdAt }
                    .map { it.toPromptMessage() }
                val request = generationUseCase.buildRequest(
                    userContent = parentMessage.content,
                    history = history,
                    reasoningLevel = run.reasoningLevel,
                    conversationId = run.conversationId,
                    readingContext = run.readingContext
                )
                PreparedTurn(
                    request = request,
                    parentMessageId = parent.id,
                    titleCandidate = null
                )
            }
        }
    }

    private suspend fun runContinuation(run: ActiveRun, pending: PendingContinuation) {
        val progress = executor.resumeProgress(
            conversationId = run.conversationId,
            pending = pending.toolRun,
            thinkingElapsedMs = pending.thinkingElapsedMs
        )
        try {
            val nextPending = try {
                executor.runAfterConfirmation(
                    progress = progress,
                    pending = pending.toolRun,
                    onProgress = { publishProgress(run, progress) }
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                notify(run, e.message ?: "AI tool failed")
                settleRun(run, progress, RunEnd.CONTINUATION_FAILED)
                return
            }
            if (nextPending == null) {
                settleRun(run, progress, RunEnd.COMPLETED)
                return
            }
            currentCoroutineContext().ensureActive()
            if (!pauseForConfirmation(run, progress, nextPending)) {
                settleRun(run, progress, RunEnd.CANCELED)
            }
        } catch (e: CancellationException) {
            settleRun(run, progress, RunEnd.CANCELED)
            throw e
        } catch (e: Exception) {
            notify(run, e.message ?: "AI tool failed")
            settleRun(run, progress, RunEnd.CONTINUATION_FAILED)
        }
    }

    private suspend fun runRejection(run: ActiveRun, pending: PendingContinuation) {
        val progress = executor.resumeProgress(
            conversationId = run.conversationId,
            pending = pending.toolRun,
            thinkingElapsedMs = pending.thinkingElapsedMs
        )
        settleRun(
            run = run,
            progress = progress,
            end = RunEnd.REJECTED,
            rejectedParts = executor.buildRejectedParts(pending.toolRun)
        )
    }

    private fun pauseForConfirmation(
        run: ActiveRun,
        progress: AiChatRunExecutor.Progress,
        pending: PendingToolRun
    ): Boolean {
        val parts = partsOf(progress)
        return synchronized(lock) {
            if (runs[run.conversationId] !== run || run.cancelIntent != null) {
                return@synchronized false
            }
            run.pending = PendingContinuation(
                toolRun = pending,
                thinkingElapsedMs = progress.thinkingElapsedMs
            )
            run.job = null
            run.snapshot = run.snapshot.copy(
                state = AiChatRunState.AwaitingToolConfirmation(
                    title = pending.toolCalls.joinToString { it.name },
                    description = pending.toolTrace.toString().take(2000)
                ),
                parts = parts,
                thinkingDuration = progress.thinkingDuration
            )
            publishLocked()
            true
        }
    }

    private fun publishProgress(run: ActiveRun, progress: AiChatRunExecutor.Progress) {
        val parts = partsOf(progress)
        val duration = progress.thinkingDuration
        synchronized(lock) {
            if (runs[run.conversationId] !== run || run.cancelIntent != null) return
            run.snapshot = run.snapshot.copy(
                parts = parts,
                thinkingDuration = duration
            )
            publishLocked()
        }
    }

    private suspend fun settleRun(
        run: ActiveRun,
        progress: AiChatRunExecutor.Progress,
        end: RunEnd,
        titleCandidate: TitleCandidate? = null,
        rejectedParts: List<AiMessagePart>? = null
    ) {
        withContext(NonCancellable) {
            try {
                val cancelIntent = synchronized(lock) { run.cancelIntent }
                if (cancelIntent != CancelIntent.DELETE) {
                    val effectiveEnd = if (cancelIntent == CancelIntent.STOP) {
                        RunEnd.CANCELED
                    } else {
                        end
                    }
                    val parts = resolveParts(progress, effectiveEnd, rejectedParts)
                    val parentId = progress.parentMessageId
                    if (parentId != null && parts != null) {
                        runCatching {
                            saveAssistant(run, parentId, parts, progress.thinkingDuration)
                        }
                        if (titleCandidate != null) {
                            val assistantText = parts.textContent()
                            if (assistantText.isNotBlank()) {
                                launchTitle(run.conversationId, titleCandidate, assistantText)
                            }
                        }
                    }
                }
            } finally {
                removeRun(run)
            }
        }
    }

    private fun resolveParts(
        progress: AiChatRunExecutor.Progress,
        end: RunEnd,
        rejectedParts: List<AiMessagePart>?
    ): List<AiMessagePart>? {
        return when (end) {
            RunEnd.REJECTED -> rejectedParts
            RunEnd.COMPLETED,
            RunEnd.CANCELED,
            RunEnd.CONTINUATION_FAILED -> if (progress.fullText.isNotEmpty()) {
                partsOf(progress)
            } else {
                null
            }
            RunEnd.FAILED -> when {
                progress.fullText.isNotEmpty() -> partsOf(progress)
                else -> progress.failureMessage?.takeIf { it.isNotBlank() }?.let { error ->
                    generationUseCase.buildAssistantParts(
                        text = "请求失败：$error",
                        reasoning = progress.fullReasoning.toString(),
                        toolTrace = progress.toolTrace
                    )
                }
            }
        }
    }

    private suspend fun saveAssistant(
        run: ActiveRun,
        parentMessageId: String,
        parts: List<AiMessagePart>,
        thinkingDuration: Int
    ) {
        when (run.kind) {
            RunKind.SEND -> aiChatGateway.saveMessage(
                conversationId = run.conversationId,
                role = AiMessageRole.ASSISTANT,
                parts = parts,
                parentMessageId = parentMessageId,
                thinkingDuration = thinkingDuration,
                messageId = run.assistantMessageId
            )
            RunKind.REGENERATE -> aiChatGateway.saveRegeneratedMessage(
                conversationId = run.conversationId,
                role = AiMessageRole.ASSISTANT,
                parts = parts,
                parentMessageId = parentMessageId,
                thinkingDuration = thinkingDuration,
                messageId = run.assistantMessageId
            )
        }
    }

    private fun launchTitle(
        conversationId: String,
        candidate: TitleCandidate,
        assistantContent: String
    ) {
        scope.launch {
            val title = try {
                generationUseCase.generateTitle(
                    userContent = candidate.userContent,
                    assistantContent = assistantContent,
                    reasoningLevel = candidate.reasoningLevel,
                    conversationId = conversationId
                )
            } catch (_: Exception) {
                candidate.userContent.take(24)
            }
            if (title.isNotBlank()) {
                runCatching {
                    aiChatGateway.updateConversationTitle(conversationId, title)
                }
            }
        }
    }

    private fun partsOf(progress: AiChatRunExecutor.Progress): List<AiMessagePart> {
        return generationUseCase.buildAssistantParts(
            text = progress.fullText.toString(),
            reasoning = progress.fullReasoning.toString(),
            toolTrace = progress.toolTrace
        )
    }

    private fun removeRun(run: ActiveRun) {
        synchronized(lock) {
            if (runs[run.conversationId] === run) {
                runs.remove(run.conversationId)
                publishLocked()
            }
        }
    }

    private fun publishLocked() {
        _activeRuns.value = runs.mapValues { it.value.snapshot }
    }

    private fun publishDeletingLocked() {
        _deletingConversations.value = deleting.toSet()
    }

    private fun notify(run: ActiveRun, message: String) {
        _notices.tryEmit(AiChatRunNotice(run.conversationId, message))
    }

    private fun AiChatMessage.toPromptMessage(): AiChatPromptMessage {
        val parts = AiMessagePartJson.decode(partsJson)
        return AiChatPromptMessage(
            role = role,
            content = parts.textContent(),
            parts = parts,
            createdAt = createdAt
        )
    }

    private fun newId(prefix: String): String =
        "${prefix}_${Uuid.random().toString().replace("-", "")}"

    private enum class RunKind {
        SEND,
        REGENERATE
    }

    private enum class RunEnd {
        COMPLETED,
        FAILED,
        CONTINUATION_FAILED,
        REJECTED,
        CANCELED
    }

    private enum class CancelIntent {
        STOP,
        DELETE
    }

    private data class TitleCandidate(
        val userContent: String,
        val reasoningLevel: AiReasoningLevel
    )

    private data class PreparedTurn(
        val request: AiGenerateRequest,
        val parentMessageId: String,
        val titleCandidate: TitleCandidate?
    )

    private data class PendingContinuation(
        val toolRun: PendingToolRun,
        val thinkingElapsedMs: Long
    )

    private class ActiveRun(
        val conversationId: String,
        val runId: String,
        val assistantMessageId: String,
        val kind: RunKind,
        val content: String?,
        val targetAssistantMessageId: String?,
        val reasoningLevel: AiReasoningLevel,
        val readingContext: AiChatReadingContext?,
        val startedAt: Long
    ) {
        var snapshot: AiChatRunSnapshot = AiChatRunSnapshot(
            runId = runId,
            conversationId = conversationId,
            assistantMessageId = assistantMessageId,
            state = AiChatRunState.Running,
            parts = emptyList(),
            thinkingDuration = 0,
            startedAt = startedAt
        )
        var job: Job? = null
        var pending: PendingContinuation? = null
        var cancelIntent: CancelIntent? = null
    }
}
