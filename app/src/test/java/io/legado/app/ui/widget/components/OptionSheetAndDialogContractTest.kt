package io.legado.app.ui.widget.components

import android.app.Application
import android.app.Dialog
import android.os.SystemClock
import android.view.MotionEvent
import androidx.activity.ComponentDialog
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Storage
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import io.legado.app.domain.model.settings.AppShellSettings
import io.legado.app.domain.model.settings.AppUiConfiguration
import io.legado.app.ui.theme.AppTheme
import io.legado.app.ui.theme.LocalLegadoThemeColors
import io.legado.app.ui.theme.MiuixThemeWrapper
import io.legado.app.ui.theme.ThemeResolver
import io.legado.app.ui.widget.components.alert.AppAlertDialog
import io.legado.app.ui.widget.components.modalBottomSheet.OptionCard
import io.legado.app.ui.widget.components.modalBottomSheet.OptionSheet
import io.legado.app.ui.widget.components.mochi.mochiOverlayContentModifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode
import org.robolectric.shadows.ShadowDialog
import splitties.init.injectAsAppCtx

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35], qualifiers = "w398dp-h800dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
class OptionSheetAndDialogContractTest {
    @get:Rule val compose = createComposeRule()

    private fun setContentWithEngine(
        engine: String = "material",
        content: @Composable () -> Unit,
    ) {
        RuntimeEnvironment.getApplication().injectAsAppCtx()
        compose.setContent {
            AppTheme(
                AppUiConfiguration(appShell = AppShellSettings(composeEngine = engine)),
                applyBackground = false,
                content = content,
            )
        }
    }

