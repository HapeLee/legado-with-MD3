package io.legado.app.ui.config.backupConfig

import android.app.Application
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import io.legado.app.R
import io.legado.app.domain.model.settings.AppShellSettings
import io.legado.app.domain.model.settings.AppUiConfiguration
import io.legado.app.domain.model.settings.BackupSettings
import io.legado.app.ui.theme.AppTheme
import io.legado.app.ui.widget.components.settingItem.InputSettingItem
import io.legado.app.ui.widget.components.topbar.GlassTopAppBarDefaults
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import splitties.init.injectAsAppCtx

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35], qualifiers = "w320dp-h640dp")
class BackupLimitInputTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun ordinaryInputStillAcceptsMultipleLines() {
        val app = RuntimeEnvironment.getApplication().apply { injectAsAppCtx() }
        var confirmed = ""
        compose.setContent {
            AppTheme(
                AppUiConfiguration(appShell = AppShellSettings(composeEngine = "material")),
                darkTheme = false, applyBackground = false,
            ) {
                InputSettingItem(title = "Notes", value = "") { confirmed = it }
            }
        }
        compose.onNodeWithText("Notes").performClick()
        compose.onNode(hasSetTextAction()).performTextReplacement("a\nb")
        compose.onNodeWithText(app.getString(R.string.confirm)).performClick()
        compose.runOnIdle { assertEquals("a\nb", confirmed) }
    }

    @Test
    fun materialLimitEntry() = checkLimitEntry("material", dark = false)

    @Test
    fun miuixLimitEntry() = checkLimitEntry("miuix", dark = true)

    @OptIn(ExperimentalMaterial3Api::class)
    private fun checkLimitEntry(engine: String, dark: Boolean) {
        val app = RuntimeEnvironment.getApplication().apply { injectAsAppCtx() }
        val limit = mutableIntStateOf(0)
        val changes = mutableListOf<Int>()
        compose.setContent {
            AppTheme(
                AppUiConfiguration(appShell = AppShellSettings(composeEngine = engine)),
                darkTheme = dark,
                applyBackground = false,
            ) {
                BackupConfigScreen(
                    state = BackupConfigUiState(settings = BackupSettings(webDavBackupLimit = limit.intValue)),
                    listState = rememberLazyListState(),
                    scrollBehavior = GlassTopAppBarDefaults.defaultScrollBehavior(),
                    snackbarHostState = remember { SnackbarHostState() },
                    onBackClick = {},
                    onIntent = { intent ->
                        val value = (intent as BackupConfigIntent.SetWebDavBackupLimit).value
                        changes.add(value)
                        limit.intValue = value
                    },
                )
            }
        }
        val row = compose.onNodeWithText(app.getString(R.string.webdav_backup_limit))
        val unlimited = compose.onNodeWithText(app.getString(R.string.webdav_backup_limit_unlimited))
        unlimited.performScrollTo().assertIsDisplayed()
        row.assertHasClickAction().performClick()
        row.assert(SemanticsMatcher.expectValue(
            SemanticsProperties.StateDescription, app.getString(R.string.a11y_expanded)
        ))
        val field = compose.onNode(hasSetTextAction())
        field.performScrollTo().performClick()
        field.performTextReplacement("37")
        field.performTextReplacement("3x")
        field.performTextReplacement("-2")
        field.performTextReplacement("2147483648")
        field.performImeAction()
        compose.runOnIdle { assertEquals(listOf(37), changes) }
        row.assert(SemanticsMatcher.expectValue(
            SemanticsProperties.StateDescription, app.getString(R.string.a11y_collapsed)
        ))
        row.performScrollTo().performClick()
        field.performScrollTo().performClick()
        assertEquals("37", field.fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
        field.performTextReplacement("")
        compose.onNodeWithText(app.getString(R.string.confirm)).performScrollTo().performClick()
        compose.runOnIdle { assertEquals(listOf(37, 0), changes) }
        unlimited.performScrollTo().assertIsDisplayed()
    }
}
