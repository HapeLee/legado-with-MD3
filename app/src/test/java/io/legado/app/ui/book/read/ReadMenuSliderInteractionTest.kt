package io.legado.app.ui.book.read

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import io.legado.app.domain.model.settings.AppUiConfiguration
import io.legado.app.ui.theme.AppTheme
import io.legado.app.ui.theme.LegadoTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode
import splitties.init.injectAsAppCtx

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35], qualifiers = "en-rUS-w400dp-h800dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
class ReadMenuSliderInteractionTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun horizontalGlassBrightnessPreviewsAndCommitsAfterTurningOffFollowSystem() {
        val auto = mutableStateOf(true)
        val brightness = mutableStateOf(50)
        val previews = mutableListOf<Int>()
        val commits = mutableListOf<Int>()
        show {
            Box(Modifier.width(360.dp)) {
                BrightnessBar(
                    brightness = brightness.value,
                    brightnessAuto = auto.value,
                    onBrightnessChange = { commits += it; brightness.value = it },
                    onToggleAuto = { auto.value = !auto.value },
                    onTogglePosition = {},
                    colors = ReadMenuColors(
                        LegadoTheme.colorScheme.surface,
                        LegadoTheme.colorScheme.onSurface,
                    ),
                    menuConfig = ReadMenuConfig(),
                    backdrop = rememberLayerBackdrop(),
                    buttonGlassEnabled = true,
                    glassThumbEnabled = true,
                    onBrightnessPreview = { previews += it },
                )
            }
        }

