package io.legado.app.feature.settings.search

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.SavedStateHandle
import io.legado.app.R
import io.legado.app.domain.model.settings.AppShellSettings
import io.legado.app.domain.model.settings.AppUiConfiguration
import io.legado.app.domain.model.settings.NavigationAnimationStyle
import io.legado.app.domain.model.settings.TextAnimationLevel
import io.legado.app.feature.settings.reading.ReadSetting
import io.legado.app.ui.config.otherConfig.OtherConfigIntent
import io.legado.app.ui.config.otherConfig.OtherConfigScreen
import io.legado.app.ui.config.otherConfig.OtherConfigUiState
import io.legado.app.ui.config.themeConfig.ThemeConfigScreen
import io.legado.app.ui.config.themeConfig.ThemeConfigIntent
import io.legado.app.ui.config.themeConfig.ThemeConfigSheet
import io.legado.app.ui.config.themeConfig.ThemeConfigUiState
import io.legado.app.ui.main.MainDestination
import io.legado.app.ui.theme.AppTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode
import splitties.init.injectAsAppCtx

@Suppress("DEPRECATION") // StateRestorationTester uses the JUnit4 ComposeContentTestRule.
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35], qualifiers = "zh-rCN-w400dp-h800dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
class ExtendedSettingsSearchTest {
    @get:Rule val compose = createComposeRule()

    private fun checkCatalog() {
        val app = RuntimeEnvironment.getApplication().also { it.injectAsAppCtx() }
        val vm = SettingsSearchViewModel(SavedStateHandle())
        compose.setContent { AppTheme(AppUiConfiguration()) { SettingsSearchRouteScreen({}, {}, vm) } }
        val fixed = SettingsSearchCatalog.categories + SettingsSearchCatalog.items
        compose.runOnIdle {
            assertEquals(fixed.size, fixed.map { it.id }.toSet().size)
            assertEquals(SettingsSearchPage.entries.toSet(), SettingsSearchCatalog.categories.map { it.page }.toSet())
            for (item in fixed) {
                vm.onIntent(SettingsSearchIntent.QueryChanged(app.getString(item.titleRes)))
                assertTrue("Missing result: ${item.id}", vm.uiState.value.results.any { it.id == item.id })
                val visited = mutableSetOf<String>()
                var parent: SettingsSearchItem? = item
                while (parent != null) {
                    assertTrue("Cyclic prerequisite: ${item.id}", visited.add(parent.id))
                    parent = parent.parentId?.let { assertNotNull(SettingsSearchCatalog.find(it)); SettingsSearchCatalog.find(it) }
                }
            }
            for (item in ReadSetting.entries) {
                vm.onIntent(SettingsSearchIntent.QueryChanged(app.getString(item.titleRes)))
                assertTrue(vm.uiState.value.results.any { it.id == item.id })
            }
            assertNull(SettingsSearchCatalog.find("ai.ai_new_skill"))
        }
    }

    @Test fun `Chinese search covers every category and fixed item`() = checkCatalog()
    @Test @Config(qualifiers = "en-w400dp-h800dp")
    fun `English search covers every category and fixed item`() = checkCatalog()

    @Test
    fun `e-ink mode is reachable and can be toggled in Appearance`() {
        val app = RuntimeEnvironment.getApplication().also { it.injectAsAppCtx() }
        val target = requireNotNull(SettingsSearchCatalog.find("theme.eink_global_mode"))
        assertEquals(SettingsSearchPage.Theme, target.page)
        assertNull(SettingsSearchCatalog.find("my.eink_global_mode"))
        var shell by mutableStateOf(AppShellSettings(composeEngine = "material"))
        compose.setContent {
            AppTheme(AppUiConfiguration(appShell = shell)) {
                SettingsSearchTargetScope(target) {
                    ThemeConfigScreen(
                        ThemeConfigUiState(appShell = shell),
                        { intent ->
                            if (intent is ThemeConfigIntent.SetEInkGlobalMode) {
                                shell = shell.copy(eInkGlobalMode = intent.enabled)
                            }
                        },
                        {}, {}, {},
                    )
                }
            }
        }
        val row = hasAnyAncestor(hasTestTag("setting:theme.eink_global_mode"))
        val toggle = compose.onNode(
            hasText(app.getString(R.string.eink_global_mode_title)) and isToggleable() and row,
        )
        toggle.assertIsDisplayed().assertIsOff().performClick()
        toggle.assertIsOn().performClick()
        toggle.assertIsOff()
    }

