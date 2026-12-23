package io.legado.app.domain.usecase

import io.legado.app.domain.model.AiGenerateRequest
import io.legado.app.domain.model.AiMessagePart
import io.legado.app.domain.model.AiToolApprovalState
import kotlinx.coroutines.CancellationException

internal class AiChatRunExecutor(
    private val generationUseCase: AiChatGenerationUseCase,
    private val nowMillis: () -> Long = System::currentTimeMillis
) {
    class Progress(val conversationId: String) {
        var parentMessageId: String? = null
        var request: AiGenerateRequest? = null
        val fullText = StringBuilder()
        val fullReasoning = StringBuilder()
        var toolTrace = ToolTraceBuilder()
        var thinkingStartedAt = 0L
        var thinkingElapsedMs = 0L
        var thinkingDuration = 0
        var assistantTextStart = 0
        var round = 0
        var failureMessage: String? = null
        var generateTitle = false
    }

    fun resumeProgress(
        conversationId: String,
        pending: PendingToolRun,
        thinkingElapsedMs: Long
    ): Progress = Progress(conversationId).apply {
        parentMessageId = pending.parentMessageId
        request = pending.request
        fullText.append(pending.fullText)
        fullReasoning.append(pending.fullReasoning)
        toolTrace = pending.toolTrace
        assistantTextStart = pending.assistantTextStart
        round = pending.round
        this.thinkingElapsedMs = thinkingElapsedMs
        this.thinkingDuration = (thinkingElapsedMs / 1000L).toInt()
    }

    suspend fun runInitial(
        conversationId: String,
        request: AiGenerateRequest,
        parentMessageId: String,
        progress: Progress,
        onProgress: suspend () -> Unit
    ): PendingToolRun? {
        progress.parentMessageId = parentMessageId
        progress.request = request
        collectStream(request, progress, onProgress)
        return continueToolRounds(progress, onProgress)
    }

    suspend fun runAfterConfirmation(
        progress: Progress,
        pending: PendingToolRun,
        onProgress: suspend () -> Unit
    ): PendingToolRun? {
        val request = progress.request ?: error("Missing AI request")
        val followUpRequest = try {
            generationUseCase.executeToolCalls(
                request = request,
                assistantContent = progress.fullText.substring(progress.assistantTextStart),
                toolTrace = progress.toolTrace,
                toolCalls = pending.toolCalls,
                onToolTraceUpdate = onProgress
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val failure = "工具执行失败：${e.message?.takeIf { it.isNotBlank() } ?: "unknown error"}"
            val pendingIds = pending.toolCalls.mapTo(mutableSetOf()) { it.id }
            progress.toolTrace.pendingToolCalls()
                .filter { it.id in pendingIds }
                .forEach { progress.toolTrace.appendResult(it.id, failure) }
            throw e
        }
        progress.request = followUpRequest
        progress.round = pending.round + 1
        progress.assistantTextStart = progress.fullText.length
        collectStream(followUpRequest, progress, onProgress)
        return continueToolRounds(progress, onProgress)
    }

    fun buildRejectedParts(pending: PendingToolRun): List<AiMessagePart> {
        val rejectionText = "工具调用已被你拒绝，我不会执行这些操作。还需要我继续帮你做什么？"
        val assistantText = buildString {
            pending.fullText.trim().takeIf { it.isNotBlank() }?.let {
                append(it)
                append("\n\n")
            }
            append(rejectionText)
        }
        val deniedCallIds = pending.toolCalls.mapTo(mutableSetOf()) { it.id }
        val deniedToolParts = pending.toolTrace.toParts().map { part ->
            if (part is AiMessagePart.Tool &&
                part.toolCallId in deniedCallIds &&
                part.output.isBlank()
            ) {
                part.copy(
                    output = "用户拒绝执行此工具调用。",
                    approvalState = AiToolApprovalState.DENIED
                )
            } else {
                part
            }
        }
        val reasoning = pending.fullReasoning.takeIf { it.isNotBlank() }
        return buildList {
            reasoning?.let { add(AiMessagePart.Reasoning(it)) }
            add(AiMessagePart.Text(assistantText))
            addAll(deniedToolParts)
        }
    }

    private suspend fun collectStream(
        request: AiGenerateRequest,
        progress: Progress,
        onProgress: suspend () -> Unit
    ) {
        try {
            generationUseCase.collectStream(
                request = request,
                toolTrace = progress.toolTrace,
                onContent = { delta ->
                    finishThinkingSegment(progress)
                    progress.fullText.append(delta)
                    onProgress()
                },
                onReasoning = { delta ->
                    if (progress.thinkingStartedAt == 0L) {
                        progress.thinkingStartedAt = nowMillis()
                    }
                    progress.fullReasoning.append(delta)
                    onProgress()
                },
                onToolTraceUpdate = {
                    finishThinkingSegment(progress)
                    onProgress()
                }
            )
        } finally {
            finishThinkingSegment(progress)
        }
    }

    private fun finishThinkingSegment(progress: Progress) {
        val startedAt = progress.thinkingStartedAt
        if (startedAt <= 0L) return
        progress.thinkingElapsedMs += (nowMillis() - startedAt).coerceAtLeast(0L)
        progress.thinkingStartedAt = 0L
        progress.thinkingDuration = (progress.thinkingElapsedMs / 1000L).toInt()
    }

    private suspend fun continueToolRounds(
        progress: Progress,
        onProgress: suspend () -> Unit
    ): PendingToolRun? {
        while (true) {
            val toolCalls = progress.toolTrace.pendingToolCalls()
            if (toolCalls.isEmpty()) return null
            if (toolCalls.any { generationUseCase.requiresConfirmation(it.name) }) {
                return PendingToolRun(
                    conversationId = progress.conversationId,
                    request = progress.request ?: error("Missing AI request"),
                    fullText = progress.fullText.toString(),
                    fullReasoning = progress.fullReasoning.toString(),
                    toolTrace = progress.toolTrace,
                    toolCalls = toolCalls,
                    assistantTextStart = progress.assistantTextStart,
                    round = progress.round,
                    parentMessageId = progress.parentMessageId
                )
            }
            val nextRequest = generationUseCase.executeToolCalls(
                request = progress.request ?: error("Missing AI request"),
                assistantContent = progress.fullText.substring(progress.assistantTextStart),
                toolTrace = progress.toolTrace,
                toolCalls = toolCalls,
                onToolTraceUpdate = onProgress
            )
            progress.request = nextRequest
            progress.round += 1
            progress.assistantTextStart = progress.fullText.length
            collectStream(nextRequest, progress, onProgress)
        }
    }
}
