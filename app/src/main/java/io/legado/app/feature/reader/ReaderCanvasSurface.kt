package io.legado.app.feature.reader

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import androidx.appcompat.content.res.AppCompatResources
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.rememberSplineBasedDecay
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.magnifier
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.ScrollAxisRange
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.scrollBy
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.text
import androidx.compose.ui.semantics.verticalScrollAxisRange
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.legado.app.R
import io.legado.app.domain.model.TextProcessStyle
import io.legado.app.feature.reader.components.ioscurl.IosCurlPageStack
import io.legado.app.feature.reader.components.ioscurl.IosCurlTurn
import io.legado.app.feature.reader.components.googlecurl.GoogleCurlPageStack
import io.legado.app.feature.reader.core.transition.ReaderParallaxPolicy
import io.legado.app.feature.reader.core.accessibility.ReaderAccessibilityPolicy
import io.legado.app.feature.reader.core.gesture.PullBookmarkDefaults
import io.legado.app.feature.reader.core.gesture.PullBookmarkGesture
import io.legado.app.feature.reader.core.gesture.ReaderGestureSettingsPolicy
import io.legado.app.feature.reader.core.gesture.ReaderMainAxisPolicy
import io.legado.app.feature.reader.core.gesture.ReaderPageViewportLayout
import io.legado.app.feature.reader.core.gesture.ReaderTapAction
import io.legado.app.feature.reader.core.gesture.ReaderTapActionGrid
import io.legado.app.feature.reader.core.model.ReaderElement
import io.legado.app.feature.reader.core.model.ReaderEmphasisUnderlineRun
import io.legado.app.feature.reader.core.model.ReaderImageDrawLayout
import io.legado.app.feature.reader.core.model.ReaderNineSliceLayout
import io.legado.app.feature.reader.core.model.ReaderPage
import io.legado.app.feature.reader.core.model.ReaderPageId
import io.legado.app.feature.reader.core.model.ReaderPageTip
import io.legado.app.feature.reader.core.model.ReaderPageWindow
import io.legado.app.feature.reader.core.model.ReaderRect
import io.legado.app.feature.reader.core.model.ReaderTextStyle
import io.legado.app.feature.reader.core.model.ReaderTextBackgroundImage
import io.legado.app.feature.reader.core.model.ReaderTipAlignment
import io.legado.app.feature.reader.core.model.ReaderTipRow
import io.legado.app.feature.reader.core.model.ReaderTipRowLayout
import io.legado.app.feature.reader.core.model.ReaderTipVisual
import io.legado.app.feature.reader.core.model.contentClipRect
import io.legado.app.feature.reader.core.model.emphasisUnderlineRunsFor
import io.legado.app.feature.reader.core.model.textBackgroundRuns
import io.legado.app.feature.reader.core.navigation.ReaderPageNavigator
import io.legado.app.feature.reader.core.readaloud.ReaderVisibleTextPosition
import io.legado.app.feature.reader.core.readaloud.ReaderVisibleTextPositionPolicy
import io.legado.app.feature.reader.core.selection.ReaderPageChangeOrigin
import io.legado.app.feature.reader.core.selection.ReaderSelection
import io.legado.app.feature.reader.core.selection.ReaderSelectionDragState
import io.legado.app.feature.reader.core.selection.ReaderSelectionEndpoint
import io.legado.app.feature.reader.core.selection.ReaderSelectionLifecyclePolicy
import io.legado.app.feature.reader.core.selection.ReaderSelectionMenuAnchor
import io.legado.app.feature.reader.core.selection.ReaderSelectionPolicy
import io.legado.app.feature.reader.core.selection.mergeSelectionBounds
import io.legado.app.feature.reader.core.selection.selectionPages
import io.legado.app.feature.reader.core.style.mergeBackgroundBounds
import io.legado.app.feature.reader.core.transition.CurlPoint
import io.legado.app.feature.reader.core.transition.PageCurlFrame
import io.legado.app.feature.reader.core.transition.PageCurlGeometry
import io.legado.app.feature.reader.core.transition.ReaderAutoPagePolicy
import io.legado.app.feature.reader.core.transition.ReaderAutoPageVisualMode
import io.legado.app.feature.reader.core.transition.ReaderCommittedTurnPolicy
import io.legado.app.feature.reader.core.transition.ReaderCoverShadowPolicy
import io.legado.app.feature.reader.core.transition.ReaderCurlTouchPolicy
import io.legado.app.feature.reader.core.transition.ReaderCurlVisualPolicy
import io.legado.app.feature.reader.core.transition.ReaderHorizontalDrag
import io.legado.app.feature.reader.core.transition.ReaderPageTransform
import io.legado.app.feature.reader.core.transition.ReaderPageTransition
import io.legado.app.feature.reader.core.transition.ReaderPageTransitionPolicy
import io.legado.app.feature.reader.core.transition.ReaderPageTurnSpeed
import io.legado.app.feature.reader.core.transition.ReaderProgrammaticTurnPolicy
import io.legado.app.feature.reader.core.transition.ReaderScrollCrossing
import io.legado.app.feature.reader.core.transition.ReaderScrollPolicy
import io.legado.app.feature.reader.core.transition.ReaderScrollResult
import io.legado.app.feature.reader.core.transition.ReaderTransitionDecision
import io.legado.app.feature.reader.core.transition.ReaderTransitionMode
import io.legado.app.feature.reader.core.transition.ReaderTransitionTransforms
import io.legado.app.feature.reader.core.transition.ReaderTurnDirection
import io.legado.app.feature.reader.core.transition.ReaderViewportLayerPolicy
import io.legado.app.feature.reader.core.transition.ioscurl.gesture.CurlTouchKind
import io.legado.app.feature.reader.core.transition.transforms
import io.legado.app.feature.reader.platform.ReaderAndroidPaintFactory
import io.legado.app.feature.reader.platform.ReaderBookmarkBadgeRenderer
import io.legado.app.feature.reader.platform.ReaderPageDecorationDrawCache
import io.legado.app.feature.reader.platform.ReaderTextBackgroundLoader
import io.legado.app.ui.theme.LegadoTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import splitties.init.appCtx
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

/** Compose Canvas reader surface. Gesture arbitration and transforms are independent of ReadView. */
// 把手圆挂在行底部下方、顶端圆周与竖线末端相切；圆区域在拖动命中时视作竖线的延伸。
private val SelectionHandleRadius = 7.dp
private val SelectionHandleStrokeWidth = 2.dp
private const val SelectionHandleFadeOutMillis = 90
private const val SelectionHandleFadeInMillis = 140

/**
 * 等待 Google 仿真翻页栈"冷捕获完成"的帧数上限（约 0.5s @60Hz）。
 * 就绪信号由翻页栈的捕获协程发出，可能因组合层重启或翻页栈未进入组合而丢失；
 * 无上限等待会让本次翻页的偏移动画永远不开始。
 */
private const val MAX_GOOGLE_CURL_READY_WAIT_FRAMES = 30