    @Test
    fun `Mochi search omits the separate progressive blur setting`() {
        val app = RuntimeEnvironment.getApplication().also { it.injectAsAppCtx() }
        val vm = SettingsSearchViewModel(SavedStateHandle())
        compose.setContent {
            AppTheme(AppUiConfiguration(appShell = AppShellSettings(composeEngine = "mochi"))) {
                SettingsSearchRouteScreen({}, {}, vm)
            }
        }
        compose.runOnIdle {
            vm.onIntent(SettingsSearchIntent.QueryChanged(app.getString(R.string.is_blur_progressive_enable)))
            assertFalse(vm.uiState.value.results.any { it.id == "theme.is_blur_progressive_enable" })
            vm.onIntent(SettingsSearchIntent.QueryChanged(app.getString(R.string.is_blur_enable)))
            assertTrue(vm.uiState.value.results.any {
                it.id == "theme.is_blur_enable" && it.title == app.getString(R.string.theme_top_bar_background_blur)
            })
        }
    }

    @Test
    fun `text animation level can be selected and previewed in Material`() =
        selectTextAnimation("material")

    @Test
    fun `text animation level can be selected and previewed in Mochi`() =
        selectTextAnimation("mochi")

    private fun selectTextAnimation(engine: String) {
        val app = RuntimeEnvironment.getApplication().also { it.injectAsAppCtx() }
        val target = requireNotNull(SettingsSearchCatalog.find("theme.text_animation_level"))
        var shell by mutableStateOf(AppShellSettings(composeEngine = engine))
        compose.setContent {
            AppTheme(AppUiConfiguration(appShell = shell)) {
                SettingsSearchTargetScope(target) {
                    ThemeConfigScreen(
                        ThemeConfigUiState(appShell = shell),
                        { intent ->
                            if (intent is ThemeConfigIntent.SetTextAnimationLevel) {
                                shell = shell.copy(textAnimationLevel = intent.level)
                            }
                        },
                        {}, {}, {},
                    )
                }
            }
        }
        val row = hasAnyAncestor(hasTestTag("setting:theme.text_animation_level"))
        compose.onNode(hasText(app.getString(R.string.text_animation_level)) and hasClickAction() and row)
            .performTouchInput { click() }
        compose.onNodeWithText(app.getString(R.string.text_animation_strong)).assertIsDisplayed().performClick()
        compose.runOnIdle {
            assertEquals(TextAnimationLevel.Strong, shell.textAnimationLevel)
            assertEquals(engine, shell.composeEngine)
        }
    }

    @Test
    fun `navigation animation dropdown selects Miuix in the Material theme`() =
        selectNavigationAnimation("material")

    @Test
    fun `navigation animation dropdown opens and selects in the Mochi theme`() =
        selectNavigationAnimation("mochi")

    private fun selectNavigationAnimation(engine: String) {
        val app = RuntimeEnvironment.getApplication().also { it.injectAsAppCtx() }
        val target = requireNotNull(SettingsSearchCatalog.find("theme.navigation_animation"))
        var shell by mutableStateOf(AppShellSettings(composeEngine = engine))
        compose.setContent {
            AppTheme(AppUiConfiguration(appShell = shell)) {
                SettingsSearchTargetScope(target) {
                    ThemeConfigScreen(
                        ThemeConfigUiState(appShell = shell),
                        { intent ->
                            if (intent is ThemeConfigIntent.SetNavigationAnimationStyle) {
                                shell = shell.copy(navigationAnimationStyle = intent.style)
                            }
                        },
                        {}, {}, {},
                    )
                }
            }
        }
        val row = hasAnyAncestor(hasTestTag("setting:theme.navigation_animation"))
        compose.onNode(hasText(app.getString(R.string.navigation_animation)) and hasClickAction() and row)
            .performTouchInput { click() }
        val themeStyleRow = hasAnyAncestor(hasTestTag("setting:theme.compose_engine"))
        compose.onNodeWithText("AOSP").assertDoesNotExist()
        compose.onNodeWithText(app.getString(R.string.navigation_animation_scale)).assertIsDisplayed()
        compose.onNode(hasText("Miuix") and hasClickAction() and !themeStyleRow)
            .assertIsDisplayed()
            .performTouchInput { click() }
        compose.runOnIdle {
            assertEquals(NavigationAnimationStyle.Miuix, shell.navigationAnimationStyle)
            assertEquals(engine, shell.composeEngine)
        }
    }

