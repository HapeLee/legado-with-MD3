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
import io.legado.app.domain.model.AiToolApprovalState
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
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

    /** 最近保存失败的 assistantMessageId，按会话记录，供 UI 清理未落库的流式交接消息 */
    private val _failedSaveMessageIds = MutableStateFlow<Map<String, String>>(emptyMap())
    val failedSaveMessageIds: StateFlow<Map<String, String>> =
        _failedSaveMessageIds.asStateFlow()

    private val _notices = MutableStateFlow<Map<String, List<AiChatRunNotice>>>(emptyMap())
    val notices: StateFlow<Map<String, List<AiChatRunNotice>>> = _notices.asStateFlow()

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
            val run = runs[conversationId]?.takeIf { it.runId == runId } ?: return
            when (run.snapshot.state) {
                is AiChatRunState.Running -> {
                    val job = run.job ?: return
                    if (run.cancelIntent == null) {
                        run.cancelIntent = CancelIntent.STOP
                    }
                    job.cancel()
                    run to job
                }
                is AiChatRunState.AwaitingToolConfirmation -> {
                    val pending = run.pending
                    run.pending = null
                    if (run.cancelIntent == null) {
                        run.cancelIntent = CancelIntent.STOP
                    }
                    val job = scope.launch(start = CoroutineStart.LAZY) {
                        settleStoppedAwaiting(run, pending)
                    }
                    run.job = job
                    run.snapshot = run.snapshot.copy(state = AiChatRunState.Running)
                    publishLocked()
                    job.start()
                    run to job
                }
            }
        }
        watch.second.invokeOnCompletion { removeRun(watch.first) }
    }

    private suspend fun settleStoppedAwaiting(
        run: ActiveRun,
        pending: PendingContinuation?
    ) {
        if (pending == null) {
            removeRun(run)
            return
        }
        val progress = executor.resumeProgress(
            conversationId = run.conversationId,
            pending = pending.toolRun,
            thinkingElapsedMs = pending.thinkingElapsedMs
        )
        settleRun(run, progress, RunEnd.CANCELED)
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
                enqueueNotice(conversationId, e.message ?: "Failed to delete chat")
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
                settleFailure(run, progress, message, RunEnd.FAILED, titleCandidate)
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
            val message = e.message?.takeIf { it.isNotBlank() } ?: "AI chat failed"
            settleFailure(
                run = run,
                progress = progress,
                message = message,
                end = RunEnd.FAILED,
                titleCandidate = resolveTitleCandidate(run, progress, titleCandidate)
            )
        }
    }

    private suspend fun settleFailure(
        run: ActiveRun,
        progress: AiChatRunExecutor.Progress,
        message: String,
        end: RunEnd,
        titleCandidate: TitleCandidate? = null
    ) {
        progress.failureMessage = message
        notify(run, message)
        settleRun(run, progress, end, titleCandidate)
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
                val message = e.message?.takeIf { it.isNotBlank() } ?: "AI tool failed"
                settleFailure(run, progress, message, RunEnd.CONTINUATION_FAILED)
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
            val message = e.message?.takeIf { it.isNotBlank() } ?: "AI tool failed"
            settleFailure(run, progress, message, RunEnd.CONTINUATION_FAILED)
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
                        val saveError = try {
                            saveAssistant(run, parentId, parts, progress.thinkingDuration)
                            null
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            e
                        }
                        if (saveError != null) {
                            val reason = saveError.message?.takeIf { it.isNotBlank() }
                                ?: "未知错误"
                            _failedSaveMessageIds.update {
                                it + (run.conversationId to run.assistantMessageId)
                            }
                            enqueueNotice(run.conversationId, "消息保存失败：$reason")
                        } else if (titleCandidate != null && progress.fullText.isNotBlank()) {
                            launchTitle(
                                run.conversationId,
                                titleCandidate,
                                progress.fullText.toString()
                            )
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
            RunEnd.COMPLETED -> if (progress.fullText.isNotEmpty()) {
                partsOf(progress)
            } else {
                null
            }
            RunEnd.CANCELED -> canceledParts(progress)
            RunEnd.FAILED -> failureParts(progress, "AI chat failed")
            RunEnd.CONTINUATION_FAILED -> failureParts(progress, "AI tool failed")
        }
    }

    private fun canceledParts(progress: AiChatRunExecutor.Progress): List<AiMessagePart>? {
        if (progress.fullText.isEmpty()) return null
        return partsOf(progress).map { part ->
            if (part is AiMessagePart.Tool && part.approvalState == AiToolApprovalState.PENDING) {
                part.copy(
                    output = "用户已停止本次请求，此工具调用未执行。",
                    approvalState = AiToolApprovalState.DENIED
                )
            } else {
                part
            }
        }
    }

    private fun failureParts(
        progress: AiChatRunExecutor.Progress,
        fallbackMessage: String
    ): List<AiMessagePart> {
        val failure = progress.failureMessage?.takeIf { it.isNotBlank() } ?: fallbackMessage
        val failureText = "请求失败：$failure"
        val text = progress.fullText.toString()
        val combinedText = if (text.isBlank()) {
            failureText
        } else {
            "$text\n\n$failureText"
        }
        return generationUseCase.buildAssistantParts(
            text = combinedText,
            reasoning = progress.fullReasoning.toString(),
            toolTrace = progress.toolTrace
        )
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
        enqueueNotice(run.conversationId, message)
    }

    private fun enqueueNotice(conversationId: String, message: String) {
        val notice = AiChatRunNotice(
            id = newId("notice"),
            conversationId = conversationId,
            message = message
        )
        synchronized(lock) {
            val current = _notices.value
            _notices.value = current +
                (conversationId to (current[conversationId].orEmpty() + notice))
        }
    }

    fun acknowledgeNotice(conversationId: String, noticeId: String) {
        synchronized(lock) {
            val current = _notices.value
            val conversationNotices = current[conversationId] ?: return
            val remaining = conversationNotices.filterNot { it.id == noticeId }
            if (remaining.size == conversationNotices.size) return
            _notices.value = if (remaining.isEmpty()) {
                current - conversationId
            } else {
                current + (conversationId to remaining)
            }
        }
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