@Composable
fun ReaderCanvasSurface(
    hostPages: ReaderPageWindow,
    redrawRevision: Long,
    transitionMode: ReaderTransitionMode,
    /** 翻页动画速度挡位；只改折算基准时长，不改变动画种类与几何。 */
    pageTurnSpeed: ReaderPageTurnSpeed,
    backgroundColor: Color,
    backgroundImage: Drawable?,
    backgroundRevision: Long,
    backgroundImageAlpha: Float,
    selectionColor: Color,
    selectionPreviewStyle: TextProcessStyle? = null,
    textAccentColor: Color,
    autoPageIndicatorColor: Color,
    modifier: Modifier = Modifier,
    onPreviousPage: () -> ReaderPageWindow?,
    onNextPage: () -> ReaderPageWindow?,
    onPageBoundaryReached: (ReaderTurnDirection) -> Unit,
    /**
     * 书中业务上是否存在邻章（对照旧 View `ReadView.hasNextChapter()` / `hasPrevChapter()`）。
     * 邻章排版可能滞后于阅读进度，此时窗口里还没有邻页，但翻页必须照常放行，
     * 由宿主决定"预置加载占位页"还是"直接启动该章排版"。
     */
    hasNextChapter: () -> Boolean,
    hasPreviousChapter: () -> Boolean,
    onToggleMenu: () -> Unit,
    onToggleBookmark: () -> Unit,
    swipeToBookmarkEnabled: Boolean,
    hasBookmarkOnCurrentPage: () -> Boolean,
    cachedImage: (ReaderElement.Image) -> Bitmap?,
    loadImage: suspend (ReaderElement.Image) -> Bitmap?,
    autoPageActive: Boolean,
    autoPagePaused: Boolean,
    autoReadSpeedSeconds: Int,
    isEInkMode: Boolean,
    onAutoPageStop: () -> Unit,
    onShowSelectionMenu: (ReaderSelection, String, ReaderSelectionMenuAnchor) -> Unit,
    onDismissSelectionMenu: () -> Unit,
    onTurnToSelectionPage: (ReaderPageId) -> ReaderPageWindow?,
    onElementClick: (ReaderElement) -> Boolean,
    onElementLongPress: (ReaderElement, Float, Float) -> Boolean,
    selectionEnabled: Boolean,
    selectionHapticsEnabled: Boolean,
    tapActionGrid: ReaderTapActionGrid,
    onTapAction: (ReaderTapAction) -> Unit,
    onReaderInteraction: () -> Unit,
    configuredTouchSlopPx: Int,
    noAnimationScrollPage: Boolean,
    externalPageTurns: Flow<ReaderTurnDirection>,
    externalSelectionCancels: Flow<Unit>,
    externalSelectionExtensions: Flow<ReaderSelection>,
    /** 宿主要求建立选区（全文搜索命中）：旧 View 的命中就是一次真选区，带手柄与菜单。 */
    externalSelections: Flow<ReaderSelection>,
    onVisibleBodyTextPositionProvider: ((() -> ReaderVisibleTextPosition?)?) -> Unit,
) {
    // 所有翻页同步换窗：宿主回调直接返回新窗口，先写入 pending 供绘制与
    // 手势立即使用；宿主 StateFlow 回声（同一实例）或外部窗口变化会将其清除。
    // 对照旧 View 版 ContentTextView.scroll 的同步折算语义。
    var pendingPageWindow by remember { mutableStateOf<ReaderPageWindow?>(null) }
    var pendingPageBase by remember { mutableStateOf<ReaderPageWindow?>(null) }
    val latestHostPages by rememberUpdatedState(hostPages)
    val pages = ReaderPageNavigator.resolveWindow(hostPages, pendingPageBase, pendingPageWindow)
    // 手势协程长驻（pointerInput 只在 key 变化时重启），闭包捕获的组合期值会过期；
    // 热路径窗口必须经 rememberUpdatedState 现读。对照旧 View 版每次事件现读
    // curPage 字段、shutiao 版向长驻协程注入最新页源的语义。
    val latestPages by rememberUpdatedState(pages)
    /** 输入/绘制热路径读取的窗口：pending 未清时优先（含跨页当帧）。 */
    fun currentPageWindow(): ReaderPageWindow =
        ReaderPageNavigator.resolveWindow(latestHostPages, pendingPageBase, pendingPageWindow)
    val current = pages.current ?: return
    val redrawSignal = rememberUpdatedState(redrawRevision)
    val pageBackgroundImage = remember(backgroundImage, backgroundRevision) {
        backgroundImage?.isolatedCopy()
    }
    val animationScope = rememberCoroutineScope()
    val iosCurl = remember { IosCurlTurn() }
    var googleCurlReady by remember { mutableStateOf(false) }
    val curlDensity = LocalDensity.current.density
    val hapticFeedback = LocalHapticFeedback.current
    val scrollDecay = rememberSplineBasedDecay<Float>()
    var displayOffset by remember { mutableFloatStateOf(0f) }
    var transition by remember { mutableStateOf(ReaderPageTransition()) }
    // 换页分支的判定只依赖低频状态：`transition` 每帧都会因 `offsetPx` 变化而失效，
    // 在组合期读它会让整个画布每帧重组。`turnDirection` 只在一次换页开始/结束（或模式切换）
    // 时改变；位移、透明度、折页几何一律在绘制期/layer 期读取。
    var turnDirection by remember { mutableStateOf<ReaderTurnDirection?>(null) }
    var committedTurnPageId by remember { mutableStateOf<ReaderPageId?>(null) }
    // 提交翻页那一刻组合中的页，用来判断后续组合出来的窗口是不是本次翻页的结果。
    var committedTurnOriginId by remember { mutableStateOf<ReaderPageId?>(null) }
    val composedTurnDirection = turnDirection.takeUnless { current.id == committedTurnPageId }

    /**
     * [transition] 的唯一写入口，顺带维护低频的 [turnDirection]。
     * 不要把 `transition` 读到组合期，否则拖拽的每一帧都会重组整个画布。
     */
    fun applyTransition(next: ReaderPageTransition) {
        if (!next.dragging || next.direction != transition.direction) googleCurlReady = false
        if (next.direction != null && next.dragging) {
            committedTurnPageId = null
            committedTurnOriginId = null
        }
        transition = next
        turnDirection = next.direction?.takeIf { next.dragging }
    }
    var pageMotionJob by remember { mutableStateOf<Job?>(null) }
    // 折页第一帧从角点起：把它补间到安全折位，让进入页随动画揭开，而不是横向捕捉
    // 开始时突然弹入
    var curlRevealProgress by remember { mutableFloatStateOf(1f) }
    var curlRevealJob by remember { mutableStateOf<Job?>(null) }
    var pendingTurn by remember { mutableStateOf<ReaderTurnDirection?>(null) }
    var pendingTurnOrigin by remember { mutableStateOf<ReaderPageId?>(null) }
    val latestPreviousPage by rememberUpdatedState(onPreviousPage)
    val latestNextPage by rememberUpdatedState(onNextPage)
    val latestPageBoundaryReached by rememberUpdatedState(onPageBoundaryReached)
    val latestHasNextChapter by rememberUpdatedState(hasNextChapter)
    val latestHasPreviousChapter by rememberUpdatedState(hasPreviousChapter)

    /**
     * 翻页放行：窗口里有邻页，或书中业务上存在邻章。手势协程长驻，必须现读最新值，
     * 否则读到的是协程启动时的窗口（对照旧 View 每次事件现读 pageSource 的语义）。
     */
    fun canTurn(direction: ReaderTurnDirection, window: ReaderPageWindow = latestPages): Boolean =
        when (direction) {
            ReaderTurnDirection.NEXT -> ReaderPageNavigator.canTurnNext(
                window,
                latestHasNextChapter()
            )

            ReaderTurnDirection.PREVIOUS ->
                ReaderPageNavigator.canTurnPrevious(window, latestHasPreviousChapter())
        }
    val latestAutoPageStop by rememberUpdatedState(onAutoPageStop)
    val latestAutoPagePaused by rememberUpdatedState(autoPagePaused)
    val latestAutoPageActive by rememberUpdatedState(autoPageActive)
    val latestShowSelectionMenu by rememberUpdatedState(onShowSelectionMenu)
    val latestTurnToSelectionPage by rememberUpdatedState(onTurnToSelectionPage)
    val latestDismissSelectionMenu by rememberUpdatedState(onDismissSelectionMenu)
    val latestSelectionHapticsEnabled by rememberUpdatedState(selectionHapticsEnabled)
    val latestSelectionEnabled by rememberUpdatedState(selectionEnabled)
    val latestTapActionGrid by rememberUpdatedState(tapActionGrid)
    val latestTapAction by rememberUpdatedState(onTapAction)
    val latestReaderInteraction by rememberUpdatedState(onReaderInteraction)
    val latestNoAnimationScrollPage by rememberUpdatedState(noAnimationScrollPage)
    // 手势协程长驻，速度挡位必须现读，否则改挡后要等下次重组/手势重启才生效。
    val latestPageTurnSpeed by rememberUpdatedState(pageTurnSpeed)
    var bookmarkOffset by remember { mutableFloatStateOf(0f) }
    var bookmarkArmed by remember { mutableStateOf(false) }
    var bookmarkWillRemove by remember { mutableStateOf(false) }
    var bookmarkReturnJob by remember { mutableStateOf<Job?>(null) }
    val latestSwipeToBookmarkEnabled by rememberUpdatedState(swipeToBookmarkEnabled)
    val latestHasBookmark by rememberUpdatedState(hasBookmarkOnCurrentPage)
    val latestToggleBookmark by rememberUpdatedState(onToggleBookmark)
    DisposableEffect(transitionMode) {
        onDispose {
            iosCurl.reset()
            // 模式切换时滚动惯性对换页模式已无意义，必须中止所有页运动动画并复位。
            pageMotionJob?.cancel()
            pendingTurn = null
            pendingTurnOrigin = null
            displayOffset = 0f
            applyTransition(ReaderPageTransition())
            bookmarkReturnJob?.cancel()
            curlRevealJob?.cancel()
            bookmarkOffset = 0f
            bookmarkArmed = false
        }
    }
    DisposableEffect(current.widthPx, current.heightPx, current.layoutRevision) {
        val wasScrollMode = transitionMode == ReaderTransitionMode.SCROLL
        onDispose {
            // 滚动模式的跨页换窗也会更换 current（含跨章 layoutRevision 变化）；
            // fling/点击步进动画每帧重读窗口尺寸，必须跨页延续。只有换页类动画
            // 才在换页/视口变化时中止。
            if (!wasScrollMode) pageMotionJob?.cancel()
            if (!wasScrollMode) iosCurl.reset()
        }
    }
    var curlTouchY by remember { mutableFloatStateOf(1f) }
    var curlTouchX by remember { mutableFloatStateOf(0f) }
    var curlCornerY by remember { mutableFloatStateOf(0f) }
    // 快照层与位图池都在会话级持有、跨回合复用，对照旧 View `CanvasRecorderFactory` 的对象池与
    // `curBitmap/prevBitmap/nextBitmap`：每个回合新建 `rememberGraphicsLayer()` 会丢掉这份复用。
    val pageSnapshots = remember(redrawRevision) { PageSnapshotBitmapPool() }
    val baseSnapshotLayer = rememberGraphicsLayer()
    val revealSnapshotLayer = rememberGraphicsLayer()
    val autoPageSnapshotLayer = rememberGraphicsLayer()
    DisposableEffect(pageSnapshots) {
        onDispose { pageSnapshots.clear() }
    }
    // 滚动偏移只在 graphicsLayer 块（layer 属性期）读取：拖拽/fling 帧只更新层变换、
    // 零重组零重绘（对照 shutiao 的 contentOffset 语义）。
    val scrollOffsetState = remember { mutableFloatStateOf(0f) }
    var scrollOffset by scrollOffsetState
    val latestVisibleBodyTextPosition by rememberUpdatedState {
        // 滚动模式要按当前滚动偏移算「屏幕上第一行」；翻页模式整页就是可见内容，
        // 取当前页第一条正文。两条都必须给值，否则点朗读只能退回按 durChapterPos 反查页码。
        if (transitionMode == ReaderTransitionMode.SCROLL) {
            ReaderVisibleTextPositionPolicy.firstVisibleBodyText(currentPageWindow(), scrollOffset)
        } else {
            ReaderVisibleTextPositionPolicy.firstBodyTextOfCurrentPage(currentPageWindow())
        }
    }
    DisposableEffect(onVisibleBodyTextPositionProvider) {
        onVisibleBodyTextPositionProvider { latestVisibleBodyTextPosition() }
        onDispose { onVisibleBodyTextPositionProvider(null) }
    }
    // 滚动跨页折算标志：applyScrollResult 完成一次同步换窗后置位，由 current.id
    // 效应消费——据此区分"自己跨页"与"外部换窗"，后者才把滚动偏移归零。
    var scrollOwnCrossing by remember { mutableStateOf(false) }
    var autoRevealPx by remember { mutableFloatStateOf(0f) }
    var autoPageRemainingMillis by remember(current.id, autoReadSpeedSeconds) {
        mutableLongStateOf(ReaderAutoPagePolicy.pageDurationMillis(autoReadSpeedSeconds))
    }
    // 连续滚动动画运行标志（fling / 点击滚动步距）。旧 View 的
    // `ScrollPageDelegate.onAnimStart/Stop` 会 `autoPager.pause()/resume()`：两者同时写
    // scrollOffset 会叠加成双倍速度，动画期间必须把自动滚屏挂起。
    var scrollMotionActive by remember { mutableStateOf(false) }
    var textSelection by remember { mutableStateOf<ReaderSelection?>(null) }
    // API 28+ 的平台放大镜直接采样当前 Compose View；未指定 sourceCenter 时会立即隐藏。
    // 采样点始终是正在移动的文字端点，而不是被把手遮挡的手指位置。
    var selectionMagnifierSource by remember { mutableStateOf<Offset?>(null) }
    // 拖动中的圆柄属于指针反馈，不属于吸附后的文字布局。二者分离后，端点跨行
    // 可以更新竖线和选区，而圆柄仍沿手指的连续轨迹移动。
    var selectionDragHandleCenter by remember { mutableStateOf<Offset?>(null) }
    var selectionDragEndpoint by remember { mutableStateOf<ReaderSelectionEndpoint?>(null) }
    val selectionHandleRadiusPx = with(LocalDensity.current) { SelectionHandleRadius.toPx() }
    var selectionMenuVisible by remember { mutableStateOf(false) }
    var selectionLayoutRevision by remember { mutableLongStateOf(current.layoutRevision) }
    LaunchedEffect(
        pages.previous?.id,
        pages.previous?.revision,
        pages.current.id,
        pages.current.revision,
        pages.next?.id,
        pages.next?.revision,
        pages.nextPlus?.id,
        pages.nextPlus?.revision,
    ) {
        // Paged modes do not compose the adjacent page until a gesture starts. Warm its images
        // while the window is idle so the first animation frame never falls back to placeholders.
        val prefetchSemaphore = Semaphore(2)
        listOfNotNull(pages.current, pages.next, pages.previous, pages.nextPlus)
            .asSequence()
            .flatMap { page -> page.elements.asSequence().filterIsInstance<ReaderElement.Image>() }
            .distinctBy { element -> element.source to element.bounds }
            .forEach { element -> launch { prefetchSemaphore.withPermit { loadImage(element) } } }
        // 气泡背景与正文图片同等待遇：翻页前先把 LRU 解好，绘制期直读必然命中，新页就不会
        // 出现「有字无气泡」的那一两帧（翻页闪一下）。
        withContext(Dispatchers.IO) {
            listOfNotNull(pages.current, pages.next, pages.previous, pages.nextPlus)
                .flatMap { page -> page.textBackgroundRuns().map { it.image.source } }
                .distinct()
                .forEach { source ->
                    if (ReaderTextBackgroundLoader.cached(source) == null) {
                        ReaderTextBackgroundLoader.load(source)
                    }
                }
        }
    }
    // `transforms` 只在非滚动/非折页分支使用，且读了每帧变化的 `transition`/`displayOffset`；
    // 在这里（组合期）求值会让滚动惯性、封面滑动、仿真折页的每一帧都重组整个画布。
    fun pageViewportLayout(window: ReaderPageWindow = currentPageWindow()): ReaderPageViewportLayout =
        if (transitionMode == ReaderTransitionMode.SCROLL) {
            ReaderPageViewportLayout.scroll(window, scrollOffset)
        } else {
            ReaderPageViewportLayout.paged(window)
        }
    fun selectionHandleBounds(
        selection: ReaderSelection,
        window: ReaderPageWindow = currentPageWindow(),
    ): Pair<ReaderRect?, ReaderRect?> {
        val bounds = pageViewportLayout(window).selectionBounds(selection).map { it.bounds }
        fun isVisible(endpoint: ReaderSelectionEndpoint): Boolean =
            transitionMode == ReaderTransitionMode.SCROLL ||
                window.current?.let { selection.hasEndpointOn(it, endpoint) } == true
        return bounds.firstOrNull()?.takeIf { isVisible(selection.visualStartEndpoint()) } to
            bounds.lastOrNull()?.takeIf { isVisible(selection.visualEndEndpoint()) }
    }

    fun selectionCursorCenter(
        selection: ReaderSelection,
        endpoint: ReaderSelectionEndpoint,
        window: ReaderPageWindow = currentPageWindow(),
        draggedHandleCenter: Offset? = null,
    ): Offset? {
        val visualStart = endpoint == selection.visualStartEndpoint()
        val (start, end) = selectionHandleBounds(selection, window)
        val bound = (if (visualStart) start else end) ?: return null
        val logicalLineCenter = Offset(
            x = if (visualStart) bound.left else bound.right,
            y = (bound.top + bound.bottom) / 2f,
        )
        val logicalHandleCenter = Offset(
            x = logicalLineCenter.x,
            y = bound.bottom + selectionHandleRadiusPx,
        )
        // 拖动时竖线与圆柄作为一个整体平移，放大镜也采样平移后的竖线中段。
        return logicalLineCenter + ((draggedHandleCenter
            ?: logicalHandleCenter) - logicalHandleCenter)
    }
    fun dismissSelectionMenu() {
        selectionMenuVisible = false
        latestDismissSelectionMenu()
    }
    fun showSelectionMenu(selection: ReaderSelection, window: ReaderPageWindow): Boolean {
        val bounds = pageViewportLayout(window).selectionBounds(selection).map { it.bounds }
        val text = selection.selectedText(window.selectionPages())
        val anchor = ReaderSelectionMenuAnchor.from(bounds) ?: return false
        if (text.isEmpty()) return false
        selectionMenuVisible = true
        latestShowSelectionMenu(selection, text, anchor)
        return true
    }
    fun clearSelectionForPageChange(origin: ReaderPageChangeOrigin) {
        if (textSelection != null && ReaderSelectionLifecyclePolicy.shouldClearForPageChange(origin)) {
            textSelection = null
            selectionMagnifierSource = null
            selectionDragHandleCenter = null
            selectionDragEndpoint = null
            dismissSelectionMenu()
        }
    }
    fun completePendingTurn(): ReaderPageWindow? {
        val direction = pendingTurn.takeIf { pendingTurnOrigin == currentPageWindow().current?.id }
        pendingTurn = null
        pendingTurnOrigin = null
        val base = latestHostPages
        val window = when (direction) {
            ReaderTurnDirection.PREVIOUS -> latestPreviousPage()
            ReaderTurnDirection.NEXT -> latestNextPage()
            null -> null
        }
        if (window != null) {
            pendingPageBase = base
            pendingPageWindow = window
        }
        return window
    }
    fun finishPageTurn() {
        val originId = currentPageWindow().current?.id
        val committedId = completePendingTurn()?.current?.id?.takeIf { it != originId }
        committedTurnPageId = committedId
        committedTurnOriginId = originId.takeIf { committedId != null }
        if (committedId == null) {
            displayOffset = 0f
            applyTransition(ReaderPageTransition())
        }
    }
    fun settlePageTurn(decision: ReaderTransitionDecision, iosVelocity: Double = 0.0) {
        pageMotionJob?.cancel()
        curlRevealJob?.cancel()
        if (transitionMode == ReaderTransitionMode.SIMULATION) {
            transition.direction?.let { direction ->
                curlTouchX = ReaderCurlTouchPolicy.revealX(
                    direction,
                    curlTouchX,
                    transition.pageExtentPx,
                    curlRevealProgress,
                )
            }
            curlRevealProgress = 1f
        }
        pendingTurn = transition.direction.takeIf { decision.commit }
        pendingTurnOrigin = currentPageWindow().current?.id
        if (transitionMode == ReaderTransitionMode.IOS_CURL) {
            pageMotionJob = animationScope.launch {
                iosCurl.settle(decision.commit, iosVelocity, latestPageTurnSpeed)
                displayOffset = decision.targetOffsetPx
                finishPageTurn()
            }
            return
        }
        if (transitionMode == ReaderTransitionMode.NONE) {
            completePendingTurn()
            displayOffset = 0f
            applyTransition(ReaderPageTransition())
            return
        }
        val targetCurlX = transition.direction?.let {
            ReaderCurlTouchPolicy.settledX(it, decision.commit, transition.pageExtentPx)
        } ?: curlTouchX
        // 速度挡位只换折算基准：提交判定、目标位移与折页几何都不变。
        val baseDurationMillis = latestPageTurnSpeed.baseDurationMillis
        val durationMillis = if (transitionMode == ReaderTransitionMode.SIMULATION) {
            ReaderCurlTouchPolicy.settleDurationMillis(
                curlTouchX,
                targetCurlX,
                transition.pageExtentPx,
                baseDurationMillis = baseDurationMillis,
            )
        } else {
            ReaderPageTransitionPolicy.settleDurationMillis(
                transitionMode, displayOffset, decision.targetOffsetPx, transition.pageExtentPx,
                baseDurationMillis = baseDurationMillis,
            )
        }
        if (durationMillis == 0) {
            displayOffset = decision.targetOffsetPx
            finishPageTurn()
            return
        }
        val startOffset = displayOffset
        val startCurlX = curlTouchX
        val startCurlY = curlTouchY
        val targetCurlY = ReaderCurlTouchPolicy.settledY(
            curlCornerY,
            latestPages.current?.heightPx?.toFloat() ?: 0f,
        )
        // 仿真收尾用匀速：折页滑出屏幕是收尾的主体动作，减速收尾会让它
        // 在结束帧前停滞（对照原版 delegate 的 LinearEasing）。
        val settleEasing = if (transitionMode == ReaderTransitionMode.SIMULATION) {
            LinearEasing
        } else {
            FastOutSlowInEasing
        }
        pageMotionJob = animationScope.launch {
            // Cold page capture must finish before a tap/keyboard turn consumes its duration.
            // 等待必须有上限：就绪信号由翻页栈发出，一旦丢失（组合层重启 / 翻页栈未进入
            // 组合 / 捕获被取消），无上限等待会让本次翻页的偏移动画永远不开始。
            if (transitionMode == ReaderTransitionMode.GOOGLE_CURL) {
                var frames = 0
                while (!googleCurlReady && frames < MAX_GOOGLE_CURL_READY_WAIT_FRAMES) {
                    withFrameNanos { }
                    frames++
                }
            }
            Animatable(startOffset).animateTo(
                decision.targetOffsetPx,
                tween(durationMillis, easing = settleEasing),
            ) {
                displayOffset = value
                if (transitionMode == ReaderTransitionMode.SIMULATION) {
                    val distance = decision.targetOffsetPx - startOffset
                    val fraction = if (distance == 0f) 1f else ((value - startOffset) / distance).coerceIn(0f, 1f)
                    curlTouchX = startCurlX + (targetCurlX - startCurlX) * fraction
                    curlTouchY = startCurlY + (targetCurlY - startCurlY) * fraction
                }
            }
            // Like View's onAnimStop -> fillPage: keep the fully revealed destination until
            // composition installs its window. Resetting here exposes the outgoing page again.
            finishPageTurn()
        }
    }
    fun tapPageTurn(direction: ReaderTurnDirection) {
        val window = currentPageWindow()
        // 放行以"书中是否还有邻章"为准（对照旧 View TextPageFactory.hasNext/hasPrev）：
        // 邻章排版滞后于阅读进度时窗口里还没有邻页，但仍必须把翻页交给宿主，
        // 由宿主预置加载占位页或启动该章排版；否则停在末页只弹"没有下一页"。
        if (!canTurn(direction, window)) {
            latestPageBoundaryReached(direction)
            return
        }
        val width = window.current?.widthPx?.toFloat() ?: return
        if (transitionMode == ReaderTransitionMode.IOS_CURL) {
            iosCurl.begin(direction, window.current.widthPx, window.current.heightPx,
                curlDensity, animationScope, automatic = true, speed = latestPageTurnSpeed)
        }
        if (transitionMode == ReaderTransitionMode.SIMULATION) {
            curlRevealProgress = 1f
            curlTouchX = ReaderCurlTouchPolicy.programmaticX(direction, width)
            curlTouchY = ReaderCurlTouchPolicy.programmaticY(
                direction, curlTouchY, window.current.heightPx.toFloat(),
            )
            curlCornerY = ReaderCurlTouchPolicy.cornerY(
                direction, curlTouchY, window.current.heightPx.toFloat(),
            )
        }
        val target = if (direction == ReaderTurnDirection.PREVIOUS) width else -width
        applyTransition(ReaderPageTransition(direction, 0f, width, dragging = true))
        displayOffset = 0f
        settlePageTurn(ReaderTransitionDecision(target, commit = true))
    }

    fun startCurlRevealSnap() {
        curlRevealJob?.cancel()
        curlRevealProgress = 0f
        curlRevealJob = animationScope.launch {
            Animatable(0f).animateTo(
                1f,
                tween(100, easing = FastOutSlowInEasing),
            ) { curlRevealProgress = value }
        }
    }
    fun applyScrollResult(result: ReaderScrollResult, window: ReaderPageWindow) {
        val crossing = result.crossing
        if (crossing == null) {
            scrollOffset = result.offsetPx
            return
        }
        // 跨页换窗同步完成：宿主回调当帧返回新窗口，写入 pending 供本帧之后的
        // 绘制与手势直接使用（宿主 StateFlow 回声随后到达，仅确认不等待）。
        // 对照旧 View 版 ContentTextView.scroll 的同步折算语义。
        val newWindow = when (crossing) {
            ReaderScrollCrossing.PREVIOUS -> latestPreviousPage()
            ReaderScrollCrossing.NEXT -> latestNextPage()
        }
        if (newWindow == null) {
            // 邻章业务上存在但排版未就绪（旧 View 的"章节未加载"态）：这次越界偏移是
            // 相对邻页坐标系的，直接写入会把当前页画到页外。停在当前页边界（等同于
            // ReaderScrollPolicy 的 bottom 语义），装载完成后 current.id 变化会归零偏移。
            val current = window.current
            scrollOffset = if (crossing == ReaderScrollCrossing.NEXT && current != null) {
                minOf(0f, current.scrollViewportExtentPx() - current.scrollExtentPx)
            } else {
                0f
            }
            return
        }
        scrollOffset = result.offsetPx
        scrollOwnCrossing = true
        pendingPageBase = latestHostPages
        pendingPageWindow = newWindow
    }

    /**
     * 滚动路径触边界一律静默。
     *
     * 旧 View 的 `ScrollPageDelegate` 触边界时只把偏移钳回边界并重绘，没有任何提示；
     * "没有下一页"的 Toast 属于分页模式（[tapPageTurn] / `PageDelegate`）的行为。滚动
     * 模式保留它会变成连续滑动时的反复弹窗，因此这里显式吞掉，只留出可读的落点。
     */
    fun reportScrollBoundary(@Suppress("UNUSED_PARAMETER") direction: ReaderTurnDirection) {
        if (transitionMode != ReaderTransitionMode.SCROLL) latestPageBoundaryReached(direction)
    }

    fun tapScrollPage(direction: ReaderTurnDirection) {
        val window = currentPageWindow()
        val page = window.current ?: return
        // “保留一行”步距基于连续相邻页合成内容：短页叠加时，下下页的行也可能已露出。
        val distance = ReaderScrollPolicy.pageStep(
            page = page,
            offsetPx = scrollOffset,
            direction = direction,
            previous = window.previous,
            next = window.next,
            nextPlus = window.nextPlus,
        )
        pageMotionJob?.cancel()
        if (!ReaderGestureSettingsPolicy.animatesScrollPage(latestNoAnimationScrollPage)) {
            val window = currentPageWindow()
            val currentPage = window.current ?: return
            val result = ReaderScrollPolicy.apply(
                scrollOffset,
                distance,
                window.previous?.scrollExtentPx ?: 0f,
                currentPage.scrollExtentPx,
                currentPage.scrollViewportExtentPx(),
                ReaderPageNavigator.canTurnPrevious(window, latestHasPreviousChapter()),
                ReaderPageNavigator.canTurnNext(window, latestHasNextChapter()),
            )
            applyScrollResult(result, window)
            if (result.hitBoundary) reportScrollBoundary(direction)
            return
        }
        pageMotionJob = animationScope.launch {
            scrollMotionActive = true
            try {
                // 时长随步距缩放（旧 PageDelegate.startScroll：animationSpeed * |dy| / viewHeight）；
                // 固定帧数会让"保留一行"的短步距走成整屏的时长。
                val durationMillis = ReaderScrollPolicy.stepDurationMillis(
                    distance,
                    page.scrollViewportExtentPx(),
                    animationSpeedMillis = latestPageTurnSpeed.baseDurationMillis,
                )
                var lastValue = 0f
                Animatable(0f).animateTo(
                    distance,
                    tween(durationMillis = durationMillis, easing = LinearEasing),
                ) {
                    val delta = value - lastValue
                    lastValue = value
                    val window = currentPageWindow()
                    val currentPage = window.current ?: return@animateTo
                    val result = ReaderScrollPolicy.apply(
                        scrollOffset,
                        delta,
                        window.previous?.scrollExtentPx ?: 0f,
                        currentPage.scrollExtentPx,
                        currentPage.scrollViewportExtentPx(),
                        ReaderPageNavigator.canTurnPrevious(window, latestHasPreviousChapter()),
                        ReaderPageNavigator.canTurnNext(window, latestHasNextChapter()),
                    )
                    applyScrollResult(result, window)
                    // 触边界即停：与 fling 同一条中断路径（animateTo 的块里不能调用
                    // 挂起的 stop()，用异常跳出后在外层收尾）。
                    if (result.hitBoundary) throw ReaderScrollBoundaryReached()
                }
            } catch (_: ReaderScrollBoundaryReached) {
                reportScrollBoundary(direction)
            } finally {
                scrollMotionActive = false
            }
        }
    }
    fun dispatchTapAction(action: ReaderTapAction) {
        when (action) {
            ReaderTapAction.MENU -> onToggleMenu()
            ReaderTapAction.NEXT_PAGE -> if (transitionMode == ReaderTransitionMode.SCROLL) {
                tapScrollPage(ReaderTurnDirection.NEXT)
            } else tapPageTurn(ReaderTurnDirection.NEXT)
            ReaderTapAction.PREVIOUS_PAGE -> if (transitionMode == ReaderTransitionMode.SCROLL) {
                tapScrollPage(ReaderTurnDirection.PREVIOUS)
            } else tapPageTurn(ReaderTurnDirection.PREVIOUS)
            else -> latestTapAction(action)
        }
    }
    fun accessibilityPageTurn(direction: ReaderTurnDirection) {
        if (!ReaderProgrammaticTurnPolicy.shouldAccept(pageMotionJob?.isActive == true)) return
        clearSelectionForPageChange(ReaderPageChangeOrigin.PROGRAMMATIC)
        dispatchTapAction(
            if (direction == ReaderTurnDirection.PREVIOUS) {
                ReaderTapAction.PREVIOUS_PAGE
            } else {
                ReaderTapAction.NEXT_PAGE
            }
        )
    }
    fun showComposeAccessibilityMenu() {
        dispatchTapAction(ReaderTapAction.MENU)
    }
    LaunchedEffect(externalPageTurns) {
        externalPageTurns.collect { direction ->
            if (!ReaderProgrammaticTurnPolicy.shouldAccept(pageMotionJob?.isActive == true)) {
                return@collect
            }
            clearSelectionForPageChange(ReaderPageChangeOrigin.PROGRAMMATIC)
            displayOffset = 0f
            applyTransition(ReaderPageTransition())
            dispatchTapAction(
                if (direction == ReaderTurnDirection.PREVIOUS) {
                    ReaderTapAction.PREVIOUS_PAGE
                } else {
                    ReaderTapAction.NEXT_PAGE
                }
            )
        }
    }
    LaunchedEffect(externalSelectionCancels) {
        externalSelectionCancels.collect {
            textSelection = null
            selectionMagnifierSource = null
            selectionDragHandleCenter = null
            selectionDragEndpoint = null
            selectionMenuVisible = false
        }
    }
    LaunchedEffect(externalSelectionExtensions, transitionMode) {
        externalSelectionExtensions.collect { selection ->
            if (transitionMode == ReaderTransitionMode.SCROLL ||
                !selectionMenuVisible || textSelection != selection ||
                !latestSelectionEnabled || latestAutoPageActive || pageMotionJob?.isActive == true
            ) return@collect
            val window = currentPageWindow()
            val extended = selection.extendToNextPage(window) ?: return@collect
            val nextId = window.next?.id ?: return@collect
            val nextWindow = latestTurnToSelectionPage(nextId) ?: return@collect
            pendingPageBase = latestHostPages
            pendingPageWindow = nextWindow
            dismissSelectionMenu()
            textSelection = extended
            showSelectionMenu(extended, nextWindow)
        }
    }
    LaunchedEffect(externalSelections) {
        externalSelections.collect { selection ->
            // 旧 View 的搜索结果即真选区：建选区、带手柄，并按当前窗口弹一次选区菜单。
            clearSelectionForPageChange(ReaderPageChangeOrigin.PROGRAMMATIC)
            textSelection = selection
            selectionMagnifierSource = null
            selectionDragHandleCenter = null
            selectionDragEndpoint = null
            showSelectionMenu(selection, latestPages)
        }
    }
    LaunchedEffect(hostPages) {
        // pending 窗口的收尾：宿主回声（与 pending 同实例）到达后解除；外部换窗
        // （其他实例，如跳转/重排）直接丢弃 pending。偏移归零由下方 current.id
        // 效应依据 scrollOwnCrossing 决定，避免两个效应间执行顺序影响结果。
        if (pendingPageWindow != null && hostPages !== pendingPageBase) {
            pendingPageWindow = null
            pendingPageBase = null
        }
    }
    LaunchedEffect(current.id, current.layoutRevision, transitionMode) {
        if (ReaderCommittedTurnPolicy.shouldRelease(current.id, committedTurnPageId, committedTurnOriginId)) {
            displayOffset = 0f
            applyTransition(ReaderPageTransition())
            committedTurnPageId = null
            committedTurnOriginId = null
        }
        val ownCrossing = scrollOwnCrossing
        scrollOwnCrossing = false
        if (transitionMode != ReaderTransitionMode.SCROLL || !ownCrossing) {
            scrollOffset = 0f
        }
        if (pendingTurnOrigin != null && pendingTurnOrigin != current.id) {
            pageMotionJob?.cancel()
            pendingTurn = null
            pendingTurnOrigin = null
            displayOffset = 0f
            applyTransition(ReaderPageTransition())
        }
    }
    LaunchedEffect(current.layoutRevision) {
        val previousRevision = selectionLayoutRevision
        selectionLayoutRevision = current.layoutRevision
        val selection = textSelection
        if (ReaderSelectionLifecyclePolicy.shouldReanchorMenuAfterLayoutChange(
                hasSelection = selection != null,
                menuVisible = selectionMenuVisible,
                previousLayoutRevision = previousRevision,
                currentLayoutRevision = current.layoutRevision,
            ) && selection != null && !showSelectionMenu(selection, latestPages)
        ) {
            textSelection = null
            selectionMagnifierSource = null
            selectionDragHandleCenter = null
            selectionDragEndpoint = null
            dismissSelectionMenu()
        }
    }
    LaunchedEffect(
        autoPageActive,
        autoPagePaused,
        autoReadSpeedSeconds,
        transitionMode,
        isEInkMode,
        scrollMotionActive,
        current.id,
        textSelection,
    ) {
        if (!autoPageActive) {
            autoRevealPx = 0f
            autoPageRemainingMillis = ReaderAutoPagePolicy.pageDurationMillis(autoReadSpeedSeconds)
            return@LaunchedEffect
        }
        if (autoPagePaused) return@LaunchedEffect
        // 滚动动画期间挂起：对照旧 View 的 ReadView.onScrollAnimStart/Stop →
        // autoPager.pause()/resume()，避免 fling / 点击步距与自动滚屏叠加。
        if (scrollMotionActive) return@LaunchedEffect
        if (ReaderAutoPagePolicy.visualMode(isEInkMode) == ReaderAutoPageVisualMode.DISCRETE) {
            // 旧 `AutoPager` 的电子墨水分支：`pause()` 只 removeCallbacks，`resume()` 重新
            // `postDelayed(this, autoReadSpeed * 1000L)` —— **整段重新计时**，不保留剩余时间。
            autoRevealPx = 0f
            delay(autoPageRemainingMillis)
            autoPageRemainingMillis = ReaderAutoPagePolicy.pageDurationMillis(autoReadSpeedSeconds)
            if (!canTurn(ReaderTurnDirection.NEXT)) latestAutoPageStop() else latestNextPage()
            return@LaunchedEffect
        }
        var previousFrame = withFrameNanos { it }
        while (true) {
            val frame = withFrameNanos { it }
            val elapsedMs = (frame - previousFrame) / 1_000_000f
            previousFrame = frame
            if (transitionMode == ReaderTransitionMode.SCROLL) {
                val window = currentPageWindow()
                val page = window.current ?: continue
                val viewport = page.scrollViewportExtentPx()
                val delta = viewport /
                    ReaderAutoPagePolicy.pageDurationMillis(autoReadSpeedSeconds).toFloat() * elapsedMs
                val result = ReaderScrollPolicy.apply(
                    scrollOffset,
                    -delta,
                    window.previous?.scrollExtentPx ?: 0f,
                    page.scrollExtentPx,
                    page.scrollViewportExtentPx(),
                    ReaderPageNavigator.canTurnPrevious(window, latestHasPreviousChapter()),
                    ReaderPageNavigator.canTurnNext(window, latestHasNextChapter())
                )
                applyScrollResult(result, window)
                // 滚动模式到书末不自动关闭自动翻页：旧 View 的 AutoPager.computeOffset 在
                // isScroll 分支只把累计偏移交给 curPage.scroll() 钳制，"失败即 stop"这条
                // 路径只存在于分页模式的 progress >= height 分支。这里同样保持开关开启态，
                // 由用户停止，避免翻到书末自动阅读被悄悄关掉。
            } else {
                val viewport = current.heightPx.toFloat().coerceAtLeast(1f)
                val delta = viewport /
                    ReaderAutoPagePolicy.pageDurationMillis(autoReadSpeedSeconds).toFloat() * elapsedMs
                autoRevealPx += delta
                if (autoRevealPx >= viewport) {
                    if (!canTurn(ReaderTurnDirection.NEXT)) {
                        latestAutoPageStop()
                        break
                    }
                    latestNextPage()
                    autoRevealPx = 0f
                }
            }
        }
    }
    val bookmarkDescription = stringResource(io.legado.app.R.string.a11y_page_bookmarked)
    val previousPageDescription = stringResource(io.legado.app.R.string.prev_page)
    val nextPageDescription = stringResource(io.legado.app.R.string.next_page)
    val menuDescription = stringResource(io.legado.app.R.string.menu)
    val accessibilityPage = ReaderAccessibilityPolicy.snapshot(pages)
    Box(modifier
        .clearAndSetSemantics {
            accessibilityPage?.let { page ->
                text = AnnotatedString(page.text)
                if (page.isBookmarked) stateDescription = bookmarkDescription
                verticalScrollAxisRange = ScrollAxisRange(
                    value = { if (page.canGoPrevious) 1f else 0f },
                    maxValue = {
                        (if (page.canGoPrevious) 1f else 0f) +
                                (if (page.canGoNext) 1f else 0f)
                    },
                )
                onClick(label = menuDescription) {
                    showComposeAccessibilityMenu()
                    true
                }
                scrollBy { x, y ->
                    val amount = if (abs(y) >= abs(x)) y else x
                    when {
                        amount > 0f && page.canGoNext -> {
                            accessibilityPageTurn(ReaderTurnDirection.NEXT)
                            true
                        }

                        amount < 0f && page.canGoPrevious -> {
                            accessibilityPageTurn(ReaderTurnDirection.PREVIOUS)
                            true
                        }

                        else -> false
                    }
                }
                customActions = buildList {
                    if (page.canGoPrevious) add(CustomAccessibilityAction(previousPageDescription) {
                        accessibilityPageTurn(ReaderTurnDirection.PREVIOUS)
                        true
                    })
                    if (page.canGoNext) add(CustomAccessibilityAction(nextPageDescription) {
                        accessibilityPageTurn(ReaderTurnDirection.NEXT)
                        true
                    })
                }
            }
        }
        .clipToBounds()
        .background(backgroundColor)
        // Foundation 在 API 28 以下将其降级为 no-op；这里无需另建低版本的昂贵位图快照。
        .magnifier(sourceCenter = { selectionMagnifierSource ?: Offset.Unspecified }, zoom = 1.2f)
        .pointerInput(transitionMode, current.widthPx, current.heightPx, configuredTouchSlopPx) {
            val pageTouchSlop = ReaderGestureSettingsPolicy.touchSlopPx(
                viewConfiguration.touchSlop,
                configuredTouchSlopPx,
            )
            // 长按后进拖选的阈值不跟随 pageTouchSlop：后者是防误触翻页设置，可配到 1000px。
            val selectionDragSlop = ReaderGestureSettingsPolicy.selectionDragSlopPx(
                viewConfiguration.touchSlop,
            )
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                latestReaderInteraction()
                pageMotionJob?.cancel()
                curlRevealJob?.cancel()
                curlRevealProgress = 1f
                // 翻页收尾被打断时在此同步提交；宿主当帧返回新窗口，但组合要等下一帧，
                // 手势必须改用返回的窗口命中，否则长按会选中已不在屏幕上的旧页。
                val turnOriginId = pendingTurnOrigin
                val turnedWindow = completePendingTurn()
                // 已提交但尚未组合的新页，继续保留上一帧；此时归零会把旧页闪回原位。
                val turnedId = turnedWindow?.current?.id
                if (turnedId != null) {
                    committedTurnPageId = turnedId
                    committedTurnOriginId = turnOriginId
                }
                if (committedTurnPageId == null) {
                    displayOffset = 0f
                    applyTransition(ReaderPageTransition())
                }
                if (transitionMode == ReaderTransitionMode.IOS_CURL) {
                    iosCurl.reset()
                    iosCurl.down(size.width, size.height, density, down.position.x, down.position.y,
                        down.uptimeMillis, canTurn(ReaderTurnDirection.PREVIOUS, currentPageWindow()),
                        canTurn(ReaderTurnDirection.NEXT, currentPageWindow()), pageTouchSlop)
                }
                bookmarkReturnJob?.cancel()
                bookmarkOffset = 0f
                bookmarkArmed = false
                bookmarkWillRemove = latestHasBookmark()
                val bookmarkEnabled = latestSwipeToBookmarkEnabled && textSelection == null
                curlTouchY = down.position.y
                val velocityTracker =
                    VelocityTracker().also { it.addPosition(down.uptimeMillis, down.position) }
                var total = Offset.Zero
                var lastHorizontalDelta = 0f
                var horizontalTurn = false
                var horizontalDrag: ReaderHorizontalDrag? = null
                var horizontalCapturedY = down.position.y
                var bookmarkDrag = false
                var bookmarkReleased = false
                var scrollDrag = false
                var scrollHitBoundary: ReaderTurnDirection? = null
                var movedPastSlop = false
                var longPressed = false
                var selectionDragState = ReaderSelectionDragState()
                var grabbingStart = false
                var grabbingEnd = false
                var grabbedEndpoint: ReaderSelectionEndpoint? = null
                var handleGrabOffset = Offset.Zero
                var handleHasMoved = false
                var suppressTap = false
                var pointerPosition = down.position
                val downWindow = turnedWindow ?: currentPageWindow()
                val downSelectionLayout = pageViewportLayout(downWindow)
                val downPlacement = downSelectionLayout.pageAt(down.position.x, down.position.y)
                val downPage = downPlacement?.page ?: downWindow.current
                val downPageY = downPlacement?.localY(down.position.y) ?: down.position.y
                textSelection?.let { selection ->
                    val (start, end) = selectionHandleBounds(selection, downWindow)
                    // 命中点必须是实际绘制出来的圆心，不能仍以文字行底为中心。保留较大的
                    // 28dp 热区，让圆下方的正文也能作为把手的触控区域，但坐标仍以圆心换算。
                    val handleHitRadius = 28f * density
                    val startCenter = start?.let {
                        Offset(
                            it.left,
                            it.bottom + selectionHandleRadiusPx,
                        )
                    }
                    val endCenter = end?.let {
                        Offset(
                            it.right,
                            it.bottom + selectionHandleRadiusPx,
                        )
                    }

                    fun handleDistance(x: Float, top: Float, center: Offset): Float {
                        // 竖线与圆视作同一个胶囊形手柄：求手指到“竖线顶端—圆心”
                        // 中轴线的最短距离，再用统一热区判断。
                        val nearestY = down.position.y.coerceIn(top, center.y)
                        return Offset(x, nearestY).minus(down.position).getDistance()
                    }

                    val startDistance = if (start != null && startCenter != null) {
                        handleDistance(start.left, start.top, startCenter)
                    } else {
                        Float.POSITIVE_INFINITY
                    }
                    val endDistance = if (end != null && endCenter != null) {
                        handleDistance(end.right, end.top, endCenter)
                    } else {
                        Float.POSITIVE_INFINITY
                    }
                    when {
                        startDistance <= endDistance && startDistance <= handleHitRadius -> {
                            grabbingStart = true
                            grabbedEndpoint = selection.visualStartEndpoint()
                            handleGrabOffset = down.position - checkNotNull(startCenter)
                        }

                        endDistance <= handleHitRadius -> {
                            grabbingEnd = true
                            grabbedEndpoint = selection.visualEndEndpoint()
                            handleGrabOffset = down.position - checkNotNull(endCenter)
                        }
                    }
                    selectionDragEndpoint = grabbedEndpoint
                    selectionDragHandleCenter = null
                    if (!grabbingStart && !grabbingEnd) {
                        textSelection = null
                        selectionMagnifierSource = null
                        selectionDragEndpoint = null
                        dismissSelectionMenu()
                        suppressTap = true
                    } else dismissSelectionMenu()
                }
                val longPressJob = animationScope.launch {
                    // 旧 `ReadView.longPressTimeout = 600L`（不是平台 longPressTimeout）。
                    delay(LONG_PRESS_TIMEOUT_MILLIS)
                    if (movedPastSlop || grabbingStart || grabbingEnd) return@launch
                    // 旧版长按一旦成立就吞掉这次抬手（`ReadView`: `if (!longPressed && !pressOnTextSelected) onSingleTapUp()`）：
                    // 即使没命中文字/元素，也不该再执行点击分区动作（否则长按空白处会翻页）。
                    longPressed = true
                    val page = downPage ?: return@launch
                    val element = page.elementAt(down.position.x, downPageY)
                    if (element != null && onElementLongPress(
                            element,
                            down.position.x,
                            down.position.y
                        )
                    ) {
                        return@launch
                    }
                    if (!latestSelectionEnabled || latestAutoPageActive) return@launch
                    ReaderSelectionPolicy.startWord(page, down.position.x, downPageY)?.let {
                        textSelection = it
                        selectionMagnifierSource = selectionCursorCenter(
                            it,
                            ReaderSelectionEndpoint.FOCUS,
                        )
                        if (latestSelectionHapticsEnabled) {
                            hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
                        }
                    }
                }
                var released = false
                try {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Main)
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (change.isConsumed) break
                        if (transitionMode == ReaderTransitionMode.IOS_CURL) {
                            event.changes.filter { it.id != down.id && it.pressed && !it.previousPressed }
                                .forEach { iosCurl.event(CurlTouchKind.Down, it.position.x,
                                    it.position.y, it.uptimeMillis, pointer = 1) }
                            iosCurl.event(if (change.pressed) CurlTouchKind.Move else CurlTouchKind.Up,
                                change.position.x, change.position.y, change.uptimeMillis)
                        }
                        pointerPosition = change.position
                        if (!change.pressed) {
                            released = true; break
                        }
                        val moveDelta = change.positionChange()
                        total += moveDelta
                        // Match HorizontalPageDelegate's final non-zero movement direction.
                        if (moveDelta.x != 0f) {
                            lastHorizontalDelta = moveDelta.x
                        }
                        curlTouchY = change.position.y
                        velocityTracker.addPosition(change.uptimeMillis, change.position)
                        if (total.getDistance() >= pageTouchSlop) {
                            movedPastSlop = true
                            if (!longPressed && !grabbingStart && !grabbingEnd) longPressJob.cancel()
                        }
                        if (longPressed || grabbingStart || grabbingEnd) {
                            val selection = textSelection
                            val movingEndpoint = grabbedEndpoint ?: ReaderSelectionEndpoint.FOCUS
                            // 长按刚成立时的手抖不该破坏整词选区：越过拖选阈值前保持初始
                            // selection，只更新放大镜位置。把手拖动不受阈值限制（见
                            // ReaderSelectionDragState.handleGrabbed）。
                            selectionDragState = selectionDragState.update(
                                longPressed = longPressed,
                                handleGrabbed = grabbingStart || grabbingEnd,
                                distancePx = total.getDistance(),
                                dragSlopPx = selectionDragSlop,
                            )
                            if (!selectionDragState.started) {
                                selectionMagnifierSource = selection?.let {
                                    selectionCursorCenter(it, movingEndpoint)
                                }
                                change.consume()
                                continue
                            }
                            // PointerInput 会先派发一个与 DOWN 位置相同的事件。把手尚未移动时
                            // 不能再用行底去 hit-test，否则该边界可能直接吸附到下一行。
                            if (grabbedEndpoint != null && !handleHasMoved) {
                                handleHasMoved = change.position != down.position
                                if (!handleHasMoved) {
                                    selectionMagnifierSource = selection?.let {
                                        selectionCursorCenter(it, movingEndpoint)
                                    }
                                    change.consume()
                                    continue
                                }
                            }
                            if (grabbedEndpoint != null) {
                                // 固定 DOWN 时手指相对圆心的二维偏移。跨字符、跨行后都不能
                                // 用新的文字 bounds 重算，否则手指会从圆上滑到竖线上。
                                selectionDragHandleCenter = change.position - handleGrabOffset
                            }
                            val draggedHandleCenter = selectionDragHandleCenter
                            val cursorViewportX = draggedHandleCenter?.x ?: change.position.x
                            val cursorViewportY = draggedHandleCenter?.let {
                                it.y - selectionHandleRadiusPx
                            } ?: change.position.y
                            val placement = pageViewportLayout()
                                .pageAt(cursorViewportX, cursorViewportY)
                            if (placement != null && selection != null) {
                                val page = placement.page
                                val pageY = placement.localY(cursorViewportY)
                                val hit =
                                    ReaderSelectionPolicy.start(page, cursorViewportX, pageY)
                                        ?: if (grabbedEndpoint != null) {
                                            ReaderSelectionPolicy.snapToText(
                                                page,
                                                cursorViewportX,
                                                pageY
                                            )?.let {
                                                ReaderSelection(
                                                    page.id.chapterIndex,
                                                    it.chapterPosition,
                                                    it.chapterPosition,
                                                    it.emphasized
                                                )
                                            }
                                        } else {
                                            null
                                        }
                                // 滚动模式堆叠的下邻页属于下一章，允许选区跨过去（旧 View 的
                                // 选区分词同样覆盖 relativePage 0..2）；分页模式保持单章。
                                val canCrossChapter =
                                    transitionMode == ReaderTransitionMode.SCROLL
                                if (hit != null && (canCrossChapter ||
                                            hit.chapterIndex == selection.chapterIndex)
                                ) {
                                    val updatedSelection = when {
                                        grabbedEndpoint != null -> selection.moveEndpoint(
                                            grabbedEndpoint,
                                            hit.anchor,
                                            hit.anchorIsTitle,
                                            chapter = hit.chapterIndex,
                                        )

                                        else -> ReaderSelectionPolicy.extend(
                                            selection,
                                            page,
                                            cursorViewportX,
                                            pageY,
                                            allowChapterCrossing = canCrossChapter,
                                        )
                                    }
                                    if (updatedSelection != selection) {
                                        textSelection = updatedSelection
                                        if (latestSelectionHapticsEnabled) {
                                            hapticFeedback.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        }
                                    }
                                    selectionMagnifierSource = selectionCursorCenter(
                                        updatedSelection,
                                        movingEndpoint,
                                        draggedHandleCenter = draggedHandleCenter,
                                    )
                                } else {
                                    selectionMagnifierSource = selectionCursorCenter(
                                        selection,
                                        movingEndpoint,
                                        draggedHandleCenter = draggedHandleCenter,
                                    )
                                }
                                change.consume()
                            }
                            continue
                        }
                        if (!horizontalTurn && !bookmarkDrag && !scrollDrag && total.getDistance() >= pageTouchSlop) {
                            val pull = pullBookmark(
                                total,
                                size.height.toFloat(),
                                density,
                                transitionMode,
                                bookmarkEnabled
                            )
                            if (!bookmarkReleased) {
                                val claim = PullBookmarkGesture.claim(bookmarkReleased, pull)
                                bookmarkDrag = claim.isDragging
                                // Match the View reader: once the first post-slop sample is not a
                                // pull candidate, this gesture belongs to page turning/scrolling and
                                // must not be reclaimed by a later diagonal direction change.
                                bookmarkReleased = claim.isReleased
                            }
                            // 滚动模式斜滑：只看 Y 分量是否过 touchSlop，不跟 X 比大小。
                            // 要求 Y 主导会让 |dx| >= |dy| 的斜滑无人认领（SCROLL 无横向翻页），
                            // 页面滑不动；认领后只用 moveDelta.y 滚，见下面的 scrollDrag 分支。
                            scrollDrag = transitionMode == ReaderTransitionMode.SCROLL &&
                                    ReaderMainAxisPolicy.isVerticalScroll(total.y, pageTouchSlop)
                            horizontalTurn = !bookmarkDrag && !scrollDrag &&
                                    (if (transitionMode == ReaderTransitionMode.IOS_CURL)
                                        iosCurl.recognizedDirection != null
                                    else ReaderMainAxisPolicy.canStartPageTurn(total.x, transitionMode))
                            if (horizontalTurn) {
                                horizontalDrag = if (transitionMode == ReaderTransitionMode.IOS_CURL)
                                    iosCurl.recognizedDirection?.let { ReaderHorizontalDrag(total.x, it) }
                                else ReaderHorizontalDrag.capture(total.x)
                                horizontalCapturedY = change.position.y
                                if (transitionMode == ReaderTransitionMode.SIMULATION) startCurlRevealSnap()
                            }
                        }
                        if (bookmarkDrag) {
                            val pull = pullBookmark(
                                total,
                                size.height.toFloat(),
                                density,
                                transitionMode,
                                bookmarkEnabled
                            )
                            bookmarkOffset = pull.pageOffsetPx
                            bookmarkArmed = pull.isArmed
                            if (pull.isCandidate) {
                                change.consume()
                            } else {
                                // Once handed to page turning, this gesture must never reclaim the pull.
                                bookmarkDrag = false
                                bookmarkReleased = true
                                // The legacy reader restores curPage before forwarding MOVE to its
                                // page delegate. Leaving this translation in place makes cover/slide
                                // turns travel diagonally and can persist until the next DOWN.
                                bookmarkArmed = false
                                bookmarkOffset = 0f
                                horizontalTurn =
                                    (if (transitionMode == ReaderTransitionMode.IOS_CURL)
                                        iosCurl.recognizedDirection != null
                                    else ReaderMainAxisPolicy.canStartPageTurn(total.x, transitionMode))
                                if (horizontalTurn) {
                                    horizontalDrag = if (transitionMode == ReaderTransitionMode.IOS_CURL)
                                        iosCurl.recognizedDirection?.let { ReaderHorizontalDrag(total.x, it) }
                                    else ReaderHorizontalDrag.capture(total.x)
                                    horizontalCapturedY = change.position.y
                                    if (transitionMode == ReaderTransitionMode.SIMULATION) startCurlRevealSnap()
                                }
                            }
                        }
                        if (horizontalTurn && transitionMode != ReaderTransitionMode.SCROLL) {
                            applyTransition(
                                horizontalDrag?.transition(
                                    total.x, size.width.toFloat(),
                                    ReaderPageNavigator.canTurnPrevious(
                                        latestPages,
                                        latestHasPreviousChapter(),
                                    ),
                                    ReaderPageNavigator.canTurnNext(
                                        latestPages,
                                        latestHasNextChapter(),
                                    ),
                                ) ?: ReaderPageTransition(pageExtentPx = size.width.toFloat())
                            )
                            transition.direction?.takeIf { transitionMode == ReaderTransitionMode.SIMULATION }
                                ?.let {
                                    curlTouchX = ReaderCurlTouchPolicy.dragX(
                                        it,
                                        change.position.x,
                                        size.width.toFloat(),
                                    )
                                    curlCornerY = ReaderCurlTouchPolicy.cornerY(
                                        it, horizontalCapturedY, size.height.toFloat(),
                                    )
                                    curlTouchY = ReaderCurlTouchPolicy.dragY(
                                        it,
                                        horizontalCapturedY,
                                        change.position.y,
                                        size.height.toFloat(),
                                    )
                                }
                            displayOffset = transition.offsetPx
                            if (transitionMode == ReaderTransitionMode.IOS_CURL && transition.dragging) {
                                if (iosCurl.config == null) {
                                    iosCurl.begin(requireNotNull(transition.direction), size.width, size.height,
                                        density, animationScope, automatic = false, speed = latestPageTurnSpeed)
                                }
                                iosCurl.drag()
                            }
                            change.consume()
                        } else if (scrollDrag) {
                            val window = currentPageWindow()
                            val page = window.current
                            if (page != null) {
                                val result = ReaderScrollPolicy.apply(
                                    scrollOffset,
                                    moveDelta.y,
                                    window.previous?.scrollExtentPx ?: 0f,
                                    page.scrollExtentPx,
                                    page.scrollViewportExtentPx(),
                                    ReaderPageNavigator.canTurnPrevious(
                                        window,
                                        latestHasPreviousChapter(),
                                    ),
                                    ReaderPageNavigator.canTurnNext(window, latestHasNextChapter())
                                )
                                applyScrollResult(result, window)
                                if (result.hitBoundary) {
                                    scrollHitBoundary = if (moveDelta.y > 0f) {
                                        ReaderTurnDirection.PREVIOUS
                                    } else {
                                        ReaderTurnDirection.NEXT
                                    }
                                }
                                change.consume()
                            }
                        }
                    }
                } finally {
                    longPressJob.cancel()
                    selectionDragHandleCenter = null
                    selectionDragEndpoint = null
                    if (!released) {
                        bookmarkArmed = false
                        bookmarkOffset = 0f
                        // A competing gesture or pointer cancellation does not deliver UP.
                        // Do not discard an in-progress horizontal curl here: it has the same
                        // visual contract as a released-but-uncommitted turn and must return
                        // through the curl's natural cancel path (previous-page curls go left).
                        if (horizontalTurn && transition.dragging) {
                            settlePageTurn(ReaderTransitionDecision(0f, commit = false))
                        } else {
                            displayOffset = 0f
                            applyTransition(ReaderPageTransition())
                        }
                    }
                }
                if (released) latestReaderInteraction()
                if (longPressed || grabbingStart || grabbingEnd) {
                    val selection = textSelection
                    selectionMagnifierSource = null
                    if (released && selection != null) {
                        val window = latestPages
                        showSelectionMenu(selection, window)
                    }
                    return@awaitEachGesture
                }
                if (bookmarkDrag) {
                    val releasePull = pullBookmark(
                        pointerPosition - down.position,
                        size.height.toFloat(),
                        density,
                        transitionMode,
                        bookmarkEnabled,
                    )
                    if (released && releasePull.isCandidate) {
                        bookmarkOffset = releasePull.pageOffsetPx
                    }
                    if (released && PullBookmarkGesture.shouldToggleOnRelease(
                            bookmarkDrag,
                            releasePull
                        )
                    ) {
                        latestToggleBookmark()
                    }
                    bookmarkArmed = false
                    bookmarkReturnJob = animationScope.launch {
                        Animatable(bookmarkOffset).animateTo(
                            0f, tween(PullBookmarkDefaults.RETURN_DURATION_MILLIS),
                        ) { bookmarkOffset = value }
                    }
                } else if (scrollDrag) {
                    if (scrollHitBoundary == null) {
                        // 触边界已在拖拽期间把偏移钳住，松手不再启动 fling（也不提示，
                        // 见 [reportScrollBoundary]）。
                        val velocity = if (released) velocityTracker.calculateVelocity().y else 0f
                        pageMotionJob = animationScope.launch {
                            scrollMotionActive = true
                            try {
                                var lastValue = 0f
                                Animatable(0f).animateDecay(velocity, scrollDecay) {
                                    val delta = value - lastValue
                                    lastValue = value
                                    val window = currentPageWindow()
                                    val page = window.current ?: return@animateDecay
                                    val result = ReaderScrollPolicy.apply(
                                        scrollOffset,
                                        delta,
                                        window.previous?.scrollExtentPx ?: 0f,
                                        page.scrollExtentPx,
                                        page.scrollViewportExtentPx(),
                                        ReaderPageNavigator.canTurnPrevious(
                                            window,
                                            latestHasPreviousChapter(),
                                        ),
                                        ReaderPageNavigator.canTurnNext(
                                            window,
                                            latestHasNextChapter(),
                                        ),
                                    )
                                    applyScrollResult(result, window)
                                    if (result.hitBoundary) throw ReaderScrollBoundaryReached()
                                }
                            } catch (_: ReaderScrollBoundaryReached) {
                                // Reaching the first/last content boundary ends the fling immediately.
                                // 旧 View 的 ScrollPageDelegate 同样只是停住，不弹提示。
                            } finally {
                                scrollMotionActive = false
                            }
                        }
                    }
                } else if (horizontalTurn && transition.dragging) {
                    val fade = transitionMode == ReaderTransitionMode.FADE
                    if (transitionMode == ReaderTransitionMode.IOS_CURL) {
                        val direction = requireNotNull(transition.direction)
                        val (commit, velocity) = iosCurl.release(direction, cancelled = !released)
                        val target = if (!commit) 0f else if (direction == ReaderTurnDirection.NEXT)
                            -transition.pageExtentPx else transition.pageExtentPx
                        settlePageTurn(ReaderTransitionDecision(target, commit), velocity)
                    } else settlePageTurn(
                        ReaderPageTransitionPolicy.release(
                            transition,
                            velocityPxPerSecond = if (fade) 0f else velocityTracker.calculateVelocity().x,
                            commitProgress = if (fade) 0.1f else 0.35f,
                            cancelled = !released,
                            lastDragDeltaPx = if (fade) null else lastHorizontalDelta,
                        )
                    )
                } else if (released && horizontalTurn) {
                    transition.direction?.let(latestPageBoundaryReached)
                } else if (released && !suppressTap && total.getDistance() < pageTouchSlop) {
                    // 元素命中复用 DOWN 时刻的布局：与长按同一坐标系，且不被
                    // 松手前可能发生的窗口替换干扰。
                    val hitPage = downPlacement?.page
                    val hitElement = hitPage?.elementAt(down.position.x, downPageY)
                    val elementHandled = if (
                        hitPage != null && hitElement is ReaderElement.Text &&
                        hitElement.markingId != null
                    ) {
                        val markingElements = hitPage.elements
                            .filterIsInstance<ReaderElement.Text>()
                            .filter { it.markingId == hitElement.markingId }
                            .sortedBy { it.chapterPosition }
                        val first = markingElements.firstOrNull()
                        val last = markingElements.lastOrNull()
                        if (first != null && last != null && onElementClick(hitElement)) {
                            val markingSelection = ReaderSelection(
                                chapterIndex = hitPage.id.chapterIndex,
                                anchor = first.chapterPosition,
                                focus = last.chapterPosition,
                                anchorIsTitle = first.emphasized,
                                focusIsTitle = last.emphasized,
                            )
                            textSelection = markingSelection
                            showSelectionMenu(markingSelection, downWindow)
                            true
                        } else false
                    } else {
                        hitElement?.let(onElementClick) == true
                    }
                    if (elementHandled) {
                        // Element actions take precedence over reader tap zones.
                    } else dispatchTapAction(
                        latestTapActionGrid.actionAt(
                            down.position.x,
                            down.position.y,
                            size.width.toFloat(),
                            size.height.toFloat(),
                        )
                    )
                }
            }
        }) {
        if (ReaderViewportLayerPolicy.usesFixedBackground(transitionMode)) {
            ReaderBackgroundSurface(
                pageBackgroundImage,
                backgroundImageAlpha,
                Modifier.fillMaxSize(),
            )
        }
        if (transitionMode == ReaderTransitionMode.SCROLL) {
            Box(Modifier
                .fillMaxSize()
                .drawWithContent {
                    // 跨页当帧 ScrollPageStack 已读取 pending 窗口；裁剪必须读同一个窗口，
                    // 否则相邻页气泡滑入时仍按上一窗的外沿截断。
                    val contentClip = currentPageWindow().contentClipRect()
                        ?: return@drawWithContent
                    // 对照旧 View 的固定 visibleRect：上下只留字形余量，防止邻页/气泡
                    // 撑开正文边距；左右仍容纳九宫格气泡，避免把两侧边条裁成平口。
                    clipRect(
                        left = contentClip.left,
                        top = contentClip.top,
                        right = contentClip.right,
                        bottom = contentClip.bottom,
                    ) {
                        this@drawWithContent.drawContent()
                    }
                }) {
                ScrollPageStack(
                    redrawSignal = redrawSignal,
                    windowProvider = { currentPageWindow() },
                    offsetYState = scrollOffsetState,
                    selection = selectionColor,
                    readAloud = textAccentColor,
                    solidBackground = solidPageBackground(backgroundColor, pageBackgroundImage, backgroundImageAlpha),
                    selectionProvider = { textSelection },
                    selectionPreviewStyle = selectionPreviewStyle,
                    cachedImage = cachedImage,
                    loadImage = loadImage,
                )
            }
        } else if (transitionMode == ReaderTransitionMode.IOS_CURL) {
            IosCurlPageStack(
                pages = pages,
                direction = composedTurnDirection,
                turn = iosCurl,
                redrawSignal = redrawSignal,
                snapshots = pageSnapshots,
                baseLayer = baseSnapshotLayer,
                revealLayer = revealSnapshotLayer,
                background = backgroundColor,
                snapshotKey = { page, width, height ->
                    pageSnapshotKey(page, backgroundColor, pageBackgroundImage, backgroundImageAlpha,
                        selectionColor, textAccentColor, textSelection, selectionPreviewStyle, width, height)
                },
                settled = { it.isSnapshotSettled(cachedImage) },
            ) { page ->
                ReaderPageCanvas(page, backgroundColor, pageBackgroundImage, backgroundImageAlpha,
                    selectionColor, textAccentColor, Modifier.fillMaxSize(), textSelection,
                    selectionPreviewStyle, cachedImage, loadImage, redrawSignal = redrawSignal)
            }
        } else if (transitionMode == ReaderTransitionMode.GOOGLE_CURL && composedTurnDirection != null) {
            GoogleCurlPageStack(
                pages = pages,
                direction = composedTurnDirection,
                progress = { (abs(displayOffset) / current.widthPx.coerceAtLeast(1)).coerceIn(0f, 1f) },
                redrawSignal = redrawSignal,
                snapshots = pageSnapshots,
                baseLayer = baseSnapshotLayer,
                revealLayer = revealSnapshotLayer,
                snapshotKey = { page, width, height ->
                    pageSnapshotKey(page, backgroundColor, pageBackgroundImage, backgroundImageAlpha,
                        selectionColor, textAccentColor, textSelection, selectionPreviewStyle, width, height)
                },
                settled = { it.isSnapshotSettled(cachedImage) },
                onReady = { googleCurlReady = true },
            ) { page ->
                ReaderPageCanvas(page, backgroundColor, pageBackgroundImage, backgroundImageAlpha,
                    selectionColor, textAccentColor, Modifier.fillMaxSize(), textSelection,
                    selectionPreviewStyle, cachedImage, loadImage, redrawSignal = redrawSignal)
            }
        } else if (transitionMode == ReaderTransitionMode.SIMULATION && composedTurnDirection != null) {
            SimulationPageStack(
                redrawSignal = redrawSignal,
                pages = pages,
                direction = composedTurnDirection,
                pageExtentPx = current.widthPx.toFloat(),
                pageOffsetPx = { displayOffset },
                touchX = { curlTouchX },
                touchY = { curlTouchY },
                cornerY = { curlCornerY },
                revealProgress = { curlRevealProgress },
                snapshots = pageSnapshots,
                baseLayer = baseSnapshotLayer,
                revealLayer = revealSnapshotLayer,
                background = backgroundColor,
                backgroundImage = pageBackgroundImage,
                backgroundImageAlpha = backgroundImageAlpha,
                selection = selectionColor,
                readAloud = textAccentColor,
                activeSelection = textSelection,
                selectionPreviewStyle = selectionPreviewStyle,
                cachedImage = cachedImage,
                loadImage = loadImage
            )
        } else {
            // Cover/Slide/Fade/无动画：本回合画哪几页只由低频的 [turnDirection] 决定，
            // 位移与透明度在 layer 块（layer 属性期）现读，因此拖拽与收尾帧**零重组**。
            // 页内容由 `graphicsLayer` 自带的 RenderNode 缓存，只有页内容变化才会重录——
            // 等价于旧 View 的 Cover/Slide/Fade delegate：手势开始 `setBitmap()` 截一次，
            // 之后每帧只 `withTranslation` / `withClip` / `setAlpha` 画 recorder。
            val turnPreview = ReaderPageTransition(
                direction = composedTurnDirection,
                offsetPx = 0f,
                pageExtentPx = 1f,
                dragging = composedTurnDirection != null,
            ).transforms(transitionMode)
            @Composable
            fun PageLayer(page: ReaderPage, role: PagedLayerRole, offsetY: () -> Float) {
                val coverClipModifier = if (
                    (transitionMode == ReaderTransitionMode.COVER || transitionMode == ReaderTransitionMode.PARALLAX) &&
                    role == PagedLayerRole.NEXT &&
                    composedTurnDirection == ReaderTurnDirection.NEXT
                ) {
                    Modifier.drawWithContent {
                        val revealLeft = (size.width + displayOffset).coerceIn(0f, size.width)
                        clipRect(
                            left = revealLeft,
                            top = 0f,
                            right = size.width,
                            bottom = size.height
                        ) {
                            this@drawWithContent.drawContent()
                        }
                    }
                } else Modifier

                ReaderPageCanvas(
                    page, backgroundColor, pageBackgroundImage, backgroundImageAlpha, selectionColor, textAccentColor,
                    Modifier
                        .fillMaxSize()
                        .then(coverClipModifier)
                        .graphicsLayer {
                            val transform = ReaderPageTransitionPolicy.forComposedWindow(
                                transition.copy(offsetPx = displayOffset),
                                current.id,
                                committedTurnPageId,
                            )
                                .transforms(transitionMode)
                                .forRole(role)
                            if (transform == null) {
                                // 与本回合方向不一致（理论上被上面的预览挡住）：显式隐藏，
                                // 避免残留上一次的位移把邻页留在屏幕上。
                                alpha = 0f
                                return@graphicsLayer
                            }
                            translationX = transform.translationX
                            translationY = offsetY() + transform.translationY
                            alpha = transform.alpha
                        },
                    textSelection,
                    selectionPreviewStyle,
                    cachedImage,
                    loadImage,
                    redrawSignal = redrawSignal,
                )
            }
            // 只借 `transforms()` 判断"本回合哪些页参与绘制"与绘制顺序；位移/透明度不用它的值，
            // 因为那些值必须留到 layer 期现读。
            val currentOnTop = turnPreview.currentOnTop
            val drawsNext = turnPreview.next != null
            val drawsPrevious = turnPreview.previous != null
            val orderedPages = buildList {
                if (currentOnTop && drawsNext) {
                    pages.next?.let { add(it to PagedLayerRole.NEXT) }
                }
                add(current to PagedLayerRole.CURRENT)
                if (drawsPrevious) {
                    pages.previous?.let { add(it to PagedLayerRole.PREVIOUS) }
                }
                if (!currentOnTop && drawsNext) {
                    pages.next?.let { add(it to PagedLayerRole.NEXT) }
                }
            }
            // 翻页开始/结束会改变绘制顺序。同一页必须带着自己的 RenderNode 换位；
            // 按槽位复用会先画出上一次留在该槽位的页，再重录新页，形成旧页闪帧。
            // 全局消息窗的多个槽位共享同一个页 ID，仅这种情况才按角色区分。
            val repeatedPageIds = orderedPages.groupingBy { it.first.id }
                .eachCount().filterValues { it > 1 }.keys
            orderedPages.forEach { (page, role) ->
                key(page.id, role.takeIf { page.id in repeatedPageIds }) {
                    PageLayer(page, role) {
                        if (role == PagedLayerRole.CURRENT) bookmarkOffset else 0f
                    }
                }
            }
        }
        if ((transitionMode == ReaderTransitionMode.COVER || transitionMode == ReaderTransitionMode.PARALLAX) &&
            composedTurnDirection != null) {
            Canvas(Modifier.fillMaxSize()) {
                val direction = transition.direction ?: return@Canvas
                val offsetPx = displayOffset
                if (offsetPx == 0f) return@Canvas
                val edge = ReaderCoverShadowPolicy.edgePx(direction, offsetPx, size.width)
                val parallax = transitionMode == ReaderTransitionMode.PARALLAX
                val shadowWidth = (if (parallax) ReaderParallaxPolicy.shadowWidthDp else ReaderCoverShadowPolicy.widthDp) * density
                val dark = if (parallax) Color(ReaderParallaxPolicy.shadowColorArgb).let {
                    it.copy(alpha = it.alpha * ReaderParallaxPolicy.shadowFade(
                        direction, (abs(offsetPx) / size.width).coerceIn(0f, 1f), size.width, shadowWidth))
                } else Color(ReaderCoverShadowPolicy.colorArgb)
                drawRect(
                    Brush.horizontalGradient(
                        listOf(dark, Color.Transparent),
                        edge,
                        edge + shadowWidth,
                    ),
                    Offset(edge, 0f),
                    Size(shadowWidth, size.height),
                )
            }
        }
        if (transitionMode != ReaderTransitionMode.SCROLL && autoPageActive) {
            // 自动翻页的"下一页揭示"，对照旧 `AutoPager.onDraw`：
            // `canvasRecorder.recordIfNeeded(readView.nextPage)` 只录一次，之后每帧只有
            // `withClip` + `draw` + 1px 指示线。这里把下一页录进快照层，`autoRevealPx`
            // 只在绘制期读，因此整段自动阅读期间零重组、零重录（页码变化时才重录一次）。
            pages.next?.let { page ->
                PageSnapshotLayer(autoPageSnapshotLayer, redrawSignal) {
                    ReaderPageCanvas(
                        page,
                        backgroundColor,
                        pageBackgroundImage,
                        backgroundImageAlpha,
                        selectionColor,
                        textAccentColor,
                        Modifier.fillMaxSize(),
                        textSelection,
                        selectionPreviewStyle,
                        cachedImage,
                        loadImage,
                        redrawSignal = redrawSignal,
                    )
                }
                Canvas(Modifier.fillMaxSize()) {
                    val reveal = autoRevealPx
                    if (reveal <= 0f) return@Canvas
                    clipRect(bottom = reveal.coerceAtMost(size.height)) {
                        drawLayer(
                            autoPageSnapshotLayer
                        )
                    }
                    drawRect(
                        color = autoPageIndicatorColor,
                        topLeft = Offset(
                            0f,
                            ReaderAutoPagePolicy.indicatorTopPx(reveal, size.height),
                        ),
                        size = Size(size.width, 1f),
                    )
                }
            }
        }
        if (ReaderViewportLayerPolicy.usesFixedPageChrome(transitionMode)) {
            ReaderPageDecorationOverlay(current, Modifier.fillMaxSize())
        }
        val hiddenHandleEndpoint = selectionDragEndpoint.takeIf {
            selectionDragHandleCenter != null
        }
        val anchorHandleTargetAlpha =
            if (hiddenHandleEndpoint == ReaderSelectionEndpoint.ANCHOR) 0f else 1f
        val focusHandleTargetAlpha =
            if (hiddenHandleEndpoint == ReaderSelectionEndpoint.FOCUS) 0f else 1f
        val anchorHandleAlpha by animateFloatAsState(
            targetValue = anchorHandleTargetAlpha,
            animationSpec = tween(
                if (anchorHandleTargetAlpha == 0f) {
                    SelectionHandleFadeOutMillis
                } else {
                    SelectionHandleFadeInMillis
                }
            ),
            label = "readerSelectionAnchorHandleAlpha",
        )
        val focusHandleAlpha by animateFloatAsState(
            targetValue = focusHandleTargetAlpha,
            animationSpec = tween(
                if (focusHandleTargetAlpha == 0f) {
                    SelectionHandleFadeOutMillis
                } else {
                    SelectionHandleFadeInMillis
                }
            ),
            label = "readerSelectionFocusHandleAlpha",
        )
        textSelection?.let { selection ->
            val (start, end) = selectionHandleBounds(selection, pages)
            val handleColor = selectionColor.copy(alpha = 1f)
            val screenDensity = LocalDensity.current.density
            val handleShadowPaint = remember(screenDensity) {
                Paint().apply {
                    isAntiAlias = true
                    color = Color.White.toArgb()
                    setShadowLayer(4f * screenDensity, 0f, 2f * screenDensity, 0x40000000)
                }
            }
            Canvas(Modifier.fillMaxSize()) {
                clipRect(
                    top = if (transitionMode == ReaderTransitionMode.SCROLL) current.contentTopPx else 0f,
                    bottom = if (transitionMode == ReaderTransitionMode.SCROLL) current.contentBottomPx else size.height,
                ) {
                    fun drawPinHandle(
                        x: Float,
                        top: Float,
                        bottom: Float,
                        endpoint: ReaderSelectionEndpoint,
                    ) {
                        val handleAlpha = when (endpoint) {
                            ReaderSelectionEndpoint.ANCHOR -> anchorHandleAlpha
                            ReaderSelectionEndpoint.FOCUS -> focusHandleAlpha
                        }
                        if (handleAlpha <= 0.001f) return
                        val lineWidth = SelectionHandleStrokeWidth.toPx()
                        val radius = SelectionHandleRadius.toPx()
                        val logicalCenter = Offset(x, bottom + radius)
                        val center = if (selectionDragEndpoint == endpoint) {
                            selectionDragHandleCenter
                        } else {
                            null
                        } ?: logicalCenter
                        // 竖线和圆柄是同一个手柄：拖动时按相同向量整体平移，保持 DOWN
                        // 时手指落在圆上的相对位置，而不是让竖线吸附后圆柄单独跳动。
                        val dragDelta = center - logicalCenter
                        val lineX = x + dragDelta.x
                        val lineTop = top + dragDelta.y
                        val lineBottom = bottom + dragDelta.y
                        val animatedHandleColor = handleColor.copy(alpha = handleAlpha)
                        drawLine(
                            animatedHandleColor,
                            Offset(lineX, lineTop),
                            Offset(lineX, lineBottom),
                            lineWidth,
                            StrokeCap.Round,
                        )
                        drawIntoCanvas {
                            handleShadowPaint.alpha = (handleAlpha * 255).roundToInt()
                            it.nativeCanvas.drawCircle(
                                center.x,
                                center.y,
                                radius,
                                handleShadowPaint
                            )
                        }
                        drawCircle(
                            animatedHandleColor,
                            radius,
                            center,
                            style = Stroke(SelectionHandleStrokeWidth.toPx()),
                        )
                    }
                    start?.let { rect ->
                        drawPinHandle(
                            rect.left,
                            rect.top,
                            rect.bottom,
                            selection.visualStartEndpoint(),
                        )
                    }
                    end?.let { rect ->
                        drawPinHandle(
                            rect.right,
                            rect.top,
                            rect.bottom,
                            selection.visualEndEndpoint(),
                        )
                    }
                }
            }
        }
        AnimatedVisibility(
            visible = bookmarkArmed,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .offset {
                    IntOffset(0, current.contentTopPx.roundToInt())
                }
                .padding(top = PullBookmarkDefaults.HINT_CONTENT_TOP_MARGIN_DP.dp),
            enter = fadeIn(tween(PullBookmarkDefaults.HINT_FADE_MILLIS)),
            exit = fadeOut(tween(0)),
        ) {
            Text(
                text = stringResource(if (bookmarkWillRemove) {
                    R.string.bookmark_swipe_release_to_remove
                } else R.string.bookmark_swipe_release_to_add),
                color = Color.White,
                fontSize = 14.sp,
                modifier = Modifier
                    .background(
                        Color(0xA0000000),
                        RoundedCornerShape(PullBookmarkDefaults.HINT_CORNER_RADIUS_DP.dp),
                    )
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }
    }
}

