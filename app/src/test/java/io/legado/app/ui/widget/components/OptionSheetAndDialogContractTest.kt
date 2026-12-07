package io.legado.app.ui.widget.components

import android.app.Application
import androidx.compose.foundation.layout.Row
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Storage
import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import io.legado.app.domain.model.settings.AppShellSettings
import io.legado.app.domain.model.settings.AppUiConfiguration
import io.legado.app.ui.theme.AppTheme
import io.legado.app.ui.widget.components.alert.AppAlertDialog
import io.legado.app.ui.widget.components.modalBottomSheet.OptionCard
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
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@LooperMode(LooperMode.Mode.PAUSED)
class OptionSheetAndDialogContractTest {
    @get:Rule val compose = createComposeRule()

    private fun setMaterialContent(content: @Composable () -> Unit) {
        RuntimeEnvironment.getApplication().injectAsAppCtx()
        compose.setContent {
            AppTheme(AppUiConfiguration(appShell = AppShellSettings(composeEngine = "material"))) {
                content()
            }
        }
    }

    @Test
    fun optionCardExposesSelectedSemanticsOnlyWhenProvidedAndRendersDescription() {
        var clicked = 0
        setMaterialContent {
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

        compose.onNodeWithText("覆盖恢复").assertIsDisplayed().assertIsSelected()
        compose.onNodeWithText("以备份为准替换冲突项").assertIsDisplayed()
        compose.onNodeWithText("保留本机").assertIsDisplayed().assertIsNotSelected()
        compose.onNodeWithText("普通操作")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Selected))

        compose.onNodeWithText("覆盖恢复").performClick()
        compose.runOnIdle { assertEquals(1, clicked) }
    }

    @Test
    fun optionSheetKeepsCompactDefaultUnlessScrollableOptedIn() {
        val source = sourceOf("io/legado/app/ui/widget/components/modalBottomSheet/OptionSheet.kt")
        assertTrue(source.contains("scrollable: Boolean = false"))
        assertTrue(source.contains("if (scrollable) MochiSheetLayout.HalfScreen else MochiSheetLayout.Compact"))
        assertTrue(source.contains("heightIn(min = if (description != null) 112.dp else 100.dp)"))
    }

    @Test
    fun alertDialogWiresDismissibleAcrossEnginesAndGenericOverload() {
        val source = sourceOf("io/legado/app/ui/widget/components/alert/AppAlertDialog.kt")
        assertTrue(source.contains("dismissOnBackPress = dismissible"))
        assertTrue(source.contains("dismissOnClickOutside = dismissible"))
        assertTrue(source.contains("dismissOnOutsideTap = dismissible"))
        assertTrue(source.contains("dismissOnBack = dismissible"))
        assertTrue(source.contains("dismissible = dismissible,"))
    }

    @Test
    fun alertDialogGenericOverloadRendersWithBoundedHeightAndDismissibleFlag() {
        setMaterialContent {
            AppAlertDialog(
                data = "加载中",
                onDismissRequest = {},
                title = "进度",
                textProvider = { this },
                dismissible = false,
                contentMaxHeight = 240.dp,
            )
        }
        compose.onNodeWithText("进度").assertIsDisplayed()
        compose.onNodeWithText("加载中").assertIsDisplayed()
    }

    private fun sourceOf(path: String): String {
        var directory: File? = File("").absoluteFile
        while (directory != null) {
            val candidate = File(directory, "app/src/main/java/$path")
            if (candidate.isFile) return candidate.readText()
            directory = directory.parentFile
        }
        error("从 ${File("").absolutePath} 向上找不到 $path")
    }
}
