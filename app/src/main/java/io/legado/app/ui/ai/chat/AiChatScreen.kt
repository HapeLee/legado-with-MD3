package io.legado.app.ui.ai.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.HourglassEmpty
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.onSizeChanged
import android.content.ClipData
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.legado.app.R
import io.legado.app.domain.model.AiChatReadingContext
import io.legado.app.domain.model.AiMessageRole
import io.legado.app.domain.model.AiReasoningLevel
import io.legado.app.ui.ai.AiReasoningLevelButton
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.widget.components.AppScaffold
import io.legado.app.ui.widget.components.AppTextField
import io.legado.app.ui.widget.components.alert.AppAlertDialog
import io.legado.app.ui.widget.components.button.series.MediumTonalButton
import io.legado.app.ui.widget.components.button.series.SmallPlainButton
import io.legado.app.ui.widget.components.card.GlassCard
import io.legado.app.ui.widget.components.card.NormalCard
import io.legado.app.ui.widget.components.text.AppText
import io.legado.app.ui.widget.components.text.LocalMarkdownContentUpdateListener
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

@Composable
fun AiChatRouteScreen(
    readingContext: AiChatReadingContext? = null,
    onBackClick: () -> Unit,
    onOpenBookInfo: (AiChatBookResultUi) -> Unit,
    viewModel: AiChatViewModel = koinViewModel()
) {
    LaunchedEffect(readingContext) {
        viewModel.onIntent(AiChatIntent.SetReadingContext(readingContext))
    }
    AiChatScreen(
        state = viewModel.uiState.collectAsStateWithLifecycle().value,
        effects = viewModel.effects,
        onIntent = viewModel::onIntent,
        onBackClick = onBackClick,
        onOpenBookInfo = onOpenBookInfo
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiChatScreen(
    state: AiChatUiState,
    effects: Flow<AiChatEffect>,
    onIntent: (AiChatIntent) -> Unit,
    onBackClick: () -> Unit,
    onOpenBookInfo: (AiChatBookResultUi) -> Unit
) {
    val snackbarHostState = remember { SnackbarHostState() }
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboard.current
    var draft by rememberSaveable { mutableStateOf("") }
    val listState = rememberLazyListState()
    val density = LocalDensity.current
    var topOverlayHeightPx by remember { mutableIntStateOf(0) }
    var bottomControlsHeightPx by remember { mutableIntStateOf(0) }
    var errorDialogMessage by rememberSaveable { mutableStateOf<String?>(null) }
    val snackbarActionLabel = stringResource(R.string.details)
    val errorDialogTitle = stringResource(R.string.error_details)
    val currentConversation = state.conversations.firstOrNull {
        it.id == state.currentConversationId
    } ?: state.conversations.firstOrNull { it.isSelected }
    val conversationTitle = currentConversation?.title?.takeIf { it.isNotBlank() }
        ?: stringResource(R.string.ai_chat)
    val modelName = currentConversation?.modelName?.takeIf { it.isNotBlank() }
        ?: stringResource(R.string.ai_select_model)
    val assistantLabel = when {
        currentConversation == null -> ""
        currentConversation.providerName.isNotBlank() &&
            currentConversation.modelName.isNotBlank() -> {
            "${currentConversation.providerName} ${currentConversation.modelName}"
        }

        currentConversation.modelName.isNotBlank() -> currentConversation.modelName
        else -> ""
    }
    val generationGradientProgress = if (state.isSending) {
        val transition = androidx.compose.animation.core.rememberInfiniteTransition(
            label = "AiChatGeneratingGradient"
        )
        val progress by transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1800, easing = LinearEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "AiChatGeneratingGradientProgress"
        )
        progress
    } else {
        0f
    }
    val bottomGradientColor = lerp(
        LegadoTheme.colorScheme.surface,
        LegadoTheme.colorScheme.secondaryContainer,
        generationGradientProgress
    )
    val isKeyboardVisible =
        WindowInsets.ime.asPaddingValues().calculateBottomPadding() > 0.dp
    val horizontalPadding by animateDpAsState(
        targetValue = if (isKeyboardVisible) 16.dp else 46.dp,
        animationSpec = tween(durationMillis = 250),
        label = "AiChatBottomHorizontalPadding"
    )

    LaunchedEffect(Unit) {
        effects.collectLatest { effect ->
            when (effect) {
                is AiChatEffect.ShowMessage -> {
                    val result = snackbarHostState.showSnackbar(
                        message = effect.message,
                        actionLabel = snackbarActionLabel
                    )
                    if (result == SnackbarResult.ActionPerformed) {
                        errorDialogMessage = effect.message
                    }
                }
            }
        }
    }

    LaunchedEffect(state.pendingNotice?.id) {
        val notice = state.pendingNotice ?: return@LaunchedEffect
        val result = snackbarHostState.showSnackbar(
            message = notice.message,
            actionLabel = snackbarActionLabel
        )
        if (result == SnackbarResult.ActionPerformed) {
            errorDialogMessage = notice.message
        }
        onIntent(AiChatIntent.AcknowledgeNotice(notice.id))
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            RecentChatsDrawer(
                conversations = state.conversations,
                onNewChat = {
                    onIntent(AiChatIntent.NewConversation)
                    scope.launch { drawerState.close() }
                },
                onSelectConversation = {
                    onIntent(AiChatIntent.SelectConversation(it))
                    scope.launch { drawerState.close() }
                },
                onDeleteConversation = {
                    onIntent(AiChatIntent.DeleteConversation(it))
                }
            )
        }
    ) {
        AppScaffold(
            snackbarHost = { SnackbarHost(snackbarHostState) },
            alwaysDrawBehindBars = true,
            contentWindowInsets = WindowInsets(0)
        ) {
            // Follow new content only while the user is at the bottom. Once they
            // scroll up to read earlier output, the viewport keeps its position and
            // new content is appended below without moving what is being read.
            var followBottom by rememberSaveable { mutableStateOf(true) }
            var followResetConversationId by rememberSaveable {
                mutableStateOf<String?>(null)
            }
            // Only used to shield the jump-to-bottom animation from being treated
            // as a user drag that disables following.
            var selfScrolling by remember { mutableStateOf(false) }
            val hasConversationContent =
                state.messages.isNotEmpty() || state.streamingMessage != null
            val bottomAnchorIndex = state.messages.size +
                if (state.streamingMessage != null) 1 else 0
            val latestBottomAnchorIndex = rememberUpdatedState(bottomAnchorIndex)
            val requestFollowBottom: () -> Unit = remember(listState, scope) {
                {
                    if (followBottom && !selfScrolling && !listState.isScrollInProgress) {
                        // Run undispatched so the follow scroll lands in the same frame
                        // as the content change.
                        scope.launch(start = CoroutineStart.UNDISPATCHED) {
                            listState.scrollToItem(latestBottomAnchorIndex.value)
                            listState.clearLookaheadScrollBack()
                        }
                    }
                }
            }

            LaunchedEffect(state.currentConversationId) {
                val conversationId = state.currentConversationId
                if (followResetConversationId != conversationId) {
                    followResetConversationId = conversationId
                    followBottom = true
                }
            }

            // Stop following as soon as the user scrolls up; resume once they
            // settle back at the bottom.
            LaunchedEffect(listState) {
                snapshotFlow {
                    Triple(
                        listState.isScrollInProgress,
                        listState.canScrollForward,
                        selfScrolling
                    )
                }.collect { (isScrolling, canScrollForward, isSelfScrolling) ->
                    if (isSelfScrolling) return@collect
                    if (isScrolling) {
                        if (canScrollForward) {
                            followBottom = false
                        }
                    } else if (!canScrollForward) {
                        followBottom = true
                    }
                }
            }

            val systemBottomPadding = maxOf(
                WindowInsets.ime.asPaddingValues().calculateBottomPadding(),
                WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
            )
            val followSnapshot = remember { FollowSnapshot() }
            // Request the bottom target before this frame's measure so non-markdown
            // content updates and the follow scroll land in the same frame.
            SideEffect {
                val streaming = state.streamingMessage
                val changed =
                    followSnapshot.messages !== state.messages ||
                        followSnapshot.streamingMessage !== streaming ||
                        followSnapshot.controlsHeightPx != bottomControlsHeightPx ||
                        followSnapshot.topOverlayHeightPx != topOverlayHeightPx ||
                        followSnapshot.systemBottomPadding != systemBottomPadding ||
                        followSnapshot.followBottom != followBottom ||
                        followSnapshot.selfScrolling != selfScrolling
                if (!changed) return@SideEffect
                followSnapshot.messages = state.messages
                followSnapshot.streamingMessage = streaming
                followSnapshot.controlsHeightPx = bottomControlsHeightPx
                followSnapshot.topOverlayHeightPx = topOverlayHeightPx
                followSnapshot.systemBottomPadding = systemBottomPadding
                followSnapshot.followBottom = followBottom
                followSnapshot.selfScrolling = selfScrolling
                if (hasConversationContent) {
                    requestFollowBottom()
                }
            }

            // Catch layout-only height changes (e.g. image load) that do not
            // recompose this screen.
            LaunchedEffect(listState) {
                snapshotFlow { listState.canScrollForward }
                    .collect { canScrollForward ->
                        if (canScrollForward) {
                            requestFollowBottom()
                        }
                    }
            }

            Box(
                modifier = Modifier.fillMaxSize()
            ) {
                val topContentPadding = with(density) {
                    topOverlayHeightPx.toDp()
                }
                val bottomControlsHeight = with(density) {
                    bottomControlsHeightPx.toDp()
                }
                val bottomContentGap = 32.dp
                val bottomContentPadding =
                    bottomControlsHeight + bottomContentGap + systemBottomPadding

                // Message list. Normal scrolling anchors the reading position to
                // the top of the viewport; bottom alignment keeps short chats and
                // the bottom anchor visually identical to the previous layout.
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = 8.dp,
                        top = topContentPadding + 8.dp,
                        end = 8.dp,
                        bottom = bottomContentPadding + 8.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.Bottom)
                ) {
                    if (hasConversationContent) {
                        items(state.messages, key = { it.id }) { message ->
                            ChatMessageItem(
                                message = message,
                                isStreaming = false,
                                assistantLabel = assistantLabel,
                                onOpenBookInfo = onOpenBookInfo,
                                onCopy = {
                                    scope.launch {
                                        clipboard.setClipEntry(
                                            ClipEntry(ClipData.newPlainText("content", message.content))
                                        )
                                    }
                                },
                                onRegenerate = if (!state.isRunActive &&
                                    message.role == AiMessageRole.ASSISTANT &&
                                    message.parentMessageId != null
                                ) {
                                    { onIntent(AiChatIntent.RegenerateMessage(message.id)) }
                                } else null,
                                onSwitchBranch = if (!state.isRunActive && message.totalBranches > 1) { direction ->
                                    val siblings = state.messages.filter {
                                        it.parentMessageId == message.parentMessageId && it.role == message.role
                                    }
                                    val currentIdx = siblings.indexOfFirst { it.id == message.id }
                                    if (currentIdx >= 0) {
                                        val targetIdx = when (direction) {
                                            -1 -> (currentIdx - 1).coerceAtLeast(0)
                                            1 -> (currentIdx + 1).coerceAtMost(siblings.size - 1)
                                            else -> currentIdx
                                        }
                                        siblings.getOrNull(targetIdx)?.let {
                                            onIntent(AiChatIntent.SwitchBranch(it.id))
                                        }
                                    }
                                } else null
                            )
                        }
                        // Streaming message sits at the end, followed by the
                        // bottom anchor that the follow scroll targets.
                        val streaming = state.streamingMessage
                        if (streaming != null) {
                            item(key = streaming.id) {
                                CompositionLocalProvider(
                                    LocalMarkdownContentUpdateListener provides requestFollowBottom
                                ) {
                                    ChatMessageItem(
                                        message = streaming,
                                        isStreaming = true,
                                        assistantLabel = assistantLabel,
                                        onOpenBookInfo = onOpenBookInfo,
                                        onCopy = {}
                                    )
                                }
                            }
                        }
                        item(key = "bottom_anchor") {
                            Spacer(modifier = Modifier.height(1.dp))
                        }
                    }
                }

                if (!hasConversationContent) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(top = topContentPadding + 8.dp)
                    ) {
                        EmptyChatHint()
                    }
                }

                // Draw behind both the floating input and the system navigation/IME area.
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                ) {
                    Spacer(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(bottomContentPadding - systemBottomPadding)
                            .background(
                                Brush.verticalGradient(
                                    colorStops = arrayOf(
                                        0f to bottomGradientColor.copy(alpha = 0f),
                                        0.58f to bottomGradientColor.copy(alpha = 0f),
                                        0.82f to bottomGradientColor.copy(alpha = 0.64f),
                                        1f to bottomGradientColor.copy(alpha = 0.88f)
                                    )
                                )
                            )
                    )
                    Spacer(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(systemBottomPadding)
                            .background(bottomGradientColor.copy(alpha = 0.88f))
                    )
                }

                // Bottom controls consume IME/navigation insets exactly once.
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .imePadding()
                        .navigationBarsPadding()
                ) {
                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .onSizeChanged { bottomControlsHeightPx = it.height }
                    ) {
                        state.readingContext?.let { ctx ->
                            ReadingContextBar(
                                context = ctx,
                                horizontalPadding = horizontalPadding,
                                onClear = { onIntent(AiChatIntent.SetReadingContext(null)) }
                            )
                        }
                        ChatInputBar(
                            value = draft,
                            horizontalPadding = horizontalPadding,
                            showStop = state.isRunActive,
                            isLocked = state.isRunActive || state.currentConversationId == null,
                            reasoningLevel = state.reasoningLevel,
                            onValueChange = { draft = it },
                            onSend = {
                                val text = draft
                                draft = ""
                                onIntent(AiChatIntent.SendMessage(text))
                            },
                            onStop = {
                                state.activeRunId?.let {
                                    onIntent(AiChatIntent.StopGenerating(it))
                                }
                            },
                            onUpdateReasoningLevel = {
                                onIntent(AiChatIntent.UpdateReasoningLevel(it))
                            }
                        )
                    }

                    val pendingConfirmation = state.pendingToolConfirmation
                    var lastConfirmation by remember {
                        mutableStateOf<AiToolConfirmationUi?>(null)
                    }
                    LaunchedEffect(pendingConfirmation) {
                        if (pendingConfirmation != null) {
                            lastConfirmation = pendingConfirmation
                        }
                    }

                    // Floating controls do not contribute to list padding, so they
                    // never push the message content around when they appear.
                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .padding(bottom = bottomControlsHeight + 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        if (!followBottom && hasConversationContent) {
                            Box(
                                modifier = Modifier.fillMaxWidth(),
                                contentAlignment = Alignment.Center
                            ) {
                                SmallPlainButton(
                                    onClick = {
                                        scope.launch {
                                            selfScrolling = true
                                            followBottom = true
                                            try {
                                                val lastIndex =
                                                    listState.layoutInfo.totalItemsCount - 1
                                                if (lastIndex >= 0) {
                                                    listState.animateScrollToItem(lastIndex)
                                                    listState.clearLookaheadScrollBack()
                                                }
                                            } finally {
                                                selfScrolling = false
                                            }
                                        }
                                    },
                                    icon = Icons.Default.KeyboardArrowDown,
                                    contentDescription = stringResource(
                                        R.string.ai_scroll_to_bottom
                                    ),
                                    modifier = Modifier
                                        .size(36.dp)
                                        .clip(RoundedCornerShape(18.dp))
                                        .background(LegadoTheme.colorScheme.surfaceVariant)
                                )
                            }
                            if (pendingConfirmation != null) {
                                Spacer(modifier = Modifier.height(8.dp))
                            }
                        }

                        AnimatedVisibility(
                            visible = pendingConfirmation != null,
                            enter = fadeIn(tween(durationMillis = 200)) +
                                expandVertically(
                                    expandFrom = Alignment.Bottom,
                                    animationSpec = tween(durationMillis = 220)
                                ),
                            exit = fadeOut(tween(durationMillis = 160)) +
                                shrinkVertically(
                                    shrinkTowards = Alignment.Bottom,
                                    animationSpec = tween(durationMillis = 200)
                                )
                        ) {
                            val confirmation = pendingConfirmation ?: lastConfirmation
                            if (confirmation != null) {
                                PendingToolConfirmationCard(
                                    confirmation = confirmation,
                                    onConfirm = {
                                        onIntent(
                                            AiChatIntent.ConfirmPendingTool(confirmation.runId)
                                        )
                                    },
                                    onReject = {
                                        onIntent(
                                            AiChatIntent.RejectPendingTool(confirmation.runId)
                                        )
                                    }
                                )
                            }
                        }
                    }
                }

                // Top controls draw above the list while keeping actions below the status bar.
                Box(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .onSizeChanged { topOverlayHeightPx = it.height }
                ) {
                    Spacer(
                        modifier = Modifier
                            .matchParentSize()
                            .background(
                                Brush.verticalGradient(
                                    colorStops = arrayOf(
                                        0f to LegadoTheme.colorScheme.surface.copy(alpha = 0.88f),
                                        0.38f to LegadoTheme.colorScheme.surface.copy(alpha = 0.72f),
                                        0.72f to LegadoTheme.colorScheme.surface.copy(alpha = 0.40f),
                                        1f to LegadoTheme.colorScheme.surface.copy(alpha = 0f)
                                    )
                                )
                            )
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .statusBarsPadding()
                            .padding(start = 16.dp, top = 8.dp, end = 16.dp, bottom = 24.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        MediumTonalButton(
                            onClick = onBackClick,
                            icon = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                            contentDescription = stringResource(R.string.back),
                        )
                        Box(
                            modifier = Modifier.weight(1f),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            Surface(
                                modifier = Modifier.height(40.dp),
                                shape = RoundedCornerShape(50),
                                color = LegadoTheme.colorScheme.surfaceContainerLow
                            ) {
                                Column(
                                    modifier = Modifier
                                        .height(40.dp)
                                        .padding(horizontal = 12.dp),
                                    horizontalAlignment = Alignment.Start,
                                    verticalArrangement = Arrangement.Center
                                ) {
                                    AppText(
                                        text = conversationTitle,
                                        style = LegadoTheme.typography.labelMediumEmphasized,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    AppText(
                                        text = modelName,
                                        style = LegadoTheme.typography.labelSmall,
                                        color = LegadoTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            MediumTonalButton(
                                onClick = { scope.launch { drawerState.open() } },
                                icon = Icons.Default.Menu,
                                contentDescription = stringResource(R.string.ai_recent_chats)
                            )
                            MediumTonalButton(
                                onClick = { onIntent(AiChatIntent.NewConversation) },
                                icon = Icons.Default.Add,
                                contentDescription = stringResource(R.string.ai_new_chat)
                            )
                        }
                    }
                }
            }
        }
    }

    AppAlertDialog(
        show = errorDialogMessage != null,
        onDismissRequest = { errorDialogMessage = null },
        title = errorDialogTitle,
        text = errorDialogMessage,
        confirmText = stringResource(R.string.ok),
        onConfirm = { errorDialogMessage = null }
    )
}

@Composable
private fun PendingToolConfirmationCard(
    confirmation: AiToolConfirmationUi,
    onConfirm: () -> Unit,
    onReject: () -> Unit
) {
    GlassCard(
        containerColor = LegadoTheme.colorScheme.tertiaryContainer.copy(alpha = 0.88f),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            AppText(
                text = stringResource(R.string.ai_tool_confirmation),
                style = LegadoTheme.typography.labelMedium,
                color = LegadoTheme.colorScheme.onTertiaryContainer
            )
            Spacer(modifier = Modifier.height(4.dp))
            AppText(
                text = confirmation.title,
                style = LegadoTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = LegadoTheme.colorScheme.onTertiaryContainer
            )
            Spacer(modifier = Modifier.height(4.dp))
            AppText(
                text = confirmation.description,
                style = LegadoTheme.typography.bodySmall,
                color = LegadoTheme.colorScheme.onTertiaryContainer,
                maxLines = 6
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                SmallPlainButton(
                    onClick = onReject,
                    text = stringResource(R.string.cancel)
                )
                SmallPlainButton(
                    onClick = onConfirm,
                    text = stringResource(R.string.confirm)
                )
            }
        }
    }
}