private fun pullBookmark(offset: Offset, height: Float, density: Float, mode: ReaderTransitionMode, enabled: Boolean) =
    PullBookmarkGesture.drag(
        offset.x,
        offset.y,
        height,
        enabled,
        mode != ReaderTransitionMode.SCROLL,
        false,
        PullBookmarkDefaults.config(PullBookmarkDefaults.ACTIVATION_DISTANCE_DP * density),
    )

private class ReaderScrollBoundaryReached : CancellationException()

/** 旧 `ReadView.longPressTimeout`：长按判定的固定阈值（不是平台 `longPressTimeout`）。 */
private const val LONG_PRESS_TIMEOUT_MILLIS = 600L

/** 旧 `TextColumn.selectedPaint`（`#63858585`）：选区/搜索命中是压在字形上的 39% 灰块。 */
private val legacySelectionFill = Color(0x63858585)

/** 旧 `BatteryViewOrgin` 经典模式的数字字体（`assets/font/number.ttf`）。 */
private val batteryClassicTypeface: android.graphics.Typeface? by lazy {
    runCatching {
        android.graphics.Typeface.createFromAsset(appCtx.assets, "font/number.ttf")
    }.getOrNull()
}

/** View 版 `BatteryView` 使用的轮廓；绘制时复用原有 `ic_battery` 矢量资源。 */
private val batteryOutlineState: Drawable.ConstantState? by lazy {
    AppCompatResources.getDrawable(appCtx, R.drawable.ic_battery)?.constantState
}

