package io.legado.app.ui.ai.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import io.legado.app.domain.model.AiMessagePart
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.widget.components.card.NormalCard
import io.legado.app.ui.widget.components.icon.AppIcon
import io.legado.app.ui.widget.components.text.AppText
import io.legado.app.ui.widget.components.text.LocalMarkdownContentUpdateListener
import io.legado.app.ui.widget.components.text.MarkdownBlock
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate

/**
 * Unified thinking/tool card.
 *
 * - Reasoning can expand while streaming
 * - Tool calls can opt out and expand only after a user click
 * - Auto-collapses when streaming ends
 * - Header: left icon + title (with reasoning duration) | right expand arrow
 * - Expanded streaming body follows the bottom unless the user scrolls away
 */
@Composable
fun AiThinkingCard(
    steps: List<AiThinkingStep>,
    isStreaming: Boolean,
    durationSeconds: Int = 0,
    modifier: Modifier = Modifier,
    autoExpandWhileStreaming: Boolean = true,
) {
    val hasTools = steps.any { it is AiThinkingStep.ToolStep }
    val hasReasoning = steps.any { it is AiThinkingStep.ReasoningStep }
    val baseTitle = when {
        hasTools && hasReasoning -> "思考与工具"
        hasTools -> "工具调用"
        isStreaming -> "思考中"
        else -> "思考"
    }
    val headerIcon = if (hasTools) Icons.Default.Build else Icons.Default.AutoAwesome

    // Live timer while streaming (fallback before first content token arrives).
    // Only reasoning cards display a duration, so tool cards stay idle.
    var liveSeconds by remember { mutableIntStateOf(0) }
    LaunchedEffect(isStreaming, durationSeconds, hasReasoning) {
        if (!hasReasoning || !isStreaming || durationSeconds > 0) return@LaunchedEffect
        liveSeconds = 0
        while (true) {
            delay(1000)
            liveSeconds++
        }
    }
    val displaySeconds = if (durationSeconds > 0) durationSeconds else liveSeconds
    val showTime = hasReasoning && displaySeconds > 0
    val title = if (showTime) "$baseTitle · ${displaySeconds}s" else baseTitle

    // Tool cards disable this so only an explicit user click can expand them.
    var expanded by remember {
        mutableStateOf(isStreaming && autoExpandWhileStreaming)
    }
    LaunchedEffect(isStreaming, autoExpandWhileStreaming) {
        if (autoExpandWhileStreaming) {
            expanded = isStreaming
        }
    }

    AiThinkingCardShell(
        title = title,
        icon = headerIcon,
        expanded = expanded,
        onToggle = { expanded = !expanded },
        modifier = modifier
    ) {
        AiThinkingCardBody(
            steps = steps,
            expanded = expanded,
            isStreaming = isStreaming
        )
    }
}

@Composable
private fun AiThinkingCardShell(
    title: String,
    icon: ImageVector,
    expanded: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    NormalCard(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onToggle)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AppIcon(
                imageVector = icon,
                contentDescription = null,
                tint = LegadoTheme.colorScheme.onSurface,
                modifier = Modifier.size(14.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            AppText(
                text = title,
                style = LegadoTheme.typography.labelSmallEmphasized,
                color = LegadoTheme.colorScheme.onSurface,
                maxLines = 1
            )
            Spacer(modifier = Modifier.weight(1f))
            AppIcon(
                imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                tint = LegadoTheme.colorScheme.onSurfaceVariant
            )
        }
        content()
    }
}

@Composable
private fun AiThinkingCardBody(
    steps: List<AiThinkingStep>,
    expanded: Boolean,
    isStreaming: Boolean,
) {
    val scrollState = rememberScrollState()
    var followBottom by remember { mutableStateOf(true) }
    var autoScrolling by remember { mutableStateOf(false) }

    LaunchedEffect(expanded, isStreaming) {
        if (expanded && isStreaming) {
            followBottom = true
        }
    }

    if (expanded && isStreaming) {
        // Stop following as soon as the user scrolls away; resume at the bottom.
        LaunchedEffect(scrollState) {
            snapshotFlow {
                Triple(
                    scrollState.isScrollInProgress,
                    scrollState.canScrollForward,
                    autoScrolling
                )
            }.collect { (isScrolling, canScrollForward, isAutoScrolling) ->
                if (isAutoScrolling) return@collect
                if (isScrolling) {
                    if (canScrollForward) {
                        followBottom = false
                    }
                } else if (!canScrollForward) {
                    followBottom = true
                }
            }
        }

        // Conflate rapid streaming layout updates into the latest scroll target.
        LaunchedEffect(scrollState) {
            snapshotFlow {
                ThinkingScrollRequest(
                    followBottom = followBottom,
                    maxValue = scrollState.maxValue
                )
            }.conflate().collect { request ->
                if (!request.followBottom) return@collect
                autoScrolling = true
                try {
                    scrollState.scrollTo(request.maxValue)
                } finally {
                    autoScrolling = false
                }
            }
        }
    }

    val contentUpdateListener = LocalMarkdownContentUpdateListener.current
    val forwardedContentUpdateListener: (() -> Unit)? = remember(
        contentUpdateListener,
        scrollState
    ) {
        if (contentUpdateListener == null) {
            null
        } else {
            {
                if (scrollState.maxValue == 0) {
                    contentUpdateListener()
                }
            }
        }
    }

    AnimatedVisibility(
        visible = expanded,
        enter = expandVertically(),
        exit = shrinkVertically()
    ) {
        CompositionLocalProvider(
            LocalMarkdownContentUpdateListener provides forwardedContentUpdateListener
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 400.dp)
                    .verticalScroll(scrollState)
            ) {
                steps.forEach { step ->
                    when (step) {
                        is AiThinkingStep.ReasoningStep -> {
                            MarkdownBlock(
                                content = step.text,
                                style = LegadoTheme.typography.bodySmall.copy(
                                    color = LegadoTheme.colorScheme.onSurfaceVariant
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp)
                            )
                        }
                        is AiThinkingStep.ToolStep -> {
                            ToolStepContent(tool = step.tool)
                        }
                    }
                }
            }
        }
    }
}

private data class ThinkingScrollRequest(
    val followBottom: Boolean,
    val maxValue: Int,
)

@Composable
private fun ToolStepContent(tool: AiMessagePart.Tool) {
    val content = remember(tool.input, tool.output) {
        buildToolContent(tool)
    }
    val hasContent = content.isNotBlank()

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AppText(
                text = tool.toolName,
                style = LegadoTheme.typography.labelSmall,
                color = LegadoTheme.colorScheme.onSurfaceVariant
            )
            if (!hasContent) {
                Spacer(modifier = Modifier.width(6.dp))
                AppText(
                    text = "· 无输出",
                    style = LegadoTheme.typography.labelSmall,
                    color = LegadoTheme.colorScheme.outline
                )
            }
        }
        if (hasContent) {
            MarkdownBlock(
                content = content,
                style = LegadoTheme.typography.bodySmall.copy(
                    color = LegadoTheme.colorScheme.onSurfaceVariant
                ),
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

private fun buildToolContent(tool: AiMessagePart.Tool): String = buildString {
    if (tool.input.isNotBlank()) {
        append("**输入:**\n")
        append(tool.input)
        if (tool.output.isNotBlank()) append("\n\n")
    }
    if (tool.output.isNotBlank()) {
        append("**结果:**\n")
        append(tool.output)
    }
}