@Composable
private fun RecentChatsDrawer(
    conversations: List<AiChatConversationUi>,
    onNewChat: () -> Unit,
    onSelectConversation: (String) -> Unit,
    onDeleteConversation: (String) -> Unit
) {
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var showSearch by rememberSaveable { mutableStateOf(false) }
    var conversationToDelete by remember { mutableStateOf<AiChatConversationUi?>(null) }
    val searchFocusRequester = remember { FocusRequester() }
    val filteredConversations = remember(conversations, searchQuery) {
        if (searchQuery.isBlank()) {
            conversations
        } else {
            conversations.filter {
                it.title.contains(searchQuery, ignoreCase = true)
            }
        }
    }

    LaunchedEffect(showSearch) {
        if (showSearch) {
            searchFocusRequester.requestFocus()
        }
    }

    ModalDrawerSheet(
        modifier = Modifier.width(280.dp),
        drawerContainerColor = LegadoTheme.colorScheme.surfaceContainerLow
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AppText(
                text = stringResource(R.string.ai_recent_chats),
                style = LegadoTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            MediumTonalButton(
                onClick = {
                    showSearch = !showSearch
                    if (!showSearch) {
                        searchQuery = ""
                    }
                },
                icon = Icons.Default.Search,
                selected = showSearch,
                contentDescription = stringResource(R.string.search)
            )
            Spacer(modifier = Modifier.width(8.dp))
            MediumTonalButton(
                onClick = onNewChat,
                icon = Icons.Default.Add,
                contentDescription = stringResource(R.string.ai_new_chat)
            )
        }
        AnimatedVisibility(visible = showSearch) {
            AppTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp)
                    .focusRequester(searchFocusRequester),
                backgroundColor = LegadoTheme.colorScheme.surface,
                label = stringResource(R.string.search),
                singleLine = true
            )
        }
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            items(filteredConversations, key = { it.id }) { conversation ->
                val isSelected = conversation.isSelected
                NormalCard(
                    modifier = Modifier.fillMaxWidth(),
                    onClick = { onSelectConversation(conversation.id) },
                    onLongClick = { conversationToDelete = conversation },
                    containerColor = if (isSelected) {
                        LegadoTheme.colorScheme.primaryContainer
                    } else {
                        LegadoTheme.colorScheme.surface
                    }
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                    ) {
                        AppText(
                            text = conversation.title,
                            style = LegadoTheme.typography.bodyMedium,
                            maxLines = 2,
                            color = if (isSelected) {
                                LegadoTheme.colorScheme.onPrimaryContainer
                            } else {
                                LegadoTheme.colorScheme.onSurface
                            }
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            AppText(
                                text = formatRelativeTime(conversation.updatedAt),
                                style = LegadoTheme.typography.labelSmall,
                                color = LegadoTheme.colorScheme.outline,
                                modifier = Modifier.weight(1f)
                            )
                            Box(
                                modifier = Modifier.size(16.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                when (conversation.activity) {
                                    AiChatConversationActivity.Generating -> {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(14.dp),
                                            color = LegadoTheme.colorScheme.primary,
                                            strokeWidth = 2.dp
                                        )
                                    }
                                    AiChatConversationActivity.AwaitingConfirmation -> {
                                        Icon(
                                            imageVector = Icons.Outlined.HourglassEmpty,
                                            contentDescription = stringResource(
                                                R.string.ai_awaiting_confirmation
                                            ),
                                            tint = LegadoTheme.colorScheme.tertiary,
                                            modifier = Modifier.size(14.dp)
                                        )
                                    }
                                    AiChatConversationActivity.Idle -> Unit
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    AppAlertDialog(
        show = conversationToDelete != null,
        onDismissRequest = { conversationToDelete = null },
        title = stringResource(R.string.delete),
        text = stringResource(R.string.sure_del),
        confirmText = stringResource(R.string.delete),
        onConfirm = {
            conversationToDelete?.let { onDeleteConversation(it.id) }
            conversationToDelete = null
        },
        dismissText = stringResource(R.string.cancel),
        onDismiss = { conversationToDelete = null }
    )
}

private fun formatRelativeTime(timestamp: Long): String {
    val now = System.currentTimeMillis()
    val diff = now - timestamp
    val minutes = TimeUnit.MILLISECONDS.toMinutes(diff)
    val hours = TimeUnit.MILLISECONDS.toHours(diff)
    val days = TimeUnit.MILLISECONDS.toDays(diff)
    return when {
        minutes < 1 -> "刚刚"
        minutes < 60 -> "${minutes}分钟前"
        hours < 24 -> "${hours}小时前"
        days < 7 -> "${days}天前"
        days < 30 -> "${days / 7}周前"
        else -> {
            val sdf = SimpleDateFormat("MM/dd", Locale.getDefault())
            sdf.format(Date(timestamp))
        }
    }
}

@Composable
private fun ChatMessageItem(
    message: AiChatMessageUi,
    isStreaming: Boolean,
    assistantLabel: String = "",
    onOpenBookInfo: (AiChatBookResultUi) -> Unit,
    onCopy: () -> Unit,
    onRegenerate: (() -> Unit)? = null,
    onSwitchBranch: ((direction: Int) -> Unit)? = null
) {
    val isUser = message.role == AiMessageRole.USER
    val isAssistant = message.role == AiMessageRole.ASSISTANT

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start
    ) {
        if (isUser) {
            GlassCard(
                containerColor = LegadoTheme.colorScheme.secondaryContainer,
                modifier = Modifier.fillMaxWidth(0.86f)
            ) {
                AiGeneratedMessageContent(
                    isUser = true,
                    isAssistant = false,
                    isStreaming = isStreaming,
                    message = message,
                    onOpenBookInfo = onOpenBookInfo,
                    onCopy = onCopy,
                    onRegenerate = onRegenerate,
                    onSwitchBranch = onSwitchBranch,
                    modifier = Modifier.padding(12.dp)
                )
            }
        } else {
            AiGeneratedMessageContent(
                isUser = false,
                isAssistant = isAssistant,
                isStreaming = isStreaming,
                message = message,
                assistantLabel = assistantLabel,
                onOpenBookInfo = onOpenBookInfo,
                onCopy = onCopy,
                onRegenerate = onRegenerate,
                onSwitchBranch = onSwitchBranch,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp, vertical = 2.dp)
            )
        }
    }
}

@Composable
private fun ReadingContextBar(
    context: AiChatReadingContext,
    horizontalPadding: Dp,
    onClear: () -> Unit
) {
    val label = remember(context) {
        buildString {
            append(context.bookName)
            if (context.chapterTitle.isNotBlank()) {
                append(" · ")
                append(context.chapterTitle)
            }
        }
    }
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                start = horizontalPadding,
                end = horizontalPadding,
                bottom = 6.dp
            ),
        shape = RoundedCornerShape(16.dp),
        color = LegadoTheme.colorScheme.secondaryContainer.copy(alpha = 0.85f)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.MenuBook,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                tint = LegadoTheme.colorScheme.onSecondaryContainer
            )
            AppText(
                text = label,
                style = LegadoTheme.typography.labelMedium,
                color = LegadoTheme.colorScheme.onSecondaryContainer,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            IconButton(
                onClick = onClear,
                modifier = Modifier.size(24.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = stringResource(R.string.cancel),
                    modifier = Modifier.size(14.dp),
                    tint = LegadoTheme.colorScheme.onSecondaryContainer
                )
            }
        }
    }
}