private fun ReaderPage.scrollViewportExtentPx(): Float =
    (contentBottomPx - contentTopPx).coerceAtLeast(1f)

@Composable
private fun ScrollPageStack(
    redrawSignal: State<Long>,
    windowProvider: () -> ReaderPageWindow,
    offsetYState: androidx.compose.runtime.MutableFloatState,
    selection: Color,
    readAloud: Color,
    solidBackground: Color?,
    selectionProvider: () -> ReaderSelection?,
    selectionPreviewStyle: TextProcessStyle?,
    cachedImage: (ReaderElement.Image) -> Bitmap?,
    loadImage: suspend (ReaderElement.Image) -> Bitmap?,
) {
    val cache = remember { ScrollPageDrawCache() }
    // 角色胶囊只跟主题（深浅模式切换），绝不跟正文/高亮样式取色
    val castColorArgb = LegadoTheme.colorScheme.onSurface.toArgb()
    val castVariantArgb = LegadoTheme.colorScheme.onSurfaceVariant.toArgb()
    /**
     * 窗口内正文图片。
     *
     * 滚动模式一次绘制记录就会画完窗口内四页，而滚动本身只平移图层、不重新记录：图片若在
     * 记录期没命中，绘制结果里留下的 18% 灰占位会一直挂在屏幕上（#2547 的「滚动时闪烁 /
     * 偶发变灰」）。所以位图必须像分页模式那样进组合状态——加载完成即换掉占位；
     * 换窗时丢弃窗口外条目，Bitmap 随组合态释放，不额外留一份长期强引用。
     */
    var pageImages by remember { mutableStateOf<Map<ReaderElement.Image, Bitmap>>(emptyMap()) }
    // 窗口变化（含跨页同步换窗）：effect 期为三页构建绘制数据并加载位图，正常情况下
    // 跨页时新进入窗口的页在此处预热；draw 期 miss 时同步兜底，保正确性不缺字
    // （对照 shutiao 的组合期 ensureTextLayoutCache + 绘制期兜底）。
    LaunchedEffect(windowProvider()) {
        val pageWindow = windowProvider()
        val windowPages = listOfNotNull(
            pageWindow.previous,
            pageWindow.current,
            pageWindow.next,
            pageWindow.nextPlus,
        )
        val windowImages = windowPages.asSequence()
            .flatMap { page -> page.elements.asSequence().filterIsInstance<ReaderElement.Image>() }
            .toSet()
        if (pageImages.keys.any { it !in windowImages }) {
            pageImages = pageImages.filterKeys { it in windowImages }
        }
        // 预热含下下页：跨页后新进入窗口的 next 页就是上一窗口的 nextPlus，绘制数据
        // 早已就绪。数据构建放 Default 线程——跨页帧主线程对页数据零构建，只有重绘
        // （对照 shutiao 的四页流预热；miss 时的 draw 期同步构建仍是兜底）。
        windowPages.forEach { page ->
            val data = cache.peek(page)
                ?: withContext(Dispatchers.Default) { ScrollPageDrawData(page) }
                    .also { cache.put(page, it) }
            val sources = data.textBackgrounds.map { it.image.source }.distinct()
            val cachedSources = sources.mapNotNull { source ->
                ReaderTextBackgroundLoader.cached(source)?.let { source to it }
            }.toMap()
            if (cachedSources.isNotEmpty()) data.textBackgroundRevision.intValue++
            val loadedSources = withContext(Dispatchers.IO) {
                sources.mapNotNull { source ->
                    ReaderTextBackgroundLoader.load(source)?.let { source to it }
                }.toMap()
            }
            if (loadedSources.isNotEmpty()) data.textBackgroundRevision.intValue++
        }
        windowPages.forEach { page ->
            page.elements.filterIsInstance<ReaderElement.Image>().forEach { element ->
                val cached = cachedImage(element)?.takeUnless(Bitmap::isRecycled)
                val known = pageImages[element]?.takeUnless(Bitmap::isRecycled)
                val bitmap = when {
                    // 缓存里换成了新 generation（图片刷新）就以它为准
                    cached != null && cached !== known -> cached
                    // 已被字节 LRU 淘汰但组合态还握着：直接复用，不重新解码
                    known != null -> known
                    else -> loadImage(element)?.takeUnless(Bitmap::isRecycled)
                }
                if (bitmap != null && pageImages[element] !== bitmap) {
                    pageImages = pageImages + (element to bitmap)
                }
            }
        }
    }
    Canvas(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer { translationY = offsetYState.floatValue },
    ) {
        redrawSignal.value
        // draw 期快照读：页窗口（同步换窗的 pending）变化只重绘不重组；拖拽平移只更新
        // graphicsLayer 变换，draw 块不执行。相邻页的 y 是栈坐标，整画布随层平移偏移。
        val window = windowProvider()
        val current = window.current ?: return@Canvas
        // 位图加载完成只让这一块重新记录（不重组），灰占位随下一次记录换成真图。
        val imagesForDraw = pageImages
        val activeSelection = selectionProvider()
        fun drawOne(page: ReaderPage, stackOffsetY: Float) {
            val data = cache.ensure(page)
            val selectedBounds = if (activeSelection != null || page.searchStart != null) {
                data.textElements
                    .filter {
                        page.isSearchResult(it) ||
                                activeSelection?.contains(it, page.id.chapterIndex) == true
                    }
                    .map(ReaderElement.Text::bounds)
                    .mergeSelectionBounds()
            } else emptyList()
            withTransform({ translate(0f, stackOffsetY) }) {
                drawScrollPageContent(
                    page,
                    data,
                    selection,
                    readAloud,
                    activeSelection,
                    selectedBounds,
                    selectionPreviewStyle,
                    solidBackground,
                    imageProvider = { element -> imagesForDraw[element] ?: cachedImage(element) },
                    castColorArgb,
                    castVariantArgb,
                )
            }
        }
        window.previous?.let { drawOne(it, -it.scrollExtentPx) }
        drawOne(current, 0f)
        window.next?.let { next ->
            drawOne(next, current.scrollExtentPx)
            window.nextPlus?.let { following ->
                drawOne(following, current.scrollExtentPx + next.scrollExtentPx)
            }
        }
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawScrollPageContent(
    page: ReaderPage,
    data: ScrollPageDrawData,
    selection: Color,
    readAloud: Color,
    activeSelection: ReaderSelection?,
    selectedBounds: List<ReaderRect>,
    selectionPreviewStyle: TextProcessStyle?,
    solidBackground: Color?,
    imageProvider: (ReaderElement.Image) -> Bitmap?,
    castColorArgb: Int,
    castVariantArgb: Int,
) {
    val native = drawContext.canvas.nativeCanvas
    val visibleDecorationCache = if (selectionPreviewStyle != null && activeSelection != null) {
        ReaderPageDecorationDrawCache.create(page.withoutSelectionDecorations(activeSelection))
    } else data.decorationDrawCache
    data.textBackgroundRevision.intValue
    val previewing = selectionPreviewStyle != null && activeSelection != null
    val previewBounds = if (previewing) {
        data.textElements.filter { activeSelection.contains(it, page.id.chapterIndex) }
            .map(ReaderElement.Text::bounds)
            .mergeSelectionBounds()
    } else emptyList()
    val visibleTextBackgroundBands = if (previewing) {
        data.textElements.filterNot { activeSelection.contains(it, page.id.chapterIndex) }
            .mergeBackgroundBounds()
    } else data.textBackgroundBands
    // 对照旧 `TextLine.drawStyledBackgrounds`：先背景色、再背景图，与翻页模式同一顺序。
    visibleTextBackgroundBands.forEach { band ->
        drawBackgroundBand(band, selection.toArgb())
    }
    data.textBackgrounds.forEach { run ->
        ReaderTextBackgroundLoader.cached(run.image.source)?.let { bitmap ->
            drawTextBackground(native, bitmap, run, data.textBackgroundPaint)
        }
    }
    drawSelectionStylePreview(selectionPreviewStyle, previewBounds, beforeText = true)
    visibleDecorationCache.halfHighlights.forEach { it.draw(native) }
    val foregroundOverrides = bookForegroundOverrides(data.paints.keys, solidBackground)
    // 搜索命中和样式预览要按元素改颜色，这两段时间退回逐字绘制。
    val mergedTextRuns =
        if (previewing || page.searchStart != null) {
            emptyMap<ReaderElement.Text, ReaderTextDrawRun>()
        } else {
            data.textDrawRuns
        }
    page.elements.forEach { e -> when (e) {
        is ReaderElement.Text -> {
            val run = mergedTextRuns[e]
            if (run == null) {
                val paint = data.paints.getValue(e.style)
                paint.color = if (previewing && activeSelection.contains(e, page.id.chapterIndex)) {
                    selectionPreviewStyle.textColor ?: page.previewBaseTextColor(e)
                } else page.resolvedColorArgb(e, readAloud.toArgb(), foregroundOverrides[e.style])
                // 与分页绘制和旧 TextHtmlColumn 一致：规则自定义线替代 HTML 原生线，
                // 链接下划线仍由原生 Paint 绘制。
                paint.isUnderlineText = (e.style.nativeUnderline && e.style.underline == null) ||
                        e.drawsLinkUnderline
                native.drawText(e.value, e.bounds.left + e.glyphOffsetX, e.baselinePx, paint)
                if (e.rubyText != null) {
                    drawRubyText(native, e, paint, data.mergedRunPaint)
                }
            } else if (run.first === e) {
                drawMergedTextRun(
                    canvas = native,
                    run = run,
                    stylePaint = data.paints.getValue(run.style),
                    colorArgb = page.resolvedColorArgb(
                        run.first,
                        readAloud.toArgb(),
                        foregroundOverrides[run.style],
                    ),
                    scratchPaint = data.mergedRunPaint,
                )
            }
        }

        is ReaderElement.Image -> imageProvider(e)?.let { bitmap ->
            ReaderImageDrawLayout.forElement(e, bitmap.width, bitmap.height)?.let { layout ->
                drawImage(
                    image = bitmap.asImageBitmap(),
                    dstOffset = IntOffset(layout.leftPx.roundToInt(), layout.topPx.roundToInt()),
                    dstSize = IntSize(
                        layout.widthPx.roundToInt().coerceAtLeast(1),
                        layout.heightPx.roundToInt().coerceAtLeast(1),
                    ),
                )
            }
        } ?: drawRect(Color.Gray.copy(alpha = .18f), Offset(e.bounds.left, e.bounds.top), Size(e.bounds.width, e.bounds.height))
        is ReaderElement.RoleCast -> drawRoleCast(
            native, e,
            castColorArgb,
            castVariantArgb,
            io.legado.app.help.readaloud.cast.CastAvatarCache.cached(e.avatarUri),
        )
        is ReaderElement.BgmScene -> drawBgmScene(native, e, castColorArgb, castVariantArgb)
        is ReaderElement.Spacer -> Unit
        is ReaderElement.ParagraphMarker -> {
            if (e.label != null) {
                drawNumberedParagraphMarker(native, e)
            } else if (e.circular) {
                drawCircle(Color(e.colorArgb), e.strokeWidthPx / 2f, Offset(e.bounds.left, e.bounds.top))
            } else {
                drawLine(
                    Color(e.colorArgb),
                    Offset(e.bounds.left, e.bounds.top),
                    Offset(e.bounds.right, e.bounds.bottom),
                    e.strokeWidthPx,
                )
            }
        }
        is ReaderElement.Rule -> Unit
    } }
    // 旧 `TextColumn.draw`：先画字，再把 39% 灰的选区块压上去（字形被冲淡），不是先铺色块。
    selectedBounds.forEach { rect ->
        drawRect(legacySelectionFill, Offset(rect.left, rect.top), Size(rect.width, rect.height))
    }
    page.dynamicEmphasisUnderlineRuns().forEach { run ->
        drawLine(
            color = Color(run.style.colorArgb),
            start = Offset(run.startPx, run.yPx),
            end = Offset(run.endPx, run.yPx),
            strokeWidth = run.style.widthPx,
        )
    }
    visibleDecorationCache.contentRules.forEach { it.draw(native) }
    visibleDecorationCache.styledUnderlines.forEach { it.draw(native) }
    drawSelectionStylePreview(selectionPreviewStyle, previewBounds, beforeText = false)
    visibleDecorationCache.overlayRules.forEach { it.draw(native) }
}

/**
 * 仿真折页：两页内容各录制一次，拖拽/收尾的每一帧只做裁剪与合成。
 *
 * 旧 View 的 `SimulationPageDelegate` 在 `setDirection()` 里对两页各做一次 `screenshot`，
 * 之后每帧只 `drawBitmap` + `clipPath` + 复用成员的 GradientDrawable，这里沿用同一语义。
 * 录制必须留在每帧路径之外：`GraphicsLayer.record` 若放进 `drawWithContent`，文字、
 * 行内图片、背景图会每帧重画一遍并多次全屏合成，弱机必然掉帧。
 *
 * 折页触点与几何以 lambda 形式传入，只在绘制期读取：组合期读它们会让整个画布每帧重组。
 */
@Composable
private fun SimulationPageStack(
    redrawSignal: State<Long>,
    pages: ReaderPageWindow,
    direction: ReaderTurnDirection,
    pageExtentPx: Float,
    pageOffsetPx: () -> Float,
    touchX: () -> Float,
    touchY: () -> Float,
    cornerY: () -> Float,
    revealProgress: () -> Float,
    snapshots: PageSnapshotBitmapPool,
    baseLayer: GraphicsLayer,
    revealLayer: GraphicsLayer,
    background: Color,
    backgroundImage: Drawable?,
    backgroundImageAlpha: Float,
    selection: Color,
    readAloud: Color,
    activeSelection: ReaderSelection?,
    selectionPreviewStyle: TextProcessStyle?,
    cachedImage: (ReaderElement.Image) -> Bitmap?,
    loadImage: suspend (ReaderElement.Image) -> Bitmap?,
) {
    val redrawRevision = redrawSignal.value
    val basePage = if (direction == ReaderTurnDirection.NEXT) pages.current else pages.previous
    val revealPage = if (direction == ReaderTurnDirection.NEXT) pages.next else pages.current
    if (basePage == null || revealPage == null) return
    val renderPaths = remember { ReaderCurlRenderPaths() }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val width = with(density) { maxWidth.toPx() }
        val height = with(density) { maxHeight.toPx() }
        val widthPx = width.roundToInt().coerceAtLeast(1)
        val heightPx = height.roundToInt().coerceAtLeast(1)
        val baseKey = remember(
            basePage, background, backgroundImage, backgroundImageAlpha,
            selection, readAloud, activeSelection, selectionPreviewStyle, widthPx, heightPx,
        ) {
            pageSnapshotKey(
                basePage, background, backgroundImage, backgroundImageAlpha,
                selection, readAloud, activeSelection, selectionPreviewStyle, widthPx, heightPx,
            )
        }
        val revealKey = remember(
            revealPage, background, backgroundImage, backgroundImageAlpha,
            selection, readAloud, activeSelection, selectionPreviewStyle, widthPx, heightPx,
        ) {
            pageSnapshotKey(
                revealPage, background, backgroundImage, backgroundImageAlpha,
                selection, readAloud, activeSelection, selectionPreviewStyle, widthPx, heightPx,
            )
        }
        // 命中池子就用位图，连快照层都不用挂（该回合零页面重录）；未命中先走图层路径，
        // 随后补拍 —— 一帧拍一页，把旧 View `setBitmap()` 那种"手势开始连拍两页"的卡顿摊开。
        var baseBitmap by remember(
            baseKey,
            redrawRevision
        ) { mutableStateOf(snapshots.get(baseKey)) }
        var revealBitmap by remember(revealKey, redrawRevision) {
            mutableStateOf(
                snapshots.get(
                    revealKey
                )
            )
        }
        val baseSettled = basePage.isSnapshotSettled(cachedImage)
        val revealSettled = revealPage.isSnapshotSettled(cachedImage)
        LaunchedEffect(baseKey, revealKey, baseSettled, revealSettled, redrawRevision) {
            withFrameNanos { }
            if (baseBitmap == null) {
                snapshots.capture(baseLayer, baseKey, baseSettled)?.let { baseBitmap = it }
            }
            withFrameNanos { }
            if (revealBitmap == null) {
                snapshots.capture(revealLayer, revealKey, revealSettled)?.let { revealBitmap = it }
            }
        }
        if (baseBitmap == null) {
            PageSnapshotLayer(baseLayer, redrawSignal) {
                ReaderPageCanvas(
                    basePage,
                    background,
                    backgroundImage,
                    backgroundImageAlpha,
                    selection,
                    readAloud,
                    Modifier.fillMaxSize(),
                    activeSelection,
                    selectionPreviewStyle,
                    cachedImage,
                    loadImage,
                    redrawSignal = redrawSignal,
                )
            }
        }
        if (revealBitmap == null) {
            PageSnapshotLayer(revealLayer, redrawSignal) {
                ReaderPageCanvas(
                    revealPage,
                    background,
                    backgroundImage,
                    backgroundImageAlpha,
                    selection,
                    readAloud,
                    Modifier.fillMaxSize(),
                    activeSelection,
                    selectionPreviewStyle,
                    cachedImage,
                    loadImage,
                    redrawSignal = redrawSignal,
                )
            }
        }
        Canvas(Modifier.fillMaxSize()) {
            val frame = PageCurlGeometry.calculate(
                width,
                height,
                ReaderCurlTouchPolicy.revealX(direction, touchX(), pageExtentPx, revealProgress()),
                touchY().coerceIn(.1f, height - .1f),
                lockedCorner = CurlPoint(width, cornerY()),
            )
            if (frame == null) {
                // 折页几何退化（返回 null）时只剩底页，新页会整整一帧不见：用便宜的
                // 水平平移兜底，保持目标页可见，等下一帧有效折页几何再恢复。
                drawPageSnapshot(revealBitmap, revealLayer, widthPx, heightPx)
                val baseTranslation = when (direction) {
                    ReaderTurnDirection.NEXT -> pageOffsetPx()
                    ReaderTurnDirection.PREVIOUS -> pageOffsetPx() - width
                }
                withTransform({ translate(baseTranslation, 0f) }) {
                    drawPageSnapshot(baseBitmap, baseLayer, widthPx, heightPx)
                }
                return@Canvas
            }
            val paths = renderPaths.update(frame, width, height)
            val path0 = paths.front
            val pathNext = paths.reveal
            val pathBack = paths.back
            // 旧 View 的 `ReadView.dispatchDraw` 先由子 View 画完一整页当前页，
            // `pageDelegate.onDraw` 再在其上覆盖各个裁剪区域。折页路径由曲线和它的内接
            // 折线（reveal/back 多边形）围成，两者之间有一圈数像素宽的月牙既不属于
            // reveal 也不属于 back——旧 View 里它露出的是底下的当前页，所以看不出来。
            // Compose 画布没有这层底，那块月牙会直接露出画布底色；有背景图时就是
            // 折页中间一条对不上的异色带（"这页纸没粘住、漏了"）。
            drawPageSnapshot(baseBitmap, baseLayer, widthPx, heightPx)
            // 折页下方露出的下一页
            clipPath(path0) {
                clipPath(pathNext) {
                    drawPageSnapshot(revealBitmap, revealLayer, widthPx, heightPx)
                    drawCurlBackShadow(frame)
                }
            }
            // 翻起页背面（镜像的当前页）+ 折缝阴影
            clipPath(path0) { clipPath(pathBack) {
                // 纸背底色：对照旧 View `drawColor(背景图平均色)`，遮住下面的当前页，
                // 让翻起的纸片是一张不透明的纸而不是透出正面内容。
                drawRect(background)
                // Canvas.drawBitmap() in the View implementation naturally kept sampling
                // within the screenshot's bounds. A transformed GraphicsLayer otherwise
                // samples beyond its recorded page surface as opaque black on some devices,
                // producing a dark wedge between the two sides of a curl. Clip in source
                // coordinates first so uncovered back-page pixels keep the page background
                // drawn above, while the complete page content remains mirrored.
                withTransform({
                    transform(paths.mirror)
                    clipRect(0f, 0f, size.width, size.height)
                }) {
                    drawPageSnapshot(baseBitmap, baseLayer, widthPx, heightPx)
                }
                drawCurlFolderShadow(frame)
            } }
            drawCurlFrontShadows(frame, paths)
        }
    }
}

/**
 * 一页位图快照的身份。任何会改变该页像素的输入都必须进来，否则会命中过期位图：
 * 页 id/revision/layoutRevision（图片刷新会改 revision）、排版元素、背景色/背景图及其透明度、
 * 选区与朗读高亮色、活动选区、选区预览样式、视口尺寸。
 */
internal data class PageSnapshotKey(
    val pageId: ReaderPageId,
    val revision: Long,
    val layoutRevision: Long,
    val elementsKey: ReaderPageElementsKey,
    val backgroundArgb: Int,
    val backgroundImageIdentity: Int,
    val backgroundImageAlpha: Float,
    val selectionArgb: Int,
    val readAloudArgb: Int,
    val activeSelection: ReaderSelection?,
    val previewStyle: TextProcessStyle?,
    val widthPx: Int,
    val heightPx: Int,
)

private fun pageSnapshotKey(
    page: ReaderPage,
    background: Color,
    backgroundImage: Drawable?,
    backgroundImageAlpha: Float,
    selection: Color,
    readAloud: Color,
    activeSelection: ReaderSelection?,
    selectionPreviewStyle: TextProcessStyle?,
    widthPx: Int,
    heightPx: Int,
): PageSnapshotKey = PageSnapshotKey(
    pageId = page.id,
    revision = page.revision,
    layoutRevision = page.layoutRevision,
    elementsKey = ReaderPageElementsKey(page.elements),
    backgroundArgb = background.toArgb(),
    backgroundImageIdentity = System.identityHashCode(backgroundImage),
    backgroundImageAlpha = backgroundImageAlpha,
    selectionArgb = selection.toArgb(),
    readAloudArgb = readAloud.toArgb(),
    activeSelection = activeSelection,
    previewStyle = selectionPreviewStyle,
    widthPx = widthPx,
    heightPx = heightPx,
)

/**
 * 会话级页面位图快照池，对照旧 View 的 `curBitmap / prevBitmap / nextBitmap`。
 *
 * 旧 View 在 `setBitmap()` 里复用同一张 Bitmap 的内存；Compose 做不到：`GraphicsLayer.toImageBitmap()`
 * 每次都新建 Bitmap，`GraphicsLayer.draw` 是 internal，`Canvas.drawRenderNode` 又只能作用于硬件画布。
 * 所以这里按页身份缓存最近几页的位图。收益有两处：
 * ① 命中时该回合**完全不用重录页面**（快照层都不用挂载），每帧只做 blit；
 * ② 取消后再拖、或连续翻页时，只需补拍新进入窗口的那一页（否则每回合要重算两页）。
 */
internal class PageSnapshotBitmapPool {
    private val entries = LinkedHashMap<PageSnapshotKey, ImageBitmap>(4, .75f, true)

    fun get(key: PageSnapshotKey): ImageBitmap? = entries[key]

    fun put(key: PageSnapshotKey, bitmap: ImageBitmap) {
        if (bitmap.width <= 0 || bitmap.height <= 0) return
        entries[key] = bitmap
        while (entries.size > MAX_ENTRIES) {
            val oldest = entries.entries.iterator()
            if (!oldest.hasNext()) break
            oldest.next()
            oldest.remove()
        }
    }

    /**
     * 未命中且本页异步像素源都已就绪（[isSnapshotSettled]）时才栅格化进池子。
     * 未就绪时返回 null，调用方继续用图层路径——否则会把"图片还没加载"的占位图固化进池子，
     * 之后每次折页都拿它当快照。
     */
    suspend fun capture(
        layer: GraphicsLayer,
        key: PageSnapshotKey,
        settled: Boolean
    ): ImageBitmap? {
        if (!settled) return null
        entries[key]?.let { return it }
        val bitmap = runCatching { layer.toImageBitmap() }.getOrNull() ?: return null
        if (bitmap.width <= 0 || bitmap.height <= 0) return null
        put(key, bitmap)
        return bitmap
    }

    fun clear() = entries.clear()

    private companion object {
        /** 三张全屏 ARGB 位图 ≈ 旧 View 的 cur/prev/next 三张快照；再多就是白占内存。 */
        const val MAX_ENTRIES = 3
    }
}

/**
 * 该页的异步像素源是否都已就绪：内联图、文字背景图、书签角标。未就绪时不拍位图快照，
 * 否则会把"加载中"的占位内容固化进池子，之后每次折页都拿它当快照。
 */
private fun ReaderPage.isSnapshotSettled(
    cachedImage: (ReaderElement.Image) -> Bitmap?,
): Boolean {
    if (elements.any { it is ReaderElement.Image && cachedImage(it) == null }) return false
    if (textBackgroundRuns().any { ReaderTextBackgroundLoader.cached(it.image.source) == null }) {
        return false
    }
    val badge = decoration.bookmarkBadge ?: return true
    return ReaderBookmarkBadgeRenderer.cachedResult(badge) != null
}

/**
 * 把整页背景图铺满当前绘制区域。页面本体与仿真折页的纸背共用这一份绘制，
 * 保证两处的铺满方式与透明度完全一致。
 */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawPageBackgroundImage(
    image: Drawable?,
    alpha: Float,
) {
    image ?: return
    image.bounds = android.graphics.Rect(0, 0, size.width.roundToInt(), size.height.roundToInt())
    image.alpha = (alpha.coerceIn(0f, 1f) * 255).roundToInt()
    image.draw(drawContext.canvas.nativeCanvas)
}

/** 有位图就用位图（一次 blit），否则退回快照层（display list 重放）。 */
internal fun androidx.compose.ui.graphics.drawscope.DrawScope.drawPageSnapshot(
    image: ImageBitmap?,
    layer: GraphicsLayer,
    widthPx: Int,
    heightPx: Int,
) {
    if (image != null) {
        drawImage(
            image = image,
            dstOffset = IntOffset.Zero,
            dstSize = IntSize(widthPx, heightPx),
        )
    } else {
        drawLayer(layer)
    }
}

/**
 * 把 [content] 录制进 [layer]，本身不向屏幕画任何东西；合成由上层画布的 `drawLayer` 负责。
 *
 * `graphicsLayer` 让本节点拥有独立的 RenderNode：兄弟节点（每帧都失效的折页合成画布）
 * 重绘时不会重新执行这里的绘制块，因此 `record` 只在本页内容真正变化（换页、图片加载完成、
 * 选区变化……）时发生——等价于旧 View 的 `setBitmap()` 每次手势只截一次图。
 */
@Composable
internal fun PageSnapshotLayer(
    layer: GraphicsLayer,
    redrawSignal: State<Long>,
    content: @Composable () -> Unit,
) {
    Box(
        Modifier
            .fillMaxSize()
            // 空块是刻意的：`graphicsLayer` 只要传入非空 block 就会为本节点申请独立
            // RenderNode（OwnedLayer），`RenderNodeLayer.updateDisplayList` 仅在自身脏时
            // 才执行下面的绘制块。删掉它，`record` 会退化成每帧重录整页。
            .graphicsLayer { }
            .drawWithContent {
                redrawSignal.value
                layer.record { this@drawWithContent.drawContent() }
            }
    ) {
        content()
    }
}

/** 分页模式下参与合成的一页在 [ReaderTransitionTransforms] 里的角色。 */
private enum class PagedLayerRole { CURRENT, PREVIOUS, NEXT }

private fun ReaderTransitionTransforms.forRole(role: PagedLayerRole): ReaderPageTransform? =
    when (role) {
        PagedLayerRole.CURRENT -> current
        PagedLayerRole.PREVIOUS -> previous
        PagedLayerRole.NEXT -> next
    }

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawCurlFrontShadows(
    frame: PageCurlFrame,
    paths: ReaderCurlRenderPaths,
) {
    val curlPath = paths.front
    val reverse = frame.corner.x == 0f && frame.corner.y == size.height || frame.corner.x == size.width && frame.corner.y == 0f
    // 两条正面阴影共用同一个"折页之外"的裁剪：合成一次裁剪遮罩，别为每条阴影各来一次。
    clipPath(curlPath, ClipOp.Difference) {
        clipPath(paths.frontShadowHorizontal) {
            val left = if (reverse) frame.control1.x else frame.control1.x - 25f
            val right = if (reverse) frame.control1.x + 25f else frame.control1.x + 1f
            val rotation = (atan2(
                (frame.touch.x - frame.control1.x).toDouble(),
                (frame.control1.y - frame.touch.y).toDouble()
            ) * 180.0 / PI).toFloat()
            withTransform({ rotate(rotation, Offset(frame.control1.x, frame.control1.y)) }) {
                drawRect(
                    Brush.horizontalGradient(
                        if (reverse) listOf(
                            Color(ReaderCurlVisualPolicy.frontShadowDarkArgb),
                            Color.Transparent
                        ) else listOf(
                            Color.Transparent,
                            Color(ReaderCurlVisualPolicy.frontShadowDarkArgb)
                        ),
                        left,
                        right
                    ),
                    Offset(
                        left,
                        frame.control1.y - hypot(
                            size.width.toDouble(),
                            size.height.toDouble()
                        ).toFloat()
                    ),
                    Size(
                        right - left,
                        hypot(size.width.toDouble(), size.height.toDouble()).toFloat()
                    )
                )
            }
        }
        clipPath(paths.frontShadowVertical) {
            val top = if (reverse) frame.control2.y else frame.control2.y - 25f
            val bottom = if (reverse) frame.control2.y + 25f else frame.control2.y + 1f
            val rotation = (atan2(
                (frame.control2.y - frame.touch.y).toDouble(),
                (frame.control2.x - frame.touch.x).toDouble()
            ) * 180.0 / PI).toFloat()
            val diagonal = hypot(size.width.toDouble(), size.height.toDouble()).toFloat()
            val adjustedY =
                if (frame.control2.y < 0f) frame.control2.y - size.height else frame.control2.y
            val hmg = hypot(frame.control2.x.toDouble(), adjustedY.toDouble()).toFloat()
            val left =
                if (hmg > diagonal) frame.control2.x - 25f - hmg else frame.control2.x - diagonal
            val right = if (hmg > diagonal) frame.control2.x + diagonal - hmg else frame.control2.x
            withTransform({ rotate(rotation, Offset(frame.control2.x, frame.control2.y)) }) {
                drawRect(
                    Brush.verticalGradient(
                        if (reverse) listOf(
                            Color(ReaderCurlVisualPolicy.frontShadowDarkArgb),
                            Color.Transparent
                        ) else listOf(
                            Color.Transparent,
                            Color(ReaderCurlVisualPolicy.frontShadowDarkArgb)
                        ),
                        top,
                        bottom
                    ), Offset(left, top), Size(right - left, bottom - top)
                )
            }
        }
    }
}

/** 清空并重建一个复用的 [Path]（`rewind()` 保留内部缓冲，不逐帧新建）。 */
private inline fun Path.rebuild(block: Path.() -> Unit) {
    rewind()
    block()
}

/**
 * 折页每帧重用的绘制载体，对照旧 `SimulationPageDelegate` 的成员 `mPath0/mPath1/mMatrix`：
 * 折页是 60/120fps 热路径，逐帧新建 5 个 `Path` 只会给 GC 添压力。
 */
private class ReaderCurlRenderPaths {
    val front = Path()
    val reveal = Path()
    val back = Path()
    val frontShadowHorizontal = Path()
    val frontShadowVertical = Path()
    val mirror = Matrix()

    fun update(frame: PageCurlFrame, width: Float, height: Float): ReaderCurlRenderPaths {
        val reverse = frame.corner.x == 0f && frame.corner.y == height ||
                frame.corner.x == width && frame.corner.y == 0f
        val angle = if (reverse) {
            PI / 4 - atan2(
                (frame.control1.y - frame.touch.y).toDouble(),
                (frame.touch.x - frame.control1.x).toDouble()
            )
        } else {
            PI / 4 - atan2(
                (frame.touch.y - frame.control1.y).toDouble(),
                (frame.touch.x - frame.control1.x).toDouble()
            )
        }
        val shadowX = (frame.touch.x + 25f * 1.414f * cos(angle)).toFloat()
        val shadowY =
            (frame.touch.y + (if (reverse) 1 else -1) * 25f * 1.414f * sin(angle)).toFloat()
        front.rebuild {
            moveTo(frame.start1.x, frame.start1.y)
            quadraticTo(frame.control1.x, frame.control1.y, frame.end1.x, frame.end1.y)
            lineTo(frame.touch.x, frame.touch.y); lineTo(frame.end2.x, frame.end2.y)
            quadraticTo(frame.control2.x, frame.control2.y, frame.start2.x, frame.start2.y)
            lineTo(frame.corner.x, frame.corner.y); close()
        }
        reveal.rebuild {
            moveTo(frame.start1.x, frame.start1.y); lineTo(frame.vertex1.x, frame.vertex1.y)
            lineTo(frame.vertex2.x, frame.vertex2.y)
            lineTo(frame.start2.x, frame.start2.y); lineTo(frame.corner.x, frame.corner.y); close()
        }
        back.rebuild {
            moveTo(frame.vertex2.x, frame.vertex2.y); lineTo(frame.vertex1.x, frame.vertex1.y)
            lineTo(frame.end1.x, frame.end1.y)
            lineTo(frame.touch.x, frame.touch.y); lineTo(frame.end2.x, frame.end2.y); close()
        }
        frontShadowHorizontal.rebuild {
            moveTo(shadowX, shadowY); lineTo(frame.touch.x, frame.touch.y)
            lineTo(frame.control1.x, frame.control1.y)
            lineTo(frame.start1.x, frame.start1.y); close()
        }
        frontShadowVertical.rebuild {
            moveTo(shadowX, shadowY); lineTo(frame.touch.x, frame.touch.y)
            lineTo(frame.control2.x, frame.control2.y)
            lineTo(frame.start2.x, frame.start2.y); close()
        }
        mirror.values[Matrix.ScaleX] = frame.mirror.scaleX
        mirror.values[Matrix.SkewX] = frame.mirror.skewX
        mirror.values[Matrix.SkewY] = frame.mirror.skewY
        mirror.values[Matrix.ScaleY] = frame.mirror.scaleY
        mirror.values[Matrix.TranslateX] = frame.mirror.translateX
        mirror.values[Matrix.TranslateY] = frame.mirror.translateY
        return this
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawCurlBackShadow(frame: PageCurlFrame) {
    val reverse = frame.corner.x == 0f && frame.corner.y == size.height || frame.corner.x == size.width && frame.corner.y == 0f
    val shadowWidth = frame.touchToCornerDistance / 4f
    val left = if (reverse) frame.start1.x else frame.start1.x - shadowWidth
    val right = if (reverse) frame.start1.x + shadowWidth else frame.start1.x
    if (right <= left) return
    withTransform({ rotate(frame.degrees, Offset(frame.start1.x, frame.start1.y)) }) {
        drawRect(Brush.horizontalGradient(if (reverse) listOf(Color(ReaderCurlVisualPolicy.backShadowDarkArgb), Color.Transparent) else listOf(Color.Transparent, Color(ReaderCurlVisualPolicy.backShadowDarkArgb)), left, right), Offset(left, frame.start1.y), Size(right - left, hypot(size.width.toDouble(), size.height.toDouble()).toFloat()))
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawCurlFolderShadow(frame: PageCurlFrame) {
    val width = minOf(abs((frame.start1.x - frame.control1.x) / 2f), abs((frame.start2.y - frame.control2.y) / 2f)).coerceAtLeast(1f)
    val reverse = frame.corner.x == 0f && frame.corner.y == size.height || frame.corner.x == size.width && frame.corner.y == 0f
    val left = if (reverse) frame.start1.x - 1f else frame.start1.x - width - 1f
    val right = if (reverse) frame.start1.x + width + 1f else frame.start1.x + 1f
    withTransform({ rotate(frame.degrees, Offset(frame.start1.x, frame.start1.y)) }) {
        drawRect(Brush.horizontalGradient(if (reverse) listOf(Color.Transparent, Color(ReaderCurlVisualPolicy.folderShadowDarkArgb)) else listOf(Color(ReaderCurlVisualPolicy.folderShadowDarkArgb), Color.Transparent), left, right), Offset(left, frame.start1.y), Size(right - left, hypot(size.width.toDouble(), size.height.toDouble()).toFloat()))
    }
}

@Composable
private fun ReaderPageCanvas(
    page: ReaderPage,
    background: Color,
    backgroundImage: Drawable?,
    backgroundImageAlpha: Float,
    selection: Color,
    readAloud: Color,
    modifier: Modifier,
    activeSelection: ReaderSelection?,
    selectionPreviewStyle: TextProcessStyle?,
    cachedImage: (ReaderElement.Image) -> Bitmap?,
    loadImage: suspend (ReaderElement.Image) -> Bitmap?,
    drawBackground: Boolean = true,
    drawDecoration: Boolean = true,
    redrawSignal: State<Long>,
) {
    val isolatedBackgroundImage = remember(backgroundImage) { backgroundImage?.isolatedCopy() }
    // 角色胶囊只跟主题（深浅模式切换），绝不跟正文/高亮样式取色
    val castColorArgb = LegadoTheme.colorScheme.onSurface.toArgb()
    val castVariantArgb = LegadoTheme.colorScheme.onSurfaceVariant.toArgb()
    val textElements = remember(page.elements) {
        page.elements.filterIsInstance<ReaderElement.Text>()
    }
    val paints = remember(textElements) {
        textElements.map { it.style }.distinct()
            .associateWith(ReaderAndroidPaintFactory::create)
    }
    // 建页时按真实字体核对整段 advance；命中、朗读状态变化不重复测量。
    val textDrawRuns = remember(page.elements, paints) { buildMergedTextRuns(page.elements, paints) }
    // 整段绘制时临时承载字距的画笔，避免改动 [paints] 里共用的画笔。
    val mergedRunPaint = remember { Paint() }
    val solidBackground = solidPageBackground(background, backgroundImage, backgroundImageAlpha)
        .takeIf { drawBackground }
    val foregroundOverrides = remember(paints, solidBackground) {
        bookForegroundOverrides(paints.keys, solidBackground)
    }
    val badge = page.decoration.bookmarkBadge.takeIf { drawDecoration }
    val cachedBadgeImage = badge?.let(ReaderBookmarkBadgeRenderer::cachedResult)
    val badgeImage by produceState(cachedBadgeImage, badge) {
        value = badge?.let { it to withContext(Dispatchers.IO) { ReaderBookmarkBadgeRenderer.load(it) } }
    }
    val pageImages = page.elements.filterIsInstance<ReaderElement.Image>()
    val cachedImages = pageImages.mapNotNull { element ->
        cachedImage(element)?.takeUnless(Bitmap::isRecycled)?.let { element to it }
    }.toMap()
    var images by remember(page.id, page.layoutRevision, page.revision, pageImages) {
        mutableStateOf(cachedImages)
    }
    LaunchedEffect(page.id, page.layoutRevision, page.revision, pageImages) {
        pageImages.forEach { element ->
            val bitmap = (cachedImage(element) ?: loadImage(element))
                ?.takeUnless(Bitmap::isRecycled)
                ?: return@forEach
            if (images[element] !== bitmap) {
                images = images + (element to bitmap)
            }
        }
    }
    val textBackgrounds = remember(page.elements) { page.textBackgroundRuns() }
    val textBackgroundPaint = remember {
        // 背景图不许开抗锯齿：九宫格相邻两格各画一条半覆盖的边会合成出一条透底的切割线。
        Paint(Paint.FILTER_BITMAP_FLAG)
    }
    val previewing = selectionPreviewStyle != null && activeSelection != null
    val decorationDrawCache = remember(page.elements, activeSelection, previewing) {
        ReaderPageDecorationDrawCache.create(
            if (previewing) page.withoutSelectionDecorations(activeSelection) else page
        )
    }
    val textBackgroundBands = remember(textElements, activeSelection, previewing) {
        if (previewing) {
            textElements.filterNot { activeSelection.contains(it, page.id.chapterIndex) }
                .mergeBackgroundBounds()
        } else textElements.mergeBackgroundBounds()
    }
    val selectedTextBounds = remember(
        textElements,
        activeSelection,
        page.searchStart,
        page.searchEndInclusive,
    ) {
        textElements
            .filter {
                page.isSearchResult(it) ||
                        activeSelection?.contains(it, page.id.chapterIndex) == true
            }
            .map(ReaderElement.Text::bounds)
            .mergeSelectionBounds()
    }
    val previewBounds = remember(textElements, activeSelection, previewing) {
        if (previewing) {
            textElements.filter { activeSelection.contains(it, page.id.chapterIndex) }
                .map(ReaderElement.Text::bounds)
                .mergeSelectionBounds()
        } else emptyList()
    }
    val textBackgroundSources = textBackgrounds.map { it.image.source }.distinct()
    // 位图归 ReaderTextBackgroundLoader 的字节上限 LRU 所有，组合里只留一个「解完了没有」的
    // 重绘信号。「源→位图」的映射不能存进组合状态（如 produceState）：换页时源列表一换键，
    // 映射就被重置成初始值，而初始值是组合期那一次同步查表——只要那一次没命中（LRU 被挤掉，
    // 或这一页的气泡源首次进入窗口），正文先画出来、气泡晚一两帧才补上，看着就是翻页闪一下。
    // 绘制期直读缓存（与滚动模式同一口径）没有这个窗口期：命中就画，而预热保证翻页前必命中。
    var textBackgroundRevision by remember(page.id, page.revision, textBackgroundSources) {
        mutableIntStateOf(0)
    }
    LaunchedEffect(page.id, page.revision, textBackgroundSources) {
        val missing = textBackgroundSources.filter { ReaderTextBackgroundLoader.cached(it) == null }
        if (missing.isNotEmpty()) {
            withContext(Dispatchers.IO) {
                missing.forEach(ReaderTextBackgroundLoader::load)
            }
            textBackgroundRevision++
        }
    }
    val tipPaints = remember(
        page.decoration.header,
        page.decoration.footer,
        drawDecoration,
    ) {
        if (!drawDecoration) emptyMap() else listOfNotNull(page.decoration.header, page.decoration.footer).associateWith { row ->
            Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
                color = row.colorArgb
                textSize = row.fontSizePx
                typeface = ReaderAndroidPaintFactory.loadTypeface(row.fontPath, 400, false)
            }
        }
    }
    Canvas(if (drawBackground) modifier.background(background) else modifier) {
        // Read inside the page's RenderNode, so a resume invalidates the cached body itself.
        redrawSignal.value
        val native = drawContext.canvas.nativeCanvas
        isolatedBackgroundImage?.takeIf { drawBackground }?.let {
            drawPageBackgroundImage(it, backgroundImageAlpha)
        }
        // 内容按旧 `ChapterProvider.visibleRect` 裁：背景色/背景图不裁（旧 View 里它们在
        // ContentTextView 之外）。但九宫格左右外扩与放大后的背景图天生超出内容框，裁剪框必须
        // 并上它们实际画出来的矩形，否则气泡会被页边距上下左右切成几截。
        // 与 Image/Selection 的绘制共用同一个 native canvas，故用原生 save/clipRect 即可。
        val contentClip = page.contentClipRect(textBackgrounds)
        val contentClipSave = native.save()
        native.clipRect(
            contentClip.left,
            contentClip.top,
            contentClip.right,
            contentClip.bottom,
        )
        // 对照旧 `TextLine.drawStyledBackgrounds`：先背景色、再背景图。色块是按行盒画的直边
        // 矩形，画在九宫格上面就会把气泡切出一截直边（旧版还直接不给带图的列铺色）。
        textBackgroundBands.forEach { band ->
            drawBackgroundBand(band, selection.toArgb())
        }
        // 快照读放在绘制期：异步补解完成后只重绘，不重组整页正文。
        textBackgroundRevision
        textBackgrounds.forEach { run ->
            ReaderTextBackgroundLoader.cached(run.image.source)?.let { bitmap ->
                drawTextBackground(native, bitmap, run, textBackgroundPaint)
            }
        }
        drawSelectionStylePreview(selectionPreviewStyle, previewBounds, beforeText = true)
        decorationDrawCache.halfHighlights.forEach { it.draw(native) }
        // 搜索命中和样式预览要按元素改颜色，这两段时间退回逐字绘制。
        val mergedTextRuns =
            if (previewing || page.searchStart != null) {
                emptyMap<ReaderElement.Text, ReaderTextDrawRun>()
            } else {
                textDrawRuns
            }
        page.elements.forEach { e -> when (e) {
            is ReaderElement.Text -> {
                val run = mergedTextRuns[e]
                if (run == null) {
                    val paint = paints.getValue(e.style)
                    paint.color = if (previewing && activeSelection.contains(e, page.id.chapterIndex)) {
                        selectionPreviewStyle.textColor ?: page.previewBaseTextColor(e)
                    } else page.resolvedColorArgb(e, readAloud.toArgb(), foregroundOverrides[e.style])
                    // HTML 原生下划线（<u>）在与规则自定义下划线同时存在时只画自定义那条：
                    // 旧版从不画 HTML 原生下划线，两条线叠在一起会多出旧版没有的观感。
                    // 链接下划线仍按旧版优先（`TextHtmlColumn.draw` 的 isUnderlineText）。
                    paint.isUnderlineText = (e.style.nativeUnderline && e.style.underline == null) ||
                            e.drawsLinkUnderline
                    native.drawText(e.value, e.bounds.left + e.glyphOffsetX, e.baselinePx, paint)
                    if (e.rubyText != null) {
                        drawRubyText(native, e, paint, mergedRunPaint)
                    }
                } else if (run.first === e) {
                    drawMergedTextRun(
                        canvas = native,
                        run = run,
                        stylePaint = paints.getValue(run.style),
                        colorArgb = page.resolvedColorArgb(
                            run.first,
                            readAloud.toArgb(),
                            foregroundOverrides[run.style],
                        ),
                        scratchPaint = mergedRunPaint,
                    )
                }
            }
            is ReaderElement.Image -> images[e]?.let { bitmap ->
                ReaderImageDrawLayout.forElement(e, bitmap.width, bitmap.height)?.let { layout ->
                    drawImage(
                        image = bitmap.asImageBitmap(),
                        dstOffset = IntOffset(layout.leftPx.roundToInt(), layout.topPx.roundToInt()),
                        dstSize = IntSize(
                            layout.widthPx.roundToInt().coerceAtLeast(1),
                            layout.heightPx.roundToInt().coerceAtLeast(1),
                        ),
                    )
                }
            } ?: drawRect(Color.Gray.copy(alpha = .18f), Offset(e.bounds.left, e.bounds.top), Size(e.bounds.width, e.bounds.height))
            is ReaderElement.RoleCast -> drawRoleCast(
                native, e,
                castColorArgb,
                castVariantArgb,
                io.legado.app.help.readaloud.cast.CastAvatarCache.cached(e.avatarUri),
            )
            is ReaderElement.BgmScene -> drawBgmScene(native, e, castColorArgb, castVariantArgb)
            is ReaderElement.Spacer -> Unit
            is ReaderElement.ParagraphMarker -> {
                if (e.label != null) {
                    drawNumberedParagraphMarker(native, e)
                } else if (e.circular) {
                    drawCircle(Color(e.colorArgb), e.strokeWidthPx / 2f, Offset(e.bounds.left, e.bounds.top))
                } else {
                    drawLine(
                        Color(e.colorArgb),
                        Offset(e.bounds.left, e.bounds.top),
                        Offset(e.bounds.right, e.bounds.bottom),
                        e.strokeWidthPx,
                    )
                }
            }
            is ReaderElement.Rule -> Unit
        } }
        // 同旧 `TextColumn.draw`：先画字，再把选区块压上去。
        selectedTextBounds.forEach { rect ->
            drawRect(
                legacySelectionFill,
                Offset(rect.left, rect.top),
                Size(rect.width, rect.height)
            )
        }
        page.dynamicEmphasisUnderlineRuns().forEach { run ->
            drawLine(
                color = Color(run.style.colorArgb),
                start = Offset(run.startPx, run.yPx),
                end = Offset(run.endPx, run.yPx),
                strokeWidth = run.style.widthPx,
            )
        }
        decorationDrawCache.contentRules.forEach { it.draw(native) }
        decorationDrawCache.styledUnderlines.forEach { it.draw(native) }
        drawSelectionStylePreview(selectionPreviewStyle, previewBounds, beforeText = false)
        decorationDrawCache.overlayRules.forEach { it.draw(native) }
        // 页眉页脚与角标必须画在内容裁剪之外：旧 View 里它们属于 PageView（在 ContentTextView
        // 之外），不受 `visibleRect` 约束；页脚整体位于 `contentBottomPx` 之下、页眉在
        // `contentTopPx` 之上，若留在裁剪里会被整条裁掉。
        native.restoreToCount(contentClipSave)
        if (drawDecoration) drawPageDecoration(native, page, tipPaints, badgeImage)
    }
}

private fun ReaderPage.withoutSelectionDecorations(selection: ReaderSelection): ReaderPage = copy(
    elements = elements.map { element ->
        if (element is ReaderElement.Text && selection.contains(element, id.chapterIndex)) {
            element.copy(style = element.style.copy(backgroundArgb = null, underline = null))
        } else element
    },
)

private fun ReaderPage.previewBaseTextColor(selected: ReaderElement.Text): Int =
    elements.asSequence()
        .filterIsInstance<ReaderElement.Text>()
        .filter { it.markingId == null && it.emphasized == selected.emphasized }
        .minByOrNull { kotlin.math.abs(it.chapterPosition - selected.chapterPosition) }
        ?.style?.colorArgb
        ?: selected.style.colorArgb

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawSelectionStylePreview(
    style: TextProcessStyle?,
    bounds: List<ReaderRect>,
    beforeText: Boolean,
) {
    style ?: return
    if (beforeText) {
        style.bgColor?.let { color ->
            bounds.forEach { rect ->
                drawRect(Color(color), Offset(rect.left, rect.top), Size(rect.width, rect.height))
            }
        }
        if (style.underlineMode == 7) {
            val color = style.underlineColor ?: return
            bounds.forEach { rect ->
                drawRect(
                    Color(color),
                    Offset(rect.left, rect.top + rect.height * 0.5f),
                    Size(rect.width, rect.height * 0.5f),
                )
            }
        }
        return
    }
    val color = style.underlineColor ?: return
    val stroke = style.underlineWidth.dp.toPx().coerceAtLeast(1f)
    bounds.forEach { rect ->
        val y = when (style.underlineMode) {
            6 -> rect.top + rect.height * 0.52f
            else -> rect.bottom + style.underlineOffset.dp.toPx()
        }
        when (style.underlineMode) {
            1, 6 -> drawLine(Color(color), Offset(rect.left, y), Offset(rect.right, y), stroke)
            2 -> {
                val on = 8.dp.toPx()
                val off = 5.dp.toPx()
                var x = rect.left
                while (x < rect.right) {
                    drawLine(
                        Color(color),
                        Offset(x, y),
                        Offset((x + on).coerceAtMost(rect.right), y),
                        stroke
                    )
                    x += on + off
                }
            }

            3 -> {
                val amplitude = 3.dp.toPx()
                val length = 12.dp.toPx()
                val path = Path().apply {
                    moveTo(rect.left, y)
                    var x = rect.left
                    var up = true
                    while (x < rect.right) {
                        val next = (x + length).coerceAtMost(rect.right)
                        quadraticTo((x + next) / 2f, y + if (up) -amplitude else amplitude, next, y)
                        up = !up
                        x = next
                    }
                }
                drawPath(path, Color(color), style = Stroke(stroke))
            }
        }
    }
}

@Composable
fun ReaderBackgroundSurface(
    backgroundImage: Drawable?,
    backgroundImageAlpha: Float,
    modifier: Modifier,
    animateAppearance: Boolean = false,
) {
    val isolatedBackgroundImage = remember(backgroundImage) { backgroundImage?.isolatedCopy() }
    val targetAlpha = if (isolatedBackgroundImage == null) 0f else backgroundImageAlpha
    val animatedAlpha by animateFloatAsState(
        targetValue = targetAlpha,
        animationSpec = if (animateAppearance) tween(400) else snap(),
        label = "readerBackgroundAlpha",
    )
    Canvas(modifier) {
        isolatedBackgroundImage?.let { drawable ->
            drawable.bounds = android.graphics.Rect(0, 0, size.width.roundToInt(), size.height.roundToInt())
            drawable.alpha = (animatedAlpha.coerceIn(0f, 1f) * 255).roundToInt()
            drawable.draw(drawContext.canvas.nativeCanvas)
        }
    }
}

private fun Drawable.isolatedCopy(): Drawable =
    constantState?.newDrawable()?.mutate() ?: mutate()

private fun ReaderPage.isSearchResult(text: ReaderElement.Text): Boolean {
    val start = searchStart ?: return false
    val end = searchEndInclusive ?: return false
    if (text.emphasized != searchIsTitle) return false
    val textEnd = text.chapterPosition + text.value.length - 1
    return text.chapterPosition <= maxOf(start, end) && textEnd >= minOf(start, end)
}

// 旧 `TextPage.upPageAloudSpan` 遍历页内**所有**行（含标题行）设置朗读高亮，因此这里不再
// 排除 emphasized：标题/标题分段在被朗读时同样高亮。
private fun ReaderPage.isReadAloud(text: ReaderElement.Text): Boolean =
    readAloudParagraphIndex != null && text.paragraphIndex == readAloudParagraphIndex

private fun ReaderPage.resolvedColorArgb(text: ReaderElement.Text, accentColorArgb: Int, bookOverrideArgb: Int?): Int =
    if (text.link != null || isSearchResult(text) || isReadAloud(text)) accentColorArgb
    else bookOverrideArgb ?: text.style.colorArgb

private fun solidPageBackground(base: Color, overlay: Drawable?, overlayAlpha: Float): Color? {
    if (overlay == null || overlayAlpha <= 0f) return base
    val color = Color((overlay as? ColorDrawable)?.color ?: return null)
    return color.copy(alpha = color.alpha * overlayAlpha.coerceIn(0f, 1f)).compositeOver(base)
}

internal fun bookForegroundOverrides(styles: Set<ReaderTextStyle>, solidBackground: Color?): Map<ReaderTextStyle, Int> {
    val background = solidBackground?.takeIf { it.alpha == 1f } ?: return emptyMap()
    val backgroundLuminance = background.luminance()
    val minimumContrast = 3f
    fun contrast(argb: Int): Float {
        val foreground = Color(argb).compositeOver(background).luminance()
        return (maxOf(foreground, backgroundLuminance) + 0.05f) /
            (minOf(foreground, backgroundLuminance) + 0.05f)
    }
    val canLighten = contrast(Color.White.toArgb()) >= minimumContrast
    val canDarken = contrast(Color.Black.toArgb()) >= minimumContrast
    return buildMap {
        for (style in styles) {
            val fallback = style.bookColorFallbackArgb ?: continue
            if (style.marked || style.backgroundArgb != null || style.backgroundImage != null) continue
            val bookContrast = contrast(style.colorArgb)
            if (bookContrast >= minimumContrast) continue
            val bookColor = Color(style.colorArgb)
            if (bookColor.red == bookColor.green && bookColor.green == bookColor.blue) {
                if (contrast(fallback) > bookContrast) put(style, fallback)
                continue
            }

            // Move the sRGB channels together to preserve hue. Prefer the original side of
            // the background luminance when that side can reach the contrast floor.
            val lighten = canLighten && (!canDarken || bookColor.luminance() >= backgroundLuminance)
            val neutral = if (lighten) 1f else 0f
            fun adjustedColor(amount: Float): Int = Color(
                red = bookColor.red + (neutral - bookColor.red) * amount,
                green = bookColor.green + (neutral - bookColor.green) * amount,
                blue = bookColor.blue + (neutral - bookColor.blue) * amount,
            ).toArgb()
            var low = 0f
            var high = 1f
            repeat(8) {
                val middle = (low + high) / 2f
                if (contrast(adjustedColor(middle)) >= minimumContrast) high = middle else low = middle
            }
            put(style, adjustedColor(high))
        }
    }
}

private fun ReaderPage.dynamicEmphasisUnderlineRuns(): List<ReaderEmphasisUnderlineRun> {
    val style = emphasisUnderlineStyle ?: return emptyList()
    // 命中位置只决定哪一行划线，线仍是整行（对照旧 View TextLine.drawTextLine）。
    return emphasisUnderlineRunsFor(style) { isSearchResult(it) || isReadAloud(it) }
}

@Composable
private fun ReaderPageDecorationOverlay(page: ReaderPage, modifier: Modifier) {
    val badge = page.decoration.bookmarkBadge
    val cachedBadgeImage = badge?.let(ReaderBookmarkBadgeRenderer::cachedResult)
    val badgeImage by produceState(cachedBadgeImage, badge) {
        value = badge?.let { it to withContext(Dispatchers.IO) { ReaderBookmarkBadgeRenderer.load(it) } }
    }
    val tipPaints = remember(page.decoration.header, page.decoration.footer) {
        listOfNotNull(page.decoration.header, page.decoration.footer).associateWith(::createTipPaint)
    }
    Canvas(modifier) {
        drawPageDecoration(drawContext.canvas.nativeCanvas, page, tipPaints, badgeImage)
    }
}

private fun createTipPaint(row: ReaderTipRow) = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
    color = row.colorArgb
    textSize = row.fontSizePx
    typeface = ReaderAndroidPaintFactory.loadTypeface(row.fontPath, 400, false, row.fontFamily)
}

internal fun <T> resolveReaderTipResource(
    row: ReaderTipRow,
    cached: Map<ReaderTipRow, T>,
    create: (ReaderTipRow) -> T,
): T = cached[row] ?: create(row)

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawPageDecoration(
    canvas: android.graphics.Canvas,
    page: ReaderPage,
    tipPaints: Map<ReaderTipRow, Paint>,
    badgeImage: Pair<io.legado.app.feature.reader.core.model.ReaderBookmarkBadge, Bitmap?>?,
) {
    page.decoration.header?.takeIf { it.visible }?.let { row ->
        val paint = resolveReaderTipResource(row, tipPaints, ::createTipPaint)
        drawTipRow(
            canvas,
            row,
            paint,
            // 旧版页眉是 includeFontPadding=false 的 TextView：基线 = −ascent（不含 leading）。
            ReaderTipRowLayout.headerBaseline(row.paddingTopPx, paint.fontMetrics.ascent),
        )
        row.dividerColorArgb?.let {
            val metrics = paint.fontMetrics
            val dividerY = ReaderTipRowLayout.extent(
                row.paddingTopPx, metrics.ascent, metrics.descent, row.paddingBottomPx,
            )
            drawReaderTipDivider(row, dividerY, it)
        }
    }
    page.decoration.footer?.takeIf { it.visible }?.let { row ->
        val paint = resolveReaderTipResource(row, tipPaints, ::createTipPaint)
        drawTipRow(
            canvas,
            row,
            paint,
            ReaderTipRowLayout.footerBaseline(
                size.height, row.paddingBottomPx, paint.fontMetrics.descent,
            ),
        )
        row.dividerColorArgb?.let {
            val metrics = paint.fontMetrics
            val dividerY = size.height - ReaderTipRowLayout.extent(
                row.paddingTopPx, metrics.ascent, metrics.descent, row.paddingBottomPx,
            )
            drawReaderTipDivider(row, dividerY, it)
        }
    }
    page.decoration.bookmarkBadge?.let { badge ->
        if (shouldDrawReaderBookmarkBadge(badge, badgeImage)) {
            ReaderBookmarkBadgeRenderer.draw(
                canvas,
                badge,
                badgeImage?.takeIf { it.first == badge }?.second,
            )
        }
    }
}

internal fun shouldDrawReaderBookmarkBadge(
    badge: io.legado.app.feature.reader.core.model.ReaderBookmarkBadge,
    loaded: Pair<io.legado.app.feature.reader.core.model.ReaderBookmarkBadge, Bitmap?>?,
): Boolean = badge.imageSource.isBlank() || loaded?.first == badge

/**
 * 正文的文字背景图绘制：平铺 / 拉伸 / 裁剪 / 九宫格四种 fit 全在这里，分页侧只负责算出
 * [io.legado.app.feature.reader.core.model.ReaderTextBackgroundRun] 的两个矩形。
 * 高亮规则编辑页的预览共用这一份，预览才会和正文一模一样。
 *
 * 背景用的画笔不许开抗锯齿：九宫格九条边落在半像素上时，相邻两格各画一条半覆盖的边，
 * source-over 合成不出满覆盖，气泡上就留下一条透出页面背景的笔直「切割线」。九宫格还要按
 * 每格的目标范围裁剪，避免补缝用的外扩区域重复叠加半透明像素。四周形状由图自身的 alpha 决定。
 */
internal fun drawTextBackground(
    canvas: android.graphics.Canvas,
    bitmap: Bitmap,
    run: io.legado.app.feature.reader.core.model.ReaderTextBackgroundRun,
    paint: Paint,
) {
    val bounds = run.contentBounds
    val image = run.image
    if (bounds.width <= 0f || bounds.height <= 0f) return
    val destination = android.graphics.RectF(bounds.left, bounds.top, bounds.right, bounds.bottom)
    // One paint is retained per page layer so page-turn frames do not allocate per styled run.
    // A tiled predecessor leaves a shader behind, therefore always clear it before reusing it.
    paint.shader = null
    paint.isAntiAlias = false
    val scale = image.scale.coerceIn(0.1f, 5f)
    when (image.fit) {
        1 -> {
            val width = bounds.width * scale
            val height = bounds.height * scale
            val rect = android.graphics.RectF(
                bounds.left + (bounds.width - width) / 2f,
                bounds.top + (bounds.height - height) / 2f,
                bounds.left + (bounds.width + width) / 2f,
                bounds.top + (bounds.height + height) / 2f,
            )
            canvas.save()
            canvas.clipRect(destination)
            canvas.drawBitmap(bitmap, null, rect, paint)
            canvas.restore()
        }
        2 -> {
            val fit = maxOf(bounds.width / bitmap.width, bounds.height / bitmap.height) * scale
            val width = bitmap.width * fit
            val height = bitmap.height * fit
            val rect = android.graphics.RectF(
                bounds.left + (bounds.width - width) / 2f,
                bounds.top + (bounds.height - height) / 2f,
                bounds.left + (bounds.width + width) / 2f,
                bounds.top + (bounds.height + height) / 2f,
            )
            canvas.save()
            canvas.clipRect(destination)
            canvas.drawBitmap(bitmap, null, rect, paint)
            canvas.restore()
        }
        3 -> drawNineSliceBackground(
            canvas = canvas,
            bitmap = bitmap,
            content = destination,
            frame = android.graphics.RectF(run.bounds.left, run.bounds.top, run.bounds.right, run.bounds.bottom),
            image = image,
            paint = paint,
        )
        else -> {
            val shader = BitmapShader(bitmap, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
            val matrix = android.graphics.Matrix().apply {
                setScale(scale, scale)
                postTranslate(bounds.left, bounds.top)
            }
            shader.setLocalMatrix(matrix)
            paint.shader = shader
            canvas.drawRect(destination, paint)
        }
    }
}

private fun drawNineSliceBackground(
    canvas: android.graphics.Canvas,
    bitmap: Bitmap,
    content: android.graphics.RectF,
    frame: android.graphics.RectF,
    image: ReaderTextBackgroundImage,
    paint: Paint,
) {
    ReaderNineSliceLayout.cells(
        bitmap.width,
        bitmap.height,
        ReaderRect(content.left, content.top, content.right, content.bottom),
        ReaderRect(frame.left, frame.top, frame.right, frame.bottom),
        image,
    ).forEach { cell ->
        val saveCount = canvas.save()
        try {
            // 外扩只负责盖到切分边界，最终每个像素仍归一格所有；否则半透明图的接缝会叠深。
            canvas.clipRect(
                cell.destination.left, cell.destination.top, cell.destination.right, cell.destination.bottom,
            )
            canvas.drawBitmap(
                bitmap,
                android.graphics.Rect(cell.source.left, cell.source.top, cell.source.right, cell.source.bottom),
                android.graphics.RectF(
                    cell.painted.left,
                    cell.painted.top,
                    cell.painted.right,
                    cell.painted.bottom,
                ),
                paint,
            )
        } finally {
            canvas.restoreToCount(saveCount)
        }
    }
}

/**
 * 胶囊底板：先铺底色（没设颜色就沿用正文反色派生的那层淡底），再按同一块圆角把底图裁进去。
 * 深浅模式各一套颜色和图，取哪一套在 [io.legado.app.help.readaloud.cast.CastCapsuleStyleStore.current] 里已经判好。
 */
private fun drawCapsuleBackground(
    native: android.graphics.Canvas,
    b: ReaderRect,
    h: Float,
    style: io.legado.app.feature.reader.core.cast.CastCapsuleStyle,
    fill: android.graphics.Paint,
) {
    val radius = style.cornerPx(h)
    val custom = style.bgColor != 0
    fill.color = if (custom) style.bgColor else (fill.color and 0x00FFFFFF) or (34 shl 24)
    native.drawRoundRect(b.left, b.top, b.right, b.bottom, radius, radius, fill)
    val image = style.bgImage
    if (image.isEmpty()) return
    val bitmap = io.legado.app.help.readaloud.cast.CastCapsuleImageCache.cached(image)
        ?.takeIf { !it.isRecycled } ?: return
    val rects = io.legado.app.help.readaloud.cast.CastCapsuleImageCache.coverRects(
        bitmap, b.left, b.top, b.right, b.bottom,
    ) ?: return
    native.save()
    val clip = android.graphics.Path().apply {
        addRoundRect(
            android.graphics.RectF(b.left, b.top, b.right, b.bottom),
            radius, radius, android.graphics.Path.Direction.CW,
        )
    }
    native.clipPath(clip)
    fill.color = android.graphics.Color.WHITE
    native.drawBitmap(bitmap, rects.first, rects.second, fill)
    native.restore()
}

/**
 * 段首配乐胶囊：`♪ 声音池名`。正文文字一字未改，朗读链路也读不到它。
 * 文案与宽度与测量侧共用 [io.legado.app.feature.reader.core.cast.CastCapsuleGeometry]。
 */
private fun drawBgmScene(
    native: android.graphics.Canvas,
    e: ReaderElement.BgmScene,
    colorArgb: Int,
    variantArgb: Int,
) {
    val b = e.bounds
    val h = b.height
    if (h <= 0f || b.width <= 0f) return
    val style = io.legado.app.help.readaloud.cast.CastCapsuleStyleStore
        .current(io.legado.app.help.readaloud.cast.CastCapsuleStyleStore.BGM)
    val fill = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        color = variantArgb
    }
    drawCapsuleBackground(native, b, h, style, fill)
    val geo = io.legado.app.feature.reader.core.cast.CastCapsuleGeometry
    val label = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        color = labelColor(colorArgb, style)
        textSize = h / geo.heightRatio * geo.textScale
    }
    val fm = label.fontMetrics
    native.drawText(
        geo.bgmLabel(e.poolName),
        b.left + h * geo.padRatio,
        (b.top + b.bottom) / 2f - (fm.ascent + fm.descent) / 2f,
        label,
    )
}


/**
 * 多角色分配胶囊：圆角底 + 头像（缺省画首字符占位圆）+ 名字 + 声音池小字 +（带变声时的）均衡器标记。
 * 未分配的那一颗只有人形图标，没有文字。
 * 几何与测量侧共用 [io.legado.app.feature.reader.core.cast.CastCapsuleGeometry]，颜色派生自正文色（主题安全）。
 * 圆角、底色、底图、头像形状与位移读 [io.legado.app.help.readaloud.cast.CastCapsuleStyleStore]。
 */
private fun drawRoleCast(
    native: android.graphics.Canvas,
    e: ReaderElement.RoleCast,
    colorArgb: Int,
    variantArgb: Int,
    avatar: android.graphics.Bitmap?,
) {
    val b = e.bounds
    val h = b.height
    if (h <= 0f || b.width <= 0f) return
    val castStore = io.legado.app.help.readaloud.cast.CastCapsuleStyleStore
    val style = castStore.current(
        if (e.name.isEmpty()) castStore.PLACEHOLDER else castStore.ROLE,
    )
    val fill = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        color = variantArgb
    }
    drawCapsuleBackground(native, b, h, style, fill)
    val cy = (b.top + b.bottom) / 2f
    val geo = io.legado.app.feature.reader.core.cast.CastCapsuleGeometry
    val d = style.avatarDiameter(h)
    // 两颗共用同一个落点（见 avatarLeft）：都是正方形底板、图标必须落在同一格中心，
    // 与「显示角色名/声音池」无关。
    val avatarLeft = b.left + style.avatarLeft(h)
    val avatarCy = cy + style.avatarCenterOffset(h)
    val textPx = h / geo.heightRatio * geo.textScale
    val name = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        color = labelColor(colorArgb, style)
        textSize = textPx
    }
    val nameFm = name.fontMetrics
    val nameBaseline = cy - (nameFm.ascent + nameFm.descent) / 2f
    if (e.name.isEmpty()) {
        // 未分配：胶囊里只有一个人形图标，文字一个不留（点它就是给这句分配角色）
        drawCastPersonIcon(
            native,
            avatarLeft + d / 2f,
            avatarCy,
            d,
            labelColor(variantArgb, style),
        )
        return
    }
    // 关掉的那一栏连宽度一起没有（测量侧读同一份开关），所以这里也只是跳过绘制
    if (style.showAvatar) {
        if (avatar != null && !avatar.isRecycled) {
            val bmp = android.graphics.Paint(
                android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.FILTER_BITMAP_FLAG,
            )
            native.save()
            val shape = android.graphics.Path().apply {
                addRoundRect(
                    android.graphics.RectF(avatarLeft, avatarCy - d / 2f, avatarLeft + d, avatarCy + d / 2f),
                    style.avatarCornerPx(d), style.avatarCornerPx(d),
                    android.graphics.Path.Direction.CW,
                )
            }
            native.clipPath(shape)
            native.drawBitmap(
                avatar, null,
                android.graphics.RectF(avatarLeft, avatarCy - d / 2f, avatarLeft + d, avatarCy + d / 2f),
                bmp,
            )
            native.restore()
        } else {
            val radius = style.avatarCornerPx(d)
            val left = avatarLeft
            val top = avatarCy - d / 2f
            fill.color = (variantArgb and 0x00FFFFFF) or (90 shl 24)
            native.drawRoundRect(left, top, left + d, top + d, radius, radius, fill)
            val initial = e.name.firstOrNull()?.toString() ?: "?"
            name.textAlign = android.graphics.Paint.Align.CENTER
            native.drawText(initial, left + d / 2f, avatarCy - (nameFm.ascent + nameFm.descent) / 2f, name)
            name.textAlign = android.graphics.Paint.Align.LEFT
        }
    }
    val nameWidth = if (style.showName) name.measureText(e.name) else 0f
    if (style.showName) {
        native.drawText(
            e.name,
            b.left + geo.textLeftPx(h, style),
            nameBaseline,
            name,
        )
    }
    if (style.showPool && e.voicePoolLabel.isNotEmpty()) {
        // 声音池：名字后的小字（无括号），与名字各自按字形垂直居中
        val pool = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = labelColor(variantArgb, style)
            textSize = textPx * geo.poolScale
        }
        val poolFm = pool.fontMetrics
        val poolBaseline = cy - (poolFm.ascent + poolFm.descent) / 2f
        native.drawText(
            e.voicePoolLabel,
            b.left + geo.poolLeftPx(h, style, nameWidth),
            poolBaseline,
            pool,
        )
    }
    if (e.voiceEffectMark) {
        // 这一句带变声器（正文胶囊那一栏设的，或角色的全局值）：右端画一撮均衡器小竖条
        val badge = h * geo.effectRatio
        drawCastEffectMark(
            native,
            b.right - h * geo.padRatio - badge / 2f,
            cy,
            badge,
            labelColor(variantArgb, style),
        )
    }
}