    @Test
    fun `dragging a navigation item reorders it within the Material navigation order sheet`() =
        verifyNavigationReorder("material")

    @Test
    fun `dragging a navigation item reorders it within the Miuix navigation order sheet`() =
        verifyNavigationReorder("miuix")

    private fun verifyNavigationReorder(engine: String) {
        val app = RuntimeEnvironment.getApplication().also { it.injectAsAppCtx() }
        val target = requireNotNull(SettingsSearchCatalog.find("theme.main_navigation_settings"))
        var shell by mutableStateOf(AppShellSettings(composeEngine = engine, showHome = false))
        var sheet by mutableStateOf<ThemeConfigSheet?>(null)
        val events = mutableListOf<ThemeConfigIntent>()
        compose.setContent {
            AppTheme(AppUiConfiguration(appShell = shell)) {
                SettingsSearchTargetScope(target) {
                    ThemeConfigScreen(
                        ThemeConfigUiState(appShell = shell, activeSheet = sheet),
                        { intent ->
                            events += intent
                            when (intent) {
                                is ThemeConfigIntent.ShowSheet -> sheet = intent.sheet
                                ThemeConfigIntent.DismissSheet -> sheet = null
                                is ThemeConfigIntent.SetMainNavigationOrder ->
                                    shell = shell.copy(mainNavigationOrder = intent.routes)
                                is ThemeConfigIntent.SetMainDestinationVisible -> {
                                    assertEquals(MainDestination.Home.route, intent.route)
                                    shell = shell.copy(showHome = intent.visible)
                                }
                                else -> Unit
                            }
                        },
                        {}, {}, {},
                    )
                }
            }
        }
        val entry = hasAnyAncestor(hasTestTag("setting:theme.main_navigation_settings"))
        val homeTitle = app.getString(MainDestination.Home.labelId)
        val bookshelfTitle = app.getString(MainDestination.Bookshelf.labelId)
        val homeSwitch = compose.onNodeWithContentDescription(
            app.getString(R.string.theme_navigation_item_visibility, homeTitle),
        )
        homeSwitch.assertDoesNotExist()
        compose.onNode(hasClickAction() and entry).performClick()
        homeSwitch.assertIsOff()
        for (destination in listOf(MainDestination.Bookshelf, MainDestination.My)) {
            val title = app.getString(destination.labelId)
            compose.onNodeWithContentDescription(app.getString(R.string.theme_navigation_item_visibility, title))
                .assertIsOn()
                .assertIsNotEnabled()
        }
        val homeRow = compose.onNodeWithContentDescription(app.getString(R.string.a11y_reorder_named, homeTitle))
        val bookshelfRow = compose.onNodeWithContentDescription(app.getString(R.string.a11y_reorder_named, bookshelfTitle))
        MainDestination.mainDestinations.forEach { destination ->
            val title = app.getString(destination.labelId)
            compose.onNodeWithContentDescription(app.getString(R.string.a11y_reorder_named, title))
                .assertIsDisplayed()
                .assert(!hasClickAction())
        }
        compose.runOnIdle { assertEquals(listOf(ThemeConfigIntent.ShowSheet(ThemeConfigSheet.NavigationOrder)), events) }
        val distance = bookshelfRow.fetchSemanticsNode().boundsInRoot.center.y -
            homeRow.fetchSemanticsNode().boundsInRoot.center.y
        homeRow.performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(650)
        homeRow.performTouchInput { moveBy(Offset(0f, distance)) }
        compose.mainClock.advanceTimeBy(100)
        homeRow.performTouchInput { up() }

        compose.runOnIdle {
            assertEquals("bookshelf,home,explore,rss,my", shell.mainNavigationOrder)
            assertTrue(events.drop(1).all { it is ThemeConfigIntent.SetMainNavigationOrder })
            assertFalse(shell.showHome)
        }
        bookshelfRow.assert(
            SemanticsMatcher.expectValue(
                SemanticsProperties.StateDescription,
                app.getString(R.string.a11y_reorder_position, 1, MainDestination.mainDestinations.size),
            ),
        )

        homeSwitch.performTouchInput { click() }
        homeSwitch.assertIsOn()
        compose.runOnIdle {
            assertEquals("bookshelf,home,explore,rss,my", shell.mainNavigationOrder)
            assertEquals(listOf(ThemeConfigIntent.SetMainDestinationVisible(MainDestination.Home.route, true)),
                events.filterIsInstance<ThemeConfigIntent.SetMainDestinationVisible>())
        }

        val moveDown = bookshelfRow.fetchSemanticsNode().config[SemanticsActions.CustomActions]
            .single { it.label == app.getString(R.string.a11y_move_down) }
        compose.runOnIdle {
            assertTrue(moveDown.action())
            assertEquals(AppShellSettings().mainNavigationOrder, shell.mainNavigationOrder)
        }
    }

