package io.legado.app.ui.main

import android.app.Application
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.adaptive.HingeInfo
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.scene.Scene
import androidx.navigation3.scene.SinglePaneSceneStrategy
import androidx.navigation3.ui.NavDisplay
import io.legado.app.domain.model.settings.AppUiConfiguration
import io.legado.app.ui.theme.AppTheme
import io.legado.app.ui.widget.components.navigation.MultiPaneMode
import kotlinx.collections.immutable.toImmutableList
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import splitties.init.injectAsAppCtx

/**
 * 快速连续导航（前进入场未结束立即退出/再次进入）时，NavDisplay 必须仍保持每个 NavEntry
 * 只被一个场景渲染。旧版 navigation3 在 ListDetailScene 双栏转场重叠时会留下过期场景，
 * 触发 SaveableStateHolder 重复 key 崩溃或排除表缺项。
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class MainPaneOverlapTransitionTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun overlappingPanePushAndPopDoesNotCrash() {
        RuntimeEnvironment.getApplication().injectAsAppCtx()
        val stack = mutableStateListOf<NavKey>(MainRouteHome)
        val tracker = MainNavRouteTracker()
        val displayLeft = mutableFloatStateOf(0f)
        val decorator = NavigationPageSceneDecorator(displayLeft)
        val environment = MainAdaptiveLayoutEnvironment(
            bounds = Rect(0f, 0f, 1280f, 1600f),
            windowSize = DpSize(1280.dp, 1600.dp),
            hinges = emptyList<HingeInfo>().toImmutableList(),
            mode = MultiPaneMode.Auto,
            navigationRailWidth = 96.dp,
        )

        compose.setContent {
            val paneStack = stack.toList()
            val paneParentIsHome = paneStack.getOrNull(paneStack.lastIndex - 1) == MainRouteHome ||
                    paneStack.size == 1 && paneStack.firstOrNull() == MainRouteHome
            val listDetailEnabled = environment.paneLayout(paneParentIsHome) != null
            val hasAdaptivePair = listDetailEnabled && paneStack.size >= 2 &&
                    paneStack.takeLast(2).all { supportsMainPanes(it::class) }
            val currentHasAdaptivePair by rememberUpdatedState(hasAdaptivePair)
            val listDetailStrategy = remember(listDetailEnabled) {
                ListDetailSceneStrategy(
                    isEnabled = { listDetailEnabled },
                    isEntryRetained = { contentKey ->
                        stack.any { NavEntry(it) {}.contentKey == contentKey }
                    },
                    stackSize = { stack.size },
                    environment = { environment },
                    canCollapse = { !currentHasAdaptivePair },
                )
            }
            AppTheme(AppUiConfiguration(), darkTheme = false, applyBackground = false) {
                SharedTransitionLayout {
                    NavDisplay(
                        backStack = stack,
                        sharedTransitionScope = this,
                        entryDecorators = listOf(
                            rememberSaveableStateHolderNavEntryDecorator<NavKey>(),
                            rememberViewModelStoreNavEntryDecorator<NavKey>(),
                        ),
                        sceneStrategies = listOf(
                            ModalOverlaySceneStrategy(),
                            listDetailStrategy,
                            SinglePaneSceneStrategy(),
                        ),
                        sceneDecoratorStrategies = listOf(decorator),
                        transitionSpec = {
                            if (targetState is ListDetailScene) {
                                EnterTransition.None togetherWith ExitTransition.None
                            } else {
                                slideForward() togetherWith slideAway()
                            }
                        },
                        popTransitionSpec = {
                            if (initialState is ListDetailScene) {
                                EnterTransition.None togetherWith fadeOut(tween(220))
                            } else {
                                slideBack() togetherWith slideAway()
                            }
                        },
                        onBack = { if (stack.size > 1) stack.removeAt(stack.lastIndex) },
                        entryProvider = mainPaneEntryProvider(
                            backStack = stack,
                            panesEnabled = listDetailEnabled,
                            tracker = tracker,
                            navigate = {},
                        ) {
                            entry<MainRouteHome> { BasicText("Home") }
                            entry<MainRouteSettings> { BasicText("Settings") }
                        },
                    )
                }
            }
        }

        fun frames(count: Int) {
            repeat(count) {
                compose.mainClock.advanceTimeByFrame()
                compose.waitForIdle()
            }
        }

        compose.waitForIdle()
        compose.mainClock.autoAdvance = false

        // 前进入场尚未结束就出栈，再立刻重新进入（issue #2813 的平板双栏退设/再进路径）。
        compose.runOnIdle { stack.add(MainRouteSettings) }
        frames(3)
        compose.runOnIdle { stack.removeAt(stack.lastIndex) }
        frames(3)
        compose.runOnIdle { stack.add(MainRouteSettings) }
        frames(3)
        compose.runOnIdle { stack.removeAt(stack.lastIndex) }
        frames(40)
        compose.runOnIdle { stack.add(MainRouteSettings) }
        frames(40)
    }

    private fun AnimatedContentTransitionScope<Scene<NavKey>>.slideForward(): EnterTransition =
        slideIntoContainer(
            towards = AnimatedContentTransitionScope.SlideDirection.Start,
            animationSpec = tween(480),
            initialOffset = { it },
        ) + fadeIn(tween(360))

    private fun AnimatedContentTransitionScope<Scene<NavKey>>.slideAway(): ExitTransition =
        slideOutOfContainer(
            towards = AnimatedContentTransitionScope.SlideDirection.Start,
            animationSpec = tween(480),
            targetOffset = { it / 4 },
        ) + fadeOut(tween(360))

    private fun AnimatedContentTransitionScope<Scene<NavKey>>.slideBack(): EnterTransition =
        slideIntoContainer(
            towards = AnimatedContentTransitionScope.SlideDirection.Start,
            animationSpec = tween(480),
            initialOffset = { -it / 4 },
        ) + fadeIn(tween(360))
}