        val slider = compose.onNodeWithContentDescription("Brightness")
        slider.assertIsNotEnabled()
        compose.onNodeWithContentDescription("Follow System").performClick()
        slider.assertIsEnabled()
        startDrag(slider)
        compose.runOnIdle {
            assertTrue("Dragging must preview before release", previews.any { it > 50 })
            assertTrue("Dragging must not persist every preview", commits.isEmpty())
        }
        slider.performTouchInput { up() }
        compose.runOnIdle {
            assertEquals(1, commits.size)
            assertTrue(commits.single() > 50)
            assertEquals(previews.last(), commits.single())
            assertEquals(commits.single(), brightness.value)
        }
    }

    @Test
    fun glassDragUsesUpdatedChangeAndFinishedCallbacksWithoutChangingGeometry() {
        val generation = mutableStateOf(0)
        val value = mutableStateOf(50f)
        val changes = mutableListOf<Int>()
        val finishes = mutableListOf<Int>()
        show {
            // Use local function references with captures, as BrightnessBar does.
            val callbackGeneration = generation.value
            fun change(next: Float) {
                changes += callbackGeneration
                value.value = next
            }
            fun finished() {
                finishes += callbackGeneration
            }

            ReadMenuSlider(
                value = value.value,
                onValueChange = ::change,
                onValueChangeFinished = ::finished,
                valueRange = 0f..100f,
                modifier = Modifier.width(240.dp),
                backdrop = rememberLayerBackdrop(),
                glassThumbEnabled = true,
                accessibilityLabel = "Slider",
            )
        }
        compose.runOnIdle { generation.value = 1 }
        val slider = compose.onNodeWithContentDescription("Slider")
        startDrag(slider)
        slider.performTouchInput { up() }
        compose.runOnIdle {
            assertTrue(changes.isNotEmpty())
            assertTrue(changes.all { it == 1 })
            assertEquals(listOf(1), finishes)
            assertTrue(value.value > 50f)
        }
    }

    @Test
    fun disablingGlassSliderDuringDragDoesNotCommitFromGestureCancellation() {
        val enabled = mutableStateOf(true)
        val value = mutableStateOf(50f)
        val changes = mutableListOf<Float>()
        val commits = mutableListOf<Float>()
        var cancellations = 0
        show {
            ReadMenuSlider(
                value = value.value,
                onValueChange = { changes += it; value.value = it },
                onValueCommit = { commits += it },
                onDragCancel = { cancellations++ },
                enabled = enabled.value,
                valueRange = 0f..100f,
                modifier = Modifier.width(240.dp),
                backdrop = rememberLayerBackdrop(),
                glassThumbEnabled = true,
                accessibilityLabel = "Slider",
            )
        }
        val slider = compose.onNodeWithContentDescription("Slider")
        startDrag(slider)
        compose.runOnIdle { enabled.value = false }
        slider.assertIsNotEnabled()
        compose.runOnIdle { assertEquals(1, cancellations) }
        val previewCount = changes.size
        slider.performTouchInput { up() }
        slider.performSemanticsAction(SemanticsActions.SetProgress) { setProgress ->
            assertEquals(false, setProgress(90f))
        }
        compose.runOnIdle {
            assertEquals(previewCount, changes.size)
            assertEquals(1, cancellations)
            assertTrue("Disabling must not commit a cancelled drag", commits.isEmpty())
        }
    }

    @Test
    fun glassTrackTapUsesNewRangeAndCommitCallbackAfterChapterChanges() {
        val maximum = mutableStateOf(100f)
        val commits = mutableListOf<Pair<Float, Float>>()
        show {
            val rangeEnd = maximum.value
            ReadMenuSlider(
                value = 50f,
                onValueChange = {},
                onValueCommit = { commits += rangeEnd to it },
                valueRange = 0f..rangeEnd,
                modifier = Modifier.width(240.dp),
                backdrop = rememberLayerBackdrop(),
                glassThumbEnabled = true,
                accessibilityLabel = "Slider",
            )
        }
        val slider = compose.onNodeWithContentDescription("Slider")
        // Start the pointer-input coroutine before changing the range.
        slider.performTouchInput { click(Offset(width * 0.75f, centerY)) }
        compose.runOnIdle {
            assertEquals(75f, commits.single().second, 1f)
            commits.clear()
            maximum.value = 200f
        }
        slider.performTouchInput {
            click(Offset(width * 0.75f, centerY))
        }
        compose.runOnIdle {
            assertEquals(1, commits.size)
            assertEquals(200f, commits.single().first)
            assertEquals(150f, commits.single().second, 1f)
        }
    }

    @Test
    fun glassThumbDragUsesNewRangeAfterAnEarlierDrag() {
        val maximum = mutableStateOf(100f)
        val value = mutableStateOf(50f)
        val commits = mutableListOf<Float>()
        show {
            ReadMenuSlider(
                value = value.value,
                onValueChange = { value.value = it },
                onValueCommit = { commits += it },
                valueRange = 0f..maximum.value,
                modifier = Modifier.width(240.dp),
                backdrop = rememberLayerBackdrop(),
                glassThumbEnabled = true,
                accessibilityLabel = "Slider",
            )
        }
        val slider = compose.onNodeWithContentDescription("Slider")
        // Activate the thumb's pointer-input coroutine before replacing its animation.
        startDrag(slider)
        slider.performTouchInput { up() }
        compose.runOnIdle {
            assertEquals(70f, commits.single(), 1f)
            commits.clear()
            maximum.value = 200f
            value.value = 100f
        }

        startDrag(slider)
        slider.performTouchInput { up() }
        compose.runOnIdle {
            assertEquals(1, commits.size)
            assertEquals("The new range maps a 20% drag to 40 units", 140f, commits.single(), 1f)
            assertEquals(140f, value.value, 1f)
        }
    }

    @Test
    fun glassThumbDragUsesNewLayoutDirectionAfterAnEarlierDrag() {
        val direction = mutableStateOf(LayoutDirection.Ltr)
        val value = mutableStateOf(50f)
        val commits = mutableListOf<Float>()
        show {
            CompositionLocalProvider(LocalLayoutDirection provides direction.value) {
                ReadMenuSlider(
                    value = value.value,
                    onValueChange = { value.value = it },
                    onValueCommit = { commits += it },
                    valueRange = 0f..100f,
                    modifier = Modifier.width(240.dp),
                    backdrop = rememberLayerBackdrop(),
                    glassThumbEnabled = true,
                    accessibilityLabel = "Slider",
                )
            }
        }
        val slider = compose.onNodeWithContentDescription("Slider")
        startDrag(slider)
        slider.performTouchInput { up() }
        compose.runOnIdle {
            assertEquals(70f, commits.single(), 1f)
            commits.clear()
            direction.value = LayoutDirection.Rtl
            value.value = 50f
        }

        startDrag(slider)
        slider.performTouchInput { up() }
        compose.runOnIdle {
            assertEquals(1, commits.size)
            assertEquals("Dragging right must decrease the value in RTL", 30f, commits.single(), 1f)
            assertEquals(30f, value.value, 1f)
        }
    }

    @Test
    fun changingGlassRangeDuringDragCancelsWithoutPreviewingOrCommittingTheOldValue() {
        val maximum = mutableStateOf(100f)
        val value = mutableStateOf(50f)
        val changes = mutableListOf<Float>()
        val commits = mutableListOf<Float>()
        val cancelledRanges = mutableListOf<Float>()
        show {
            val rangeEnd = maximum.value
            ReadMenuSlider(
                value = value.value,
                onValueChange = { changes += it; value.value = it },
                onValueCommit = { commits += it },
                onDragCancel = { cancelledRanges += rangeEnd },
                valueRange = 0f..rangeEnd,
                modifier = Modifier.width(240.dp),
                backdrop = rememberLayerBackdrop(),
                glassThumbEnabled = true,
                accessibilityLabel = "Slider",
            )
        }
        val slider = compose.onNodeWithContentDescription("Slider")
        startDrag(slider)
        var previewCount = 0
        compose.runOnIdle {
            assertEquals(70f, value.value, 1f)
            assertTrue(commits.isEmpty())
            previewCount = changes.size
            maximum.value = 200f
            value.value = 100f
        }
        compose.runOnIdle {
            assertEquals(listOf(200f), cancelledRanges)
            assertEquals("Cancelling the old thumb must not preview its value", previewCount, changes.size)
            assertEquals(100f, value.value, 1f)
            assertTrue("Replacing the animation must not commit the old chapter's value", commits.isEmpty())
        }
        slider.performTouchInput { up() }
        compose.runOnIdle {
            assertEquals(previewCount, changes.size)
            assertTrue(commits.isEmpty())
        }

        startDrag(slider)
        slider.performTouchInput { up() }
        compose.runOnIdle {
            assertEquals(listOf(200f), cancelledRanges)
            assertEquals(1, commits.size)
            assertEquals(140f, commits.single(), 1f)
            assertEquals(140f, value.value, 1f)
        }
    }

    @Test
    fun glassThumbDragUsesNewWidthAfterAnEarlierDrag() {
        val width = mutableStateOf(240.dp)
        val value = mutableStateOf(50f)
        val commits = mutableListOf<Float>()
        show {
            ReadMenuSlider(
                value = value.value,
                onValueChange = { value.value = it },
                onValueCommit = { commits += it },
                valueRange = 0f..100f,
                modifier = Modifier.width(width.value),
                backdrop = rememberLayerBackdrop(),
                glassThumbEnabled = true,
                accessibilityLabel = "Slider",
            )
        }
        val slider = compose.onNodeWithContentDescription("Slider")
        startDrag(slider)
        slider.performTouchInput { up() }
        compose.runOnIdle {
            assertEquals(70f, commits.single(), 1f)
            commits.clear()
            width.value = 360.dp
            value.value = 50f
        }

        startDrag(slider)
        slider.performTouchInput { up() }
        compose.runOnIdle {
            assertEquals(1, commits.size)
            assertEquals("Drag mapping must use the resized track width", 70f, commits.single(), 1f)
            assertEquals(70f, value.value, 1f)
        }
    }

    @Test
    fun ordinaryHorizontalBrightnessStillAcceptsProgressAfterTurningOffFollowSystem() =
        verifyOrdinaryBrightness(vertical = false)

    @Test
    fun verticalBrightnessStillAcceptsProgressAfterTurningOffFollowSystem() =
        verifyOrdinaryBrightness(vertical = true)

    private fun verifyOrdinaryBrightness(vertical: Boolean) {
        val auto = mutableStateOf(true)
        val brightness = mutableStateOf(50)
        val previews = mutableListOf<Int>()
        val commits = mutableListOf<Int>()
        show {
            Box(Modifier.width(360.dp)) {
                BrightnessBar(
                    brightness = brightness.value,
                    brightnessAuto = auto.value,
                    onBrightnessChange = { commits += it; brightness.value = it },
                    onToggleAuto = { auto.value = !auto.value },
                    onTogglePosition = {},
                    vertical = vertical,
                    colors = ReadMenuColors(
                        LegadoTheme.colorScheme.surface,
                        LegadoTheme.colorScheme.onSurface,
                    ),
                    menuConfig = ReadMenuConfig(),
                    onBrightnessPreview = { previews += it },
                )
            }
        }
        compose.onNodeWithContentDescription("Follow System").performClick()
        compose.onNodeWithContentDescription("Brightness")
            .assertIsEnabled()
            .performSemanticsAction(SemanticsActions.SetProgress) { it(75f) }
        compose.runOnIdle {
            assertEquals(75, previews.last())
            assertEquals(listOf(75), commits)
            assertEquals(75, brightness.value)
        }
    }

    // Call with the thumb at the midpoint so down(center) starts a thumb drag.
    private fun startDrag(slider: SemanticsNodeInteraction) {
        slider.performTouchInput { down(center) }
        // The thumb's target is updated by a coroutine; allow it to run before release.
        slider.performTouchInput { moveBy(Offset(width * 0.2f, 0f)) }
        compose.waitForIdle()
    }

    private fun show(content: @Composable () -> Unit) {
        RuntimeEnvironment.getApplication().injectAsAppCtx()
        compose.setContent {
            CompositionLocalProvider(LocalInspectionMode provides true) {
                AppTheme(AppUiConfiguration(), applyBackground = false, content = content)
            }
        }
    }
}