/** 设了实底色（尤其是不透明的自定义底）时，字色跟着正文色走会看不见，换成对比更强的那端。 */
private fun labelColor(baseArgb: Int, style: io.legado.app.feature.reader.core.cast.CastCapsuleStyle): Int {
    if (style.bgColor == 0) return baseArgb
    val alpha = (style.bgColor ushr 24) and 0xFF
    if (alpha < 128) return baseArgb
    val background = android.graphics.Color.red(style.bgColor) * 0.299f +
        android.graphics.Color.green(style.bgColor) * 0.587f +
        android.graphics.Color.blue(style.bgColor) * 0.114f
    val current = android.graphics.Color.red(baseArgb) * 0.299f +
        android.graphics.Color.green(baseArgb) * 0.587f +
        android.graphics.Color.blue(baseArgb) * 0.114f
    return if (background > current) android.graphics.Color.BLACK else android.graphics.Color.WHITE
}


/** 未分配占位胶囊的人形图标：一个头 + 一道肩线，不依赖任何字体。 */
private fun drawCastPersonIcon(
    native: android.graphics.Canvas,
    cx: Float,
    cy: Float,
    d: Float,
    colorArgb: Int,
) {
    if (d <= 0f) return
    val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        color = colorArgb
    }
    native.drawCircle(cx, cy - d * 0.16f, d * 0.17f, paint)
    val body = android.graphics.Path().apply {
        addArc(cx - d * 0.29f, cy + d * 0.06f, cx + d * 0.29f, cy + d * 0.52f, 180f, 180f)
        close()
    }
    native.drawPath(body, paint)
}