    @Test
    fun optionCardExposesSelectedSemanticsOnlyWhenProvidedAndRendersDescription() {
        var clicked = 0
        setContentWithEngine("material") {
            Row {
                OptionCard(
                    icon = Icons.Default.Storage,
                    text = "覆盖恢复",
                    description = "以备份为准替换冲突项",
                    selected = true,
                    onClick = { clicked++ },
                )
                OptionCard(
                    icon = Icons.Default.Cloud,
                    text = "保留本机",
                    description = "仅补充缺失项",
                    selected = false,
                    onClick = {},
                )
                OptionCard(
                    icon = Icons.Default.Cloud,
                    text = "普通操作",
                    onClick = {},
                )
            }
        }

        val withDescHeight = compose.onNodeWithText("覆盖恢复")
            .assertIsDisplayed()
            .assertIsSelected()
            .getUnclippedBoundsInRoot()
            .height
        compose.onNodeWithText("以备份为准替换冲突项").assertIsDisplayed()
        compose.onNodeWithText("保留本机").assertIsDisplayed().assertIsNotSelected()
        val withoutDescHeight = compose.onNodeWithText("普通操作")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Selected))
            .getUnclippedBoundsInRoot()
            .height

        compose.onNodeWithText("覆盖恢复").performClick()
        compose.runOnIdle {
            assertEquals(1, clicked)
            assertTrue("Expected card with description >= 112.dp, got $withDescHeight", withDescHeight >= 112.dp)
            assertTrue("Expected card without description >= 100.dp, got $withoutDescHeight", withoutDescHeight >= 100.dp)
        }
    }

    @Test
    fun optionSheetScrollableTogglesVerticalScrollAndDeliversClicks() {
        var scrollable by mutableStateOf(true)
        var clicks = 0
        setContentWithEngine("material") {
            OptionSheet(
                show = true,
                onDismissRequest = {},
                title = "导出选项",
                scrollable = scrollable,
            ) {
                repeat(4) { index ->
                    OptionCard(
                        icon = Icons.Default.Storage,
                        text = "选项$index",
                        description = "说明$index",
                        onClick = { clicks++ },
                    )
                }
            }
        }

        compose.waitForIdle()
        compose.onNode(hasScrollAction()).assertExists()
        compose.onNodeWithText("选项0").assertIsDisplayed().performClick()
        compose.runOnIdle {
            assertEquals(1, clicks)
            scrollable = false
        }
        compose.waitForIdle()
        compose.onNode(hasScrollAction()).assertDoesNotExist()
        compose.onNodeWithText("选项0").assertIsDisplayed()
    }

    @Test
    fun alertDialogContentHeightAndFixedHeightContract() {
        var maxHeight by mutableStateOf<androidx.compose.ui.unit.Dp?>(240.dp)
        var fixedHeight by mutableStateOf(false)
        setContentWithEngine("material") {
            AppAlertDialog(
                show = true,
                onDismissRequest = {},
                title = "列表弹窗",
                content = {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .height(600.dp)
                            .testTag("dialog_body_child")
                    )
                },
                contentMaxHeight = maxHeight,
                fixedContentHeight = fixedHeight,
            )
        }

        // 默认限高 + 非固定：外层附带 verticalScroll，且视口高度受 contentMaxHeight 上限约束。
        val scrollViewportHeight = compose.onNode(hasScrollAction())
            .assertExists()
            .getUnclippedBoundsInRoot()
            .height
        assertTrue(
            "Expected scroll viewport height <= 240.dp, got $scrollViewportHeight",
            scrollViewportHeight <= 240.dp,
        )

        // 固定高度 + 有上限：精确固定到 180.dp 且去掉外层 verticalScroll。
        compose.runOnIdle {
            maxHeight = 180.dp
            fixedHeight = true
        }
        compose.onNode(hasScrollAction()).assertDoesNotExist()
        compose.onNodeWithTag("dialog_body_child").assertHeightIsEqualTo(180.dp)

        // fixedContentHeight = true 但 contentMaxHeight = null：忽略固定高度并保留常规垂直滚动。
        compose.runOnIdle {
            maxHeight = null
            fixedHeight = true
        }
        compose.onNode(hasScrollAction()).assertExists()
    }

    @Test
    fun alertDialogDismissibleControlsBackDismissAcrossStandardAndGenericOverload() {
        var useGeneric by mutableStateOf(true)
        var dismissible by mutableStateOf(true)
        var data by mutableStateOf<String?>("加载中")
        var dismissCount by mutableIntStateOf(0)
        setContentWithEngine("material") {
            if (useGeneric) {
                AppAlertDialog(
                    data = data,
                    onDismissRequest = { dismissCount++ },
                    title = "进度",
                    textProvider = { this },
                    dismissible = dismissible,
                    contentMaxHeight = 240.dp,
                )
            } else {
                AppAlertDialog(
                    show = true,
                    onDismissRequest = { dismissCount++ },
                    title = "标准不可关闭弹窗",
                    text = "不可中断操作",
                    dismissible = dismissible,
                )
            }
        }

        compose.onNodeWithText("进度").assertIsDisplayed()
        compose.onNodeWithText("加载中").assertIsDisplayed()

        // 正向对照：dismissible = true 时系统返回与外部点击都应触发 onDismissRequest。
        val latestDialog = ShadowDialog.getLatestDialog() as? ComponentDialog
        assertNotNull(latestDialog)
        compose.runOnIdle {
            latestDialog!!.onBackPressedDispatcher.onBackPressed()
        }
        compose.waitForIdle()
        assertEquals(1, dismissCount)

        compose.runOnIdle {
            dispatchOutsideTouch(ShadowDialog.getLatestDialog()!!)
        }
        compose.waitForIdle()
        assertEquals(2, dismissCount)

        // 泛型重载 dismissible = false 时系统返回与外部点击都不能触发 onDismissRequest。
        compose.runOnIdle {
            dismissible = false
        }
        compose.waitForIdle()
        compose.runOnIdle {
            val nonDismissibleDialog = ShadowDialog.getLatestDialog() as ComponentDialog
            nonDismissibleDialog.onBackPressedDispatcher.onBackPressed()
            dispatchOutsideTouch(nonDismissibleDialog)
        }
        compose.waitForIdle()
        assertEquals(2, dismissCount)
        compose.onNodeWithText("进度").assertIsDisplayed()
        compose.onNodeWithText("加载中").assertIsDisplayed()

        // 覆盖标准 show = true 重载：dismissible = false 同样阻止系统返回与外部点击触发关闭回调。
        compose.runOnIdle {
            data = null
            useGeneric = false
        }
        compose.waitForIdle()
        compose.onNodeWithText("标准不可关闭弹窗").assertIsDisplayed()
        compose.runOnIdle {
            val standardDialog = ShadowDialog.getLatestDialog() as ComponentDialog
            standardDialog.onBackPressedDispatcher.onBackPressed()
            dispatchOutsideTouch(standardDialog)
        }
        compose.waitForIdle()
        assertEquals(2, dismissCount)
        compose.onNodeWithText("标准不可关闭弹窗").assertIsDisplayed()
    }

    @Test
    fun mochiOverlayContentModifierRespectsDismissibleForSemanticsAndEscape() {
        var dismissible by mutableStateOf(false)
        var dismissed by mutableIntStateOf(0)
        setContentWithEngine("mochi") {
            Box(
                modifier = Modifier
                    .size(120.dp)
                    .testTag("overlay")
                    .then(
                        mochiOverlayContentModifier(
                            onDismiss = { dismissed++ },
                            title = "同步中",
                            dismissible = dismissible,
                        )
                    )
            )
        }

        val overlay = compose.onNodeWithTag("overlay")
        overlay.assert(SemanticsMatcher.keyNotDefined(SemanticsActions.Dismiss))
        overlay.performSemanticsAction(SemanticsActions.RequestFocus) { it() }
            .assertIsFocused()
            .performKeyInput { pressKey(Key.Escape) }
        compose.runOnIdle {
            assertEquals(0, dismissed)
            dismissible = true
        }

        overlay.assert(SemanticsMatcher.keyIsDefined(SemanticsActions.Dismiss))
            .performSemanticsAction(SemanticsActions.Dismiss) { it() }
        compose.runOnIdle { assertEquals(1, dismissed) }

        overlay.performSemanticsAction(SemanticsActions.RequestFocus) { it() }
            .assertIsFocused()
            .performKeyInput { pressKey(Key.Escape) }
        compose.runOnIdle { assertEquals(2, dismissed) }
    }

    @Test
    fun mochiAlertDialogKeepsButtonsOutsideLongTextAndHonorsDismissible() {
        var dismissible by mutableStateOf(false)
        var fixedHeight by mutableStateOf(false)
        var dismissed by mutableIntStateOf(0)
        val longText = List(40) { "第 $it 行长提示文本，用于验证操作按钮不会被正文挤出视口" }
            .joinToString("\n")
        setContentWithEngine("mochi") {
            AppAlertDialog(
                show = true,
                onDismissRequest = { dismissed++ },
                title = "Mochi 弹窗",
                text = longText,
                content = {
                    if (fixedHeight) {
                        LazyColumn(Modifier.fillMaxSize().testTag("mochi_inner_lazy")) {
                            items(5) { idx ->
                                Box(Modifier.fillMaxWidth().height(40.dp).testTag("mochi_lazy_$idx"))
                            }
                        }
                    } else {
                        Box(Modifier.fillMaxWidth().height(120.dp).testTag("mochi_inner_content"))
                    }
                },
                contentMaxHeight = 160.dp,
                fixedContentHeight = fixedHeight,
                dismissible = dismissible,
                confirmText = "确认操作",
                onConfirm = {},
            )
        }

        compose.onNodeWithText("确认操作").assertIsDisplayed()
        val innerHeight = compose.onNodeWithTag("mochi_inner_content")
            .getUnclippedBoundsInRoot()
            .height
        assertTrue(
            "Expected inner content height <= 160.dp, got $innerHeight",
            innerHeight <= 160.dp,
        )
        compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.Dismiss))
            .fetchSemanticsNodes()
            .let { assertEquals(0, it.size) }

        // 切换到 fixedContentHeight = true + LazyColumn，验证外层正文滚动与定高 LazyColumn 共存不崩且按钮仍可见。
        compose.runOnIdle { fixedHeight = true }
        compose.waitForIdle()
        compose.onNodeWithTag("mochi_inner_lazy").assertHeightIsEqualTo(160.dp)
        compose.onNodeWithText("确认操作").assertIsDisplayed()

        compose.runOnIdle { dismissible = true }
        compose.waitForIdle()
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.Dismiss))
            .performSemanticsAction(SemanticsActions.Dismiss) { it() }
        compose.runOnIdle { assertEquals(1, dismissed) }
    }

    @Test
    fun couiAlertDialogBoundedHeightScrollsWithoutCrashAndSupportsFixedHeight() {
        var fixedHeight by mutableStateOf(false)
        setContentWithEngine("coui") {
            AppAlertDialog(
                show = true,
                onDismissRequest = {},
                title = "COUI 弹窗",
                content = {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .height(400.dp)
                            .testTag("coui_body_child")
                    )
                },
                contentMaxHeight = 160.dp,
                fixedContentHeight = fixedHeight,
                confirmText = "确定",
                onConfirm = {},
            )
        }

        compose.onNodeWithText("COUI 弹窗").assertIsDisplayed()
        compose.onNodeWithTag("coui_body_child").assertExists()
        val boundedScrollHeights = compose.onAllNodes(hasScrollAction())
            .fetchSemanticsNodes()
            .map { node ->
                val bounds = node.boundsInRoot
                with(compose.density) { (bounds.bottom - bounds.top).toDp() }
            }
        assertTrue(
            "Expected at least one bounded scrollable viewport <= 160.dp in Coui unfixed mode, got $boundedScrollHeights",
            boundedScrollHeights.any { it <= 160.dp },
        )

        compose.runOnIdle { fixedHeight = true }
        compose.waitForIdle()
        compose.onNodeWithTag("coui_body_child").assertHeightIsEqualTo(160.dp)
    }

    @Test
    fun miuixAlertDialogDismissibleFalseBlocksDismissCallback() {
        var dismissible by mutableStateOf(true)
        var dismissCount by mutableIntStateOf(0)
        RuntimeEnvironment.getApplication().injectAsAppCtx()
        compose.setContent {
            CompositionLocalProvider(LocalInspectionMode provides true) {
                AppTheme(
                    AppUiConfiguration(appShell = AppShellSettings(composeEngine = "miuix")),
                    applyBackground = false,
                ) {
                    val colors = LocalLegadoThemeColors.current.copy(
                        composeEngine = ThemeResolver.resolveComposeEngine("miuix"),
                    )
                    CompositionLocalProvider(LocalLegadoThemeColors provides colors) {
                        MiuixThemeWrapper(colors, null, applyBackground = false) {
                            AppAlertDialog(
                                show = true,
                                onDismissRequest = { dismissCount++ },
                                title = "Miuix 弹窗",
                                text = "进行中请勿关闭",
                                dismissible = dismissible,
                            )
                        }
                    }
                }
            }
        }

        val miuixDismissScrim = SemanticsMatcher("Miuix scrim Dismiss action") {
            it.config.getOrNull(SemanticsActions.OnClick)?.label == "Dismiss"
        }

        compose.onNodeWithText("Miuix 弹窗").assertIsDisplayed()
        compose.onNodeWithText("进行中请勿关闭").assertIsDisplayed()

        // 正向对照：dismissible = true 时点击遮罩 Dismiss 语义应触发 onDismissRequest。
        compose.onNode(miuixDismissScrim).performClick()
        compose.waitForIdle()
        assertEquals(1, dismissCount)

        // 切换为 dismissible = false：遮罩点击与系统返回均不再触发 onDismissRequest。
        compose.runOnIdle { dismissible = false }
        compose.waitForIdle()
        compose.onNode(miuixDismissScrim).performClick()
        compose.waitForIdle()
        assertEquals(1, dismissCount)

        val dialog = ShadowDialog.getLatestDialog() as? ComponentDialog
        assertNotNull(dialog)
        compose.runOnIdle {
            dialog!!.onBackPressedDispatcher.onBackPressed()
        }
        compose.waitForIdle()
        assertEquals(1, dismissCount)
    }

    private fun dispatchOutsideTouch(dialog: Dialog) {
        val now = SystemClock.uptimeMillis()
        val down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, -20f, -20f, 0)
        val up = MotionEvent.obtain(now, now + 10L, MotionEvent.ACTION_UP, -20f, -20f, 0)
        try {
            dialog.onTouchEvent(down)
            dialog.onTouchEvent(up)
        } finally {
            down.recycle()
            up.recycle()
        }
    }
}
