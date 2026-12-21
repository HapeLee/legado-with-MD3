package io.legado.app.ui.config.backupConfig

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.legado.app.R
import io.legado.app.domain.model.RestoreCategoryResult
import io.legado.app.domain.model.RestoreCategoryStatus
import io.legado.app.domain.model.RestoreChangeStats
import io.legado.app.domain.model.RestoreOperationResult
import io.legado.app.domain.model.settings.AppShellSettings
import io.legado.app.domain.model.settings.AppUiConfiguration
import io.legado.app.ui.theme.AppTheme
import kotlinx.collections.immutable.persistentListOf
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import splitties.init.injectAsAppCtx

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35], qualifiers = "w411dp-h915dp")
class RestoreResultScreenSaveableTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `expand all groups survives saveable state restoration without serialization crash`() {
        val app = RuntimeEnvironment.getApplication().apply { injectAsAppCtx() }
        val restorationTester = StateRestorationTester(compose)
        val result = RestoreOperationResult(
            success = true,
            categories = persistentListOf(
                RestoreCategoryResult(
                    categoryId = "bookshelf",
                    status = RestoreCategoryStatus.RESTORED,
                    beforeCount = 1,
                    afterCount = 2,
                    changes = RestoreChangeStats(addedCount = 1),
                ),
                RestoreCategoryResult(
                    categoryId = "bookSource",
                    status = RestoreCategoryStatus.UNCHANGED,
                    beforeCount = 3,
                    afterCount = 3,
                ),
            ),
        )

        restorationTester.setContent {
            AppTheme(AppUiConfiguration(appShell = AppShellSettings(composeEngine = "material"))) {
                RestoreResultScreen(
                    result = result,
                    source = RestoreSource(isWebDav = false),
                    onBackClick = {},
                )
            }
        }

        compose.onNodeWithText(app.getString(R.string.restore_result_expand_all))
            .assertIsDisplayed()
            .performClick()

        // Must not throw IllegalArgumentException for LinkedHashMap$LinkedKeySet.
        restorationTester.emulateSavedInstanceStateRestore()

        compose.onNodeWithText(app.getString(R.string.restore_result_expand_all))
            .assertIsDisplayed()
        compose.onNodeWithText(app.getString(R.string.bookshelf))
            .assertIsDisplayed()
        compose.onNodeWithText(app.getString(R.string.book_source))
            .assertIsDisplayed()
    }
}