@Composable
private fun ChatInputBar(
    value: String,
    horizontalPadding: Dp,
    showStop: Boolean,
    isLocked: Boolean,
    reasoningLevel: AiReasoningLevel,
    onValueChange: (String) -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit,
    onUpdateReasoningLevel: (AiReasoningLevel) -> Unit
) {
    val isKeyboardVisible =
        WindowInsets.ime.asPaddingValues().calculateBottomPadding() > 0.dp
    val bottomPadding by animateDpAsState(
        targetValue = if (isKeyboardVisible) 16.dp else 32.dp,
        animationSpec = tween(durationMillis = 250),
        label = "AiChatInputBottomPadding"
    )

    // Floating capsule input bar
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                start = horizontalPadding,
                end = horizontalPadding,
                bottom = bottomPadding
            ),
        shape = RoundedCornerShape(32.dp),
        color = LegadoTheme.colorScheme.surfaceContainerLow
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(all = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            // Thinking mode button
            AiReasoningLevelButton(
                level = reasoningLevel,
                enabled = !isLocked,
                onLevelChange = onUpdateReasoningLevel,
            )

            // Text field
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                enabled = !isLocked,
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 36.dp, max = 160.dp),
                textStyle = LegadoTheme.typography.bodyMedium.copy(
                    color = LegadoTheme.colorScheme.onSurface
                ),
                cursorBrush = SolidColor(LegadoTheme.colorScheme.primary),
                decorationBox = { innerTextField ->
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        if (value.isEmpty()) {
                            AppText(
                                text = stringResource(R.string.ai_chat_input_hint),
                                style = LegadoTheme.typography.bodyMedium,
                                color = LegadoTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        innerTextField()
                    }
                }
            )

            // Send/Stop button
            if (showStop) {
                MediumTonalButton(
                    onClick = onStop,
                    icon = Icons.Default.Stop,
                    contentDescription = stringResource(R.string.stop)
                )
            } else {
                MediumTonalButton(
                    onClick = onSend,
                    icon = Icons.AutoMirrored.Filled.Send,
                    enabled = value.isNotBlank() && !isLocked,
                    contentDescription = stringResource(R.string.ai_send)
                )
            }
        }
    }
}

@Composable
private fun EmptyChatHint() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 64.dp),
        contentAlignment = Alignment.Center
    ) {
        AppText(
            text = stringResource(R.string.ai_chat_empty),
            color = LegadoTheme.colorScheme.outline,
            style = LegadoTheme.typography.bodyLarge
        )
    }
}

private class FollowSnapshot {
    var messages: Any? = null
    var streamingMessage: Any? = null
    var controlsHeightPx: Int = -1
    var topOverlayHeightPx: Int = -1
    var systemBottomPadding: Dp = Dp.Unspecified
    var followBottom: Boolean = true
    var selfScrolling: Boolean = false
}

/**
 * LazyList clamps a programmatic scroll to the list end and leaves that clamped
 * distance as scrollBackAmount in the lookahead measure result. Under a lookahead
 * root such as SharedTransitionLayout, a subsequent drag can feed the stale value
 * into LazyLayoutScrollDeltaBetweenPasses and flash the list back to its previous
 * position. Re-requesting the resolved position clears scrollBackAmount on the next
 * measure.
 */
private fun LazyListState.clearLookaheadScrollBack() {
    requestScrollToItem(firstVisibleItemIndex, firstVisibleItemScrollOffset)
}
