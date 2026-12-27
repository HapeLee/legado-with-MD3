package io.legado.app.domain.usecase

import io.legado.app.data.entities.AiArtifact
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.domain.gateway.AiArtifactGateway
import io.legado.app.domain.gateway.AiProfileGateway
import io.legado.app.domain.gateway.AiStreamEvent
import io.legado.app.domain.model.AiGenerateRequest
import io.legado.app.domain.model.AiMessage
import io.legado.app.domain.model.AiMessageRole
import io.legado.app.domain.model.AiReasoningLevel
import io.legado.app.domain.model.AiTaskPresetConfig
import io.legado.app.domain.model.AiTaskType
import io.legado.app.domain.model.AiToolContext
import io.legado.app.utils.MD5Utils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn

enum class ReaderAiInsightKind(val taskType: String) {
    RecapPreviousChapters(AiTaskType.RECAP_PREVIOUS_CHAPTERS),
    ChapterCharacters(AiTaskType.CHAPTER_CHARACTERS),
    ChapterForeshadowing(AiTaskType.CHAPTER_FORESHADOWING),
}

/**
 * 阅读页快捷 AI 洞察任务（前情回顾 / 本章人物 / 伏笔与细节解析）。
 *
 * 提示词优先读取用户在「提示词设置」中保存的自定义模板，未自定义时自动回退到内置默认提示词；
 * 模型优先使用当前任务的预设模型，未单独建项时回退到摘要 / 对话 / 翻译的默认模型，做到点击即用。
 * 输出自动缓存到 [AiArtifact]，提示词或正文变更、或显式要求重新生成时自动失效重算。
 */