/** 变声器标记：宽 [w] 的四根圆头竖条，高矮不齐（均衡器样式），字号再大也只是等比放大。 */
private fun drawCastEffectMark(
    native: android.graphics.Canvas,
    cx: Float,
    cy: Float,
    w: Float,
    colorArgb: Int,
) {
    if (w <= 0f) return
    val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        color = colorArgb
        strokeCap = android.graphics.Paint.Cap.ROUND
        strokeWidth = w * 0.16f
    }
    val heights = floatArrayOf(0.4f, 0.85f, 0.55f, 1f)
    val step = w / heights.size
    heights.forEachIndexed { index, ratio ->
        val x = cx - w / 2f + step * (index + 0.5f)
        val half = w * ratio / 2f
        native.drawLine(x, cy - half, x, cy + half, paint)
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawReaderTipDivider(
    row: ReaderTipRow,
    dividerY: Float,
    colorArgb: Int,
) {
    // 旧版分隔线是 0.5dp 的 View，且随 `vwRoot` 的刘海 padding 内缩（不是整屏通栏）。
    val left = row.insetLeftPx
    val right = size.width - row.insetRightPx
    if (right <= left) return
    drawLine(
        Color(colorArgb),
        Offset(left, dividerY),
        Offset(right, dividerY),
        TIP_DIVIDER_THICKNESS_DP.dp.toPx(),
    )
}

private const val TIP_DIVIDER_THICKNESS_DP = 0.5f

private val ellipsizedTipCache = object : LinkedHashMap<String, String>(16, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean =
        size > 64
}

/**
 * 对照旧版页眉页脚 `TextView` 的 `maxLines=1 ellipsize=end`：装不下就在末尾加省略号截断，
 * 避免长章名/长模板把中、右槽的文案压在一起。结果按（文案、可用宽度、字号、字体）缓存，
 * 绘制期不重复测量。
 */
internal fun ellipsizeTipText(text: String, paint: Paint, maxWidthPx: Float): String {
    if (text.isEmpty()) return text
    if (maxWidthPx <= 0f) return ""
    if (paint.measureText(text) <= maxWidthPx) return text
    val key =
        "$text\u0000${maxWidthPx.toInt()}\u0000${paint.textSize}\u0000${paint.typeface?.hashCode()}"
    ellipsizedTipCache[key]?.let { return it }
    val ellipsis = "…"
    val ellipsisWidth = paint.measureText(ellipsis)
    var end = text.length
    while (end > 0 && paint.measureText(text, 0, end) + ellipsisWidth > maxWidthPx) end--
    val result = if (end <= 0) "" else text.substring(0, end) + ellipsis
    ellipsizedTipCache[key] = result
    return result
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawTipRow(
    canvas: android.graphics.Canvas,
    row: ReaderTipRow,
    paint: Paint,
    baseline: Float,
) {
    val leftEdge = row.paddingLeftPx
    val rightEdge = size.width - row.paddingRightPx
    val startTip = row.tips.firstOrNull { it.alignment == ReaderTipAlignment.START }
    val centerTip = row.tips.firstOrNull { it.alignment == ReaderTipAlignment.CENTER }
    val endTip = row.tips.firstOrNull { it.alignment == ReaderTipAlignment.END }
    fun tipWidth(tip: ReaderPageTip): Float =
        if (tip.visual == ReaderTipVisual.TEXT) paint.measureText(tip.text)
        else visualTipWidthPx(tip, paint)
    // 对照旧 `view_book_page.xml` 的三槽约束：
    // - 左槽 `layout_width=0dp` + `constraintHorizontal_weight=1`，右边界是 `barrier`
    //   （`barrierDirection=start`、`barrierAllowsGoneWidgets=false`）= 可见的中/右槽起始边的最小值，
    //   GONE（即没有该槽 tip）不参与；所以**只有左槽会被邻槽挤压**并在 barrier 处省略；
    // - 中槽 `wrap_content` 居中、右槽 `wrap_content` 靠右，两者都不受邻槽约束，只在整行宽度处省略
    //   （旧版就是这样：中/右槽长文案会压到邻槽上，不额外让位）。
    val barrierStart = listOfNotNull(
        centerTip?.let { size.width / 2f - tipWidth(it) / 2f },
        endTip?.let { rightEdge - tipWidth(it) },
    ).minOrNull()
    row.tips.forEach { tip ->
        if (tip.visual == ReaderTipVisual.TEXT) {
            val available = when (tip.alignment) {
                ReaderTipAlignment.START -> (barrierStart ?: rightEdge) - leftEdge
                else -> rightEdge - leftEdge
            }.coerceAtLeast(0f)
            val text = ellipsizeTipText(tip.text, paint, available)
            if (text.isEmpty()) return@forEach
            val x = when (tip.alignment) {
                ReaderTipAlignment.START -> {
                    paint.textAlign = Paint.Align.LEFT; leftEdge
                }
                ReaderTipAlignment.CENTER -> { paint.textAlign = Paint.Align.CENTER; size.width / 2f }
                ReaderTipAlignment.END -> {
                    paint.textAlign = Paint.Align.RIGHT; rightEdge
                }
            }
            canvas.drawText(text, x, baseline, paint)
        } else {
            drawVisualTip(canvas, row, tip, paint, baseline)
        }
    }
}

/** 非文字 tip（电池/箭头）的绘制宽度：`drawVisualTip` 与左槽 barrier 计算共用同一份几何。 */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.visualTipWidthPx(
    tip: ReaderPageTip,
    paint: Paint,
): Float {
    val unit = density
    val gap = 4f * unit
    val batteryWidth = 28f * unit
    val numberWidth = paint.measureText(tip.batteryPercent.coerceIn(0, 100).toString())
    val textWidth = paint.measureText(tip.text)
    return when (tip.visual) {
        ReaderTipVisual.BATTERY_OUTER -> batteryWidth + 2f * unit + numberWidth
        ReaderTipVisual.BATTERY_INNER -> (if (tip.text.isEmpty()) 0f else textWidth + gap) + batteryWidth
        ReaderTipVisual.BATTERY_ICON -> batteryWidth
        ReaderTipVisual.BATTERY_CLASSIC -> (if (tip.text.isEmpty()) 0f else textWidth + gap) + numberWidth + 10f * unit
        ReaderTipVisual.ARROW -> 12f * unit + 8f * unit + textWidth
        ReaderTipVisual.TEXT -> textWidth
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawVisualTip(
    canvas: android.graphics.Canvas,
    row: ReaderTipRow,
    tip: ReaderPageTip,
    paint: Paint,
    baseline: Float,
) {
    val unit = density
    val gap = 4f * unit
    val batteryWidth = 28f * unit
    val number = tip.batteryPercent.coerceIn(0, 100).toString()
    val numberWidth = paint.measureText(number)
    val textWidth = paint.measureText(tip.text)
    val visualWidth = visualTipWidthPx(tip, paint)
    val left = when (tip.alignment) {
        ReaderTipAlignment.START -> row.paddingLeftPx
        ReaderTipAlignment.CENTER -> (size.width - visualWidth) / 2f
        ReaderTipAlignment.END -> size.width - row.paddingRightPx - visualWidth
    }
    paint.textAlign = Paint.Align.LEFT
    when (tip.visual) {
        ReaderTipVisual.BATTERY_OUTER -> {
            drawBatteryGlyph(
                canvas,
                left,
                baseline,
                tip.batteryPercent,
                paint,
                drawNumberInside = false,
                fillInner = true
            )
            canvas.drawText(number, left + batteryWidth + 2f * unit, baseline, paint)
        }
        ReaderTipVisual.BATTERY_INNER -> {
            val batteryLeft = if (tip.text.isEmpty()) left else {
                canvas.drawText(tip.text, left, baseline, paint)
                left + textWidth + gap
            }
            // 旧 `BatteryView`：INNER 模式 `batteryFill.visibility = GONE`，只留外框与框内数字。
            drawBatteryGlyph(
                canvas,
                batteryLeft,
                baseline,
                tip.batteryPercent,
                paint,
                drawNumberInside = true,
                fillInner = false,
            )
        }
        ReaderTipVisual.BATTERY_ICON ->
            drawBatteryGlyph(
                canvas,
                left,
                baseline,
                tip.batteryPercent,
                paint,
                drawNumberInside = false,
                fillInner = true
            )
        ReaderTipVisual.BATTERY_CLASSIC -> {
            // 旧 `BatteryViewOrgin`：经典模式的文字与数字都用 `assets/font/number.ttf`。
            val numberPaint = Paint(paint).apply {
                batteryClassicTypeface?.let { typeface = it }
            }
            val classicNumberWidth = numberPaint.measureText(number)
            val numberLeft = if (tip.text.isEmpty()) left + 4f * unit else {
                canvas.drawText(tip.text, left, baseline, numberPaint)
                left + numberPaint.measureText(tip.text) + gap + 4f * unit
            }
            canvas.drawText(number, numberLeft, baseline, numberPaint)
            val top = baseline + numberPaint.fontMetrics.ascent - 2f * unit
            val bottom = baseline + numberPaint.fontMetrics.descent + 2f * unit
            val frame = Paint(numberPaint).apply {
                style = Paint.Style.STROKE; strokeWidth = unit.coerceAtLeast(1f)
            }
            canvas.drawRect(
                numberLeft - 2f * unit,
                top,
                numberLeft + classicNumberWidth + 2f * unit,
                bottom,
                frame
            )
            canvas.drawRect(
                numberLeft + classicNumberWidth + 2f * unit,
                top + (bottom - top) / 3f,
                numberLeft + classicNumberWidth + 4f * unit,
                bottom - (bottom - top) / 3f,
                Paint(numberPaint).apply { style = Paint.Style.FILL },
            )
        }
        ReaderTipVisual.ARROW -> {
            val centerY = baseline + (paint.fontMetrics.ascent + paint.fontMetrics.descent) / 2f
            val arrow = android.graphics.Path().apply {
                moveTo(left + 8f * unit, centerY - 5f * unit)
                lineTo(left + 3f * unit, centerY)
                lineTo(left + 8f * unit, centerY + 5f * unit)
            }
            // 旧 `BatteryView`：arrowIcon.alpha = 0.76（194/255）。
            canvas.drawPath(arrow, Paint(paint).apply {
                style = Paint.Style.STROKE
                strokeWidth = 1.5f * unit
                strokeCap = Paint.Cap.SQUARE
                strokeJoin = Paint.Join.MITER
                alpha = 194
            })
            canvas.drawText(tip.text, left + 20f * unit, baseline, paint)
        }
        ReaderTipVisual.TEXT -> Unit
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawBatteryGlyph(
    canvas: android.graphics.Canvas,
    left: Float,
    baseline: Float,
    batteryPercent: Int,
    paint: Paint,
    drawNumberInside: Boolean,
    fillInner: Boolean,
) {
    val unit = density
    val iconTop = baseline + (paint.fontMetrics.ascent + paint.fontMetrics.descent) / 2f - 6f * unit
    // 旧 ImageView 为 28×12dp centerCrop：24dp 矢量放大到 28dp，垂直裁去两侧各 8dp。
    batteryOutlineState?.newDrawable(appCtx.resources)?.mutate()?.apply {
        setTint(paint.color)
        alpha = 194 // 旧 BatteryView.batteryIcon.alpha = 0.76
        setBounds(
            left.toInt(),
            (iconTop - 8f * unit).toInt(),
            (left + 28f * unit).toInt(),
            (iconTop + 20f * unit).toInt(),
        )
        draw(canvas)
    }
    val innerWidth = 17f * unit * batteryPercent.coerceIn(0, 100) / 100f
    if (fillInner && innerWidth > 0f) {
        val fill = Paint(paint).apply { style = Paint.Style.FILL }
        canvas.drawRoundRect(
            left + 4.2f * unit,
            iconTop + 2f * unit,
            left + 4.2f * unit + innerWidth,
            iconTop + 10f * unit,
            unit,
            unit,
            fill,
        )
    }
    if (drawNumberInside) {
        val numberPaint = Paint(paint).apply {
            textSize = 8f * unit
            textAlign = Paint.Align.CENTER
            isFakeBoldText = true
        }
        val centerY =
            iconTop + 6f * unit - (numberPaint.fontMetrics.ascent + numberPaint.fontMetrics.descent) / 2f
        canvas.drawText(
            batteryPercent.coerceIn(0, 100).toString(),
            left + 12.8f * unit,
            centerY,
            numberPaint,
        )
    }
}

// Marker numbers are decorations, so they never enter text selection or semantic offsets.
private val paragraphMarkerPaint = ThreadLocal.withInitial {
    android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = android.graphics.Paint.Align.RIGHT
    }
}

private fun drawNumberedParagraphMarker(canvas: android.graphics.Canvas, marker: ReaderElement.ParagraphMarker) {
    val paint = paragraphMarkerPaint.get()!!
    paint.color = marker.colorArgb
    paint.textSize = marker.textSizePx
    canvas.drawText(marker.label.orEmpty(), marker.bounds.right, marker.bounds.bottom, paint)
}