    private fun assertThemeUnchanged(events: List<ThemeConfigIntent>, shell: AppShellSettings = AppShellSettings()) {
        for (event in events) when (event) {
            ThemeConfigIntent.DismissSheet -> Unit
            is ThemeConfigIntent.SetMainNavigationOrder -> assertEquals(shell.mainNavigationOrder, event.routes)
            else -> fail("Unexpected setting mutation: $event")
        }
    }

    private fun searchAndReturn(engine: String) {
        val app = RuntimeEnvironment.getApplication().also { it.injectAsAppCtx() }
        val vm = SettingsSearchViewModel(SavedStateHandle())
        val shell = AppShellSettings(composeEngine = engine)
        val themeEvents = mutableListOf<ThemeConfigIntent>()
        val otherEvents = mutableListOf<OtherConfigIntent>()
        val restore = StateRestorationTester(compose)
        restore.setContent {
            AppTheme(AppUiConfiguration(appShell = shell)) {
                var target by rememberSaveable { mutableStateOf<String?>(null) }
                val holder = rememberSaveableStateHolder()
                holder.SaveableStateProvider(target ?: "search") {
                    val item = target?.let(SettingsSearchCatalog::find)
                    if (item == null) SettingsSearchRouteScreen({}, { target = it }, vm)
                    else SettingsSearchTargetScope(item) {
                        when (item.page) {
                            SettingsSearchPage.Theme -> ThemeConfigScreen(
                                ThemeConfigUiState(appShell = shell), themeEvents::add, { target = null }, {}, {},
                            )
                            SettingsSearchPage.Other -> OtherConfigScreen(
                                OtherConfigUiState(), otherEvents::add, { target = null },
                            )
                            else -> error("Unexpected destination: ${item.page}")
                        }
                    }
                }
            }
        }
        for ((res, id) in listOf(
            R.string.font_setting to "theme.font_setting",
            R.string.theme_pack to "theme.theme_pack",
            R.string.change_icon to "theme.change_icon",
            R.string.language to "other.language",
            R.string.clear_webview_data to "other.clear_webview_data",
        )) {
            val title = app.getString(res)
            compose.onNode(hasSetTextAction()).performTextReplacement(title)
            compose.onNode(hasText(title) and hasClickAction() and
                hasAnyAncestor(hasTestTag("settings-search-result:$id"))).performClick()
            compose.onNodeWithTag("setting:$id").assertIsDisplayed()
            assertThemeUnchanged(themeEvents, shell)
            assertTrue(otherEvents.isEmpty())
            restore.emulateSavedInstanceStateRestore()
            compose.onNodeWithTag("setting:$id").assertIsDisplayed()
            compose.onNodeWithContentDescription(app.getString(R.string.back)).performClick()
            compose.onNode(hasSetTextAction()).assertTextContains(title)
        }
    }

    @Test fun `appearance font and advanced language locate and return in Material`() = searchAndReturn("material")
    @Test fun `appearance font and advanced language locate and return in Miuix`() = searchAndReturn("miuix")
    @Test @Config(qualifiers = "zh-rCN-w1000dp-h700dp")
    fun `appearance and advanced remain reachable in an expanded window`() = searchAndReturn("material")

    @Test fun `hidden appearance divider option locates its visible prerequisite without a mutation`() {
        val app = RuntimeEnvironment.getApplication().also { it.injectAsAppCtx() }
        val item = SettingsSearchCatalog.find("theme.theme_config_divider_width")!!
        val themeEvents = mutableListOf<ThemeConfigIntent>()
        compose.setContent {
            AppTheme(AppUiConfiguration()) {
                SettingsSearchTargetScope(item) {
                    ThemeConfigScreen(ThemeConfigUiState(), themeEvents::add, {}, {}, {})
                }
            }
        }
        compose.onNodeWithTag("setting:theme.show_divider_line").assertIsDisplayed()
        compose.onNodeWithText(app.getString(R.string.settings_search_prerequisite,
            app.getString(item.titleRes), app.getString(R.string.show_divider_line))).assertIsDisplayed()
        assertThemeUnchanged(themeEvents)
    }
}