class GenerateReaderAiInsightUseCase(
    private val aiProfileGateway: AiProfileGateway,
    private val aiToolAwareGenerationUseCase: AiToolAwareGenerationUseCase,
    private val aiArtifactGateway: AiArtifactGateway,
    private val aiTaskManager: AiTaskManager,
) {

    sealed interface StreamEvent {
        data class Content(val text: String) : StreamEvent
        data class Reasoning(val text: String) : StreamEvent
        data class Done(val text: String, val reasoning: String) : StreamEvent
    }

    fun observeTask(
        bookUrl: String,
        kind: ReaderAiInsightKind,
        chapterIndex: Int,
    ) = aiTaskManager.observeBookTask(
        bookUrl = bookUrl,
        taskType = kind.taskType,
        chapterIndex = chapterIndex,
    )

    suspend fun start(
        book: Book,
        bookChapter: BookChapter,
        kind: ReaderAiInsightKind,
        userContent: String,
        defaultPrompt: String,
        reasoningLevel: AiReasoningLevel = AiReasoningLevel.AUTO,
        forceRegenerate: Boolean = false,
    ): String {
        val trimmedContent = userContent.trim()
        require(trimmedContent.isNotEmpty()) { "Insight input content is empty" }
        val preset = resolvePreset(kind, defaultPrompt)
            ?: error("No AI model configured")
        val contentHash = MD5Utils.md5Encode(trimmedContent)
        val promptHash = MD5Utils.md5Encode(
            preset.promptTemplate + AiToolAwareGenerationUseCase.CACHE_PROMPT_VERSION,
        )
        val cachedOutput = if (!forceRegenerate) {
            aiArtifactGateway.getCachedArtifact(
                bookUrl = book.bookUrl,
                chapterIndex = bookChapter.index,
                taskType = kind.taskType,
                contentHash = contentHash,
                promptHash = promptHash,
                modelProfileId = preset.model.id,
            )?.output?.takeIf { it.isNotBlank() }
        } else {
            null
        }
        val now = System.currentTimeMillis()
        val artifact = AiArtifact(
            id = "${book.bookUrl}_${bookChapter.index}_${kind.taskType}_${contentHash}_${preset.model.id}",
            taskType = kind.taskType,
            bookUrl = book.bookUrl,
            chapterIndex = bookChapter.index,
            contentHash = contentHash,
            promptHash = promptHash,
            modelProfileId = preset.model.id,
            createdAt = now,
            updatedAt = now,
        )
        return aiTaskManager.submit(artifact) {
            if (cachedOutput != null) {
                appendContent(cachedOutput)
                return@submit cachedOutput
            }
            var output = ""
            executeStream(
                book = book,
                bookChapter = bookChapter,
                kind = kind,
                preset = preset,
                userContent = trimmedContent,
                contentHash = contentHash,
                promptHash = promptHash,
                reasoningLevel = reasoningLevel,
            ).collect { event ->
                when (event) {
                    is StreamEvent.Content -> appendContent(event.text)
                    is StreamEvent.Reasoning -> appendReasoning(event.text)
                    is StreamEvent.Done -> output = event.text
                }
            }
            output.ifBlank { error("AI returned an empty response") }
        }
    }

    private fun executeStream(
        book: Book,
        bookChapter: BookChapter,
        kind: ReaderAiInsightKind,
        preset: AiTaskPresetConfig,
        userContent: String,
        contentHash: String,
        promptHash: String,
        reasoningLevel: AiReasoningLevel,
    ): Flow<StreamEvent> = flow {

        val contentBuilder = StringBuilder()
        val reasoningBuilder = StringBuilder()
        val toolContext = AiToolContext(
            bookUrl = book.bookUrl,
            bookName = book.name,
            chapterIndex = bookChapter.index,
            chapterTitle = bookChapter.title,
        )
        try {
            aiToolAwareGenerationUseCase.generateStream(
                AiGenerateRequest(
                    model = preset.model,
                    messages = listOf(
                        AiMessage(AiMessageRole.SYSTEM, preset.promptTemplate),
                        AiMessage(AiMessageRole.USER, userContent),
                    ),
                    params = preset.params.copy(
                        reasoningLevel = reasoningLevel.takeUnless { it == AiReasoningLevel.AUTO }
                            ?: preset.params.reasoningLevel,
                    ),
                    toolContext = toolContext,
                ),
            ).collect { event ->
                when (event) {
                    is AiStreamEvent.Content -> {
                        contentBuilder.append(event.text)
                        emit(StreamEvent.Content(event.text))
                    }

                    is AiStreamEvent.Reasoning -> {
                        reasoningBuilder.append(event.text)
                        emit(StreamEvent.Reasoning(event.text))
                    }

                    is AiStreamEvent.ToolCallDelta -> Unit
                }
            }
        } catch (error: CancellationException) {
            throw error
        }

        val result = contentBuilder.toString().trim()
            .ifEmpty { error("AI returned an empty response") }
        val reasoning = reasoningBuilder.toString()
        val now = System.currentTimeMillis()
        aiArtifactGateway.upsertArtifact(
            AiArtifact(
                id = "${book.bookUrl}_${bookChapter.index}_${kind.taskType}_${contentHash}_${preset.model.id}",
                taskType = kind.taskType,
                bookUrl = book.bookUrl,
                chapterIndex = bookChapter.index,
                contentHash = contentHash,
                promptHash = promptHash,
                modelProfileId = preset.model.id,
                status = AiArtifact.STATUS_SUCCESS,
                output = result,
                createdAt = now,
                updatedAt = now,
            ),
        )
        emit(StreamEvent.Done(result, reasoning))
    }.flowOn(Dispatchers.IO)

    private suspend fun resolvePreset(
        kind: ReaderAiInsightKind,
        defaultPrompt: String,
    ): AiTaskPresetConfig? {
        val dedicated = aiProfileGateway.getTaskPreset(kind.taskType)
        if (dedicated != null) {
            return if (dedicated.promptTemplate.isBlank()) {
                dedicated.copy(promptTemplate = defaultPrompt)
            } else {
                dedicated
            }
        }
        val fallback = aiProfileGateway.getTaskPreset(AiTaskType.SUMMARIZE_CHAPTER)
            ?: aiProfileGateway.getTaskPreset(AiTaskType.CHAT)
            ?: aiProfileGateway.getTaskPreset(AiTaskType.TRANSLATE_CHAPTER)
            ?: return null
        return fallback.copy(
            taskType = kind.taskType,
            promptTemplate = defaultPrompt,
        )
    }
}
