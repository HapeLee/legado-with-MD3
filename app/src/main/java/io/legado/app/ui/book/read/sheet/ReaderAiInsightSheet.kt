package io.legado.app.ui.book.read.sheet

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.domain.model.AiMessagePart
import io.legado.app.domain.model.AiMessageRole
import io.legado.app.domain.usecase.ReaderAiInsightKind
import io.legado.app.ui.ai.AiReasoningLevelSection
import io.legado.app.ui.ai.chat.AiChatMessageUi
import io.legado.app.ui.ai.chat.AiGeneratedMessageContent
import io.legado.app.ui.book.read.ReadBookIntent
import io.legado.app.ui.book.read.ReaderAiInsightUiState
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.widget.components.button.series.SmallPlainButton
import io.legado.app.ui.widget.components.button.series.SmallTonalButton
import io.legado.app.ui.widget.components.card.NormalCard
import io.legado.app.ui.widget.components.modalBottomSheet.AppModalBottomSheet
import io.legado.app.ui.widget.components.progressIndicator.AppCircularProgressIndicator
import io.legado.app.ui.widget.components.text.AppText
import io.legado.app.utils.toastOnUi
import kotlinx.collections.immutable.toImmutableList

@Composable
fun ReaderAiInsightSheet(
    show: Boolean,
    state: ReaderAiInsightUiState,
    onIntent: (ReadBookIntent) -> Unit,
    onDismissRequest: () -> Unit,
) {
    val context = LocalContext.current
    val kindTitle = stringResource(
        when (state.kind) {
            ReaderAiInsightKind.RecapPreviousChapters -> R.string.ai_recap_previous_chapters
            ReaderAiInsightKind.ChapterCharacters -> R.string.ai_chapter_characters
            ReaderAiInsightKind.ChapterForeshadowing -> R.string.ai_chapter_foreshadowing
        },
    )
    val sheetTitle = if (state.chapterTitle.isNotBlank()) {
        "$kindTitle · ${state.chapterTitle}"
    } else {
        kindTitle
    }
    val loadingText = stringResource(
        when (state.kind) {
            ReaderAiInsightKind.RecapPreviousChapters -> R.string.ai_recap_previous_chapters_loading
            ReaderAiInsightKind.ChapterCharacters -> R.string.ai_chapter_characters_loading
            ReaderAiInsightKind.ChapterForeshadowing -> R.string.ai_chapter_foreshadowing_loading
        },
    )

    AppModalBottomSheet(
        show = show,
        onDismissRequest = onDismissRequest,
        title = sheetTitle,
    ) {
        AiReasoningLevelSection(
            level = state.reasoningLevel,
            enabled = !state.isLoading,
            onLevelChange = { onIntent(ReadBookIntent.SetReaderAiInsightReasoningLevel(it)) },
        )
        when {
            state.errorMessage != null -> {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    AppText(
                        text = state.errorMessage,
                        color = LegadoTheme.colorScheme.error,
                    )
                    Spacer(Modifier.height(16.dp))
                    SmallTonalButton(
                        onClick = { onIntent(ReadBookIntent.RetryReaderAiInsight(forceRegenerate = true)) },
                        text = stringResource(R.string.retry),
                    )
                }
            }

            state.content.isNotBlank() || state.reasoningText.isNotBlank() -> {
                NormalCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 480.dp)
                        .verticalScroll(rememberScrollState()),
                    containerColor = LegadoTheme.colorScheme.surfaceContainerHigh,
                ) {
                    AiGeneratedMessageContent(
                        isUser = false,
                        isAssistant = true,
                        isStreaming = state.isLoading,
                        message = state.toAiChatMessage(),
                        showHeader = false,
                        reasoningAutoExpandWhileStreaming = false,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                    )
                }
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                ) {
                    SmallPlainButton(
                        onClick = {
                            val clipboard = context.getSystemService(ClipboardManager::class.java)
                            clipboard?.setPrimaryClip(
                                ClipData.newPlainText(kindTitle, state.content),
                            )
                            context.toastOnUi(R.string.ai_result_copied)
                        },
                        enabled = state.content.isNotBlank(),
                        icon = Icons.Default.ContentCopy,
                        text = stringResource(R.string.copy_text),
                    )
                    SmallPlainButton(
                        onClick = {
                            onIntent(ReadBookIntent.RetryReaderAiInsight(forceRegenerate = true))
                        },
                        enabled = !state.isLoading,
                        icon = Icons.Default.Refresh,
                        text = stringResource(R.string.ai_result_regenerate),
                    )
                    SmallTonalButton(
                        onClick = {
                            onDismissRequest()
                            onIntent(ReadBookIntent.OpenAiChat)
                        },
                        icon = Icons.AutoMirrored.Filled.Chat,
                        text = stringResource(R.string.ai_result_continue_chat),
                    )
                }
            }

            state.isLoading -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(240.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        AppCircularProgressIndicator()
                        Spacer(Modifier.height(16.dp))
                        AppText(
                            text = loadingText,
                            color = LegadoTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

private fun ReaderAiInsightUiState.toAiChatMessage(): AiChatMessageUi {
    val parts = buildList {
        if (reasoningText.isNotBlank()) {
            add(AiMessagePart.Reasoning(reasoningText))
        }
        if (content.isNotBlank()) {
            add(AiMessagePart.Text(content))
        }
    }.toImmutableList()
    return AiChatMessageUi(
        id = "read_ai_insight_${kind.taskType}",
        role = AiMessageRole.ASSISTANT,
        parts = parts,
        content = content,
        reasoning = reasoningText.ifBlank { null },
        toolTrace = null,
        thinkingDuration = thinkingDuration,
        createdAt = System.currentTimeMillis(),
    )
}
