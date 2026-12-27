package io.legado.app.ui.config.themeConfig

import io.legado.app.domain.gateway.AppShellSettingsGateway
import io.legado.app.domain.gateway.CoverSettingsGateway
import io.legado.app.domain.gateway.ReadSettingsGateway
import io.legado.app.domain.gateway.ThemeSettingsGateway
import io.legado.app.domain.model.settings.AppShellSettings
import io.legado.app.domain.model.settings.CoverSettings
import io.legado.app.domain.model.settings.ReadSettings
import io.legado.app.domain.model.settings.ThemeSettings
import io.legado.app.ui.main.MainDestination
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * 导航图标 20 槽位映射、清空，以及日/夜间共用同一文件时引用计数不误删。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ThemeConfigViewModelNavIconTest {

    private val dispatcher = StandardTestDispatcher()
    private lateinit var shellGateway: FakeAppShellSettingsGateway

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        shellGateway = FakeAppShellSettingsGateway()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun model(): ThemeConfigViewModel = ThemeConfigViewModel(
        appShellSettingsGateway = shellGateway,
        coverSettingsGateway = FakeCoverSettingsGateway(),
        readSettingsGateway = FakeReadSettingsGateway(),
        themeSettingsGateway = FakeThemeSettingsGateway(),
    )

    private fun awaitUpdate(
        gateway: FakeAppShellSettingsGateway,
        action: () -> Unit,
    ): AppShellSettings {
        val done = CompletableDeferred<AppShellSettings>()
        gateway.onUpdate = { done.complete(it) }
        action()
        val result = runBlocking { withTimeout(5_000) { done.await() } }
        gateway.onUpdate = null
        return result
    }

    @Test
    fun `二十个槽位按路由与日夜选中态写入对应字段`() {
        val vm = model()
        MainDestination.mainDestinations.forEach { destination ->
            listOf(false, true).forEach { night ->
                listOf(false, true).forEach { selected ->
                    val key = navIconSlotKey(destination.route, selected = selected, night = night)
                    val path = "icon-${destination.route}-$night-$selected"
                    val updated = awaitUpdate(shellGateway) {
                        vm.onIntent(ThemeConfigIntent.SelectNavigationIcon(key, path))
                    }
                    assertEquals(
                        key,
                        path,
                        updated.navIconSlot(destination.route, selected = selected, night = night),
                    )
                }
            }
        }
    }

    @Test
    fun `清空夜间槽位只清空对应字段并删除不再引用的图标文件`() {
        val file = File.createTempFile("nav-icon-night", ".png").apply { writeText("icon") }
        val vm = model()
        val dayKey = navIconSlotKey("home", selected = true, night = false)
        val nightKey = navIconSlotKey("home", selected = true, night = true)
        awaitUpdate(shellGateway) {
            vm.onIntent(ThemeConfigIntent.SelectNavigationIcon(dayKey, "day-icon"))
        }
        awaitUpdate(shellGateway) {
            vm.onIntent(ThemeConfigIntent.SelectNavigationIcon(nightKey, file.absolutePath))
        }

        val cleared = awaitUpdate(shellGateway) {
            vm.onIntent(ThemeConfigIntent.SelectNavigationIcon(nightKey, ""))
        }

        assertEquals("day-icon", cleared.navIconHomeSelected)
        assertEquals("", cleared.navIconHomeNightSelected)
        assertFalse(file.exists())
    }

    @Test
    fun `日夜共用同一文件时清空一个槽位不误删，全部清空后才删除`() {
        val file = File.createTempFile("nav-icon-shared", ".png").apply { writeText("icon") }
        val vm = model()
        val dayKey = navIconSlotKey("home", selected = false, night = false)
        val nightKey = navIconSlotKey("home", selected = false, night = true)
        awaitUpdate(shellGateway) {
            vm.onIntent(ThemeConfigIntent.SelectNavigationIcon(dayKey, file.absolutePath))
        }
        awaitUpdate(shellGateway) {
            vm.onIntent(ThemeConfigIntent.SelectNavigationIcon(nightKey, file.absolutePath))
        }

        val afterDayClear = awaitUpdate(shellGateway) {
            vm.onIntent(ThemeConfigIntent.SelectNavigationIcon(dayKey, ""))
        }
        assertEquals("", afterDayClear.navIconHome)
        assertEquals(file.absolutePath, afterDayClear.navIconHomeNight)
        assertTrue(file.exists())

        val afterNightClear = awaitUpdate(shellGateway) {
            vm.onIntent(ThemeConfigIntent.SelectNavigationIcon(nightKey, ""))
        }
        assertEquals("", afterNightClear.navIconHomeNight)
        assertFalse(file.exists())
    }

    private fun AppShellSettings.navIconSlot(
        route: String,
        selected: Boolean,
        night: Boolean,
    ): String = when (route) {
        "home" -> when {
            night && selected -> navIconHomeNightSelected
            night -> navIconHomeNight
            selected -> navIconHomeSelected
            else -> navIconHome
        }
        "bookshelf" -> when {
            night && selected -> navIconBookshelfNightSelected
            night -> navIconBookshelfNight
            selected -> navIconBookshelfSelected
            else -> navIconBookshelf
        }
        "explore" -> when {
            night && selected -> navIconExploreNightSelected
            night -> navIconExploreNight
            selected -> navIconExploreSelected
            else -> navIconExplore
        }
        "rss" -> when {
            night && selected -> navIconRssNightSelected
            night -> navIconRssNight
            selected -> navIconRssSelected
            else -> navIconRss
        }
        "my" -> when {
            night && selected -> navIconMyNightSelected
            night -> navIconMyNight
            selected -> navIconMySelected
            else -> navIconMy
        }
        else -> error("unknown route: $route")
    }

    private class FakeAppShellSettingsGateway(
        initial: AppShellSettings = AppShellSettings(),
    ) : AppShellSettingsGateway {
        private val state = MutableStateFlow(initial)
        override val currentSettings: AppShellSettings get() = state.value
        override val settings: Flow<AppShellSettings> = state
        var onUpdate: ((AppShellSettings) -> Unit)? = null

        override suspend fun update(transform: (AppShellSettings) -> AppShellSettings) {
            val next = transform(state.value)
            state.value = next
            onUpdate?.invoke(next)
        }
    }

    private class FakeCoverSettingsGateway : CoverSettingsGateway {
        private val state = MutableStateFlow(CoverSettings())
        override val currentSettings: CoverSettings get() = state.value
        override val settings: Flow<CoverSettings> = state

        override suspend fun update(transform: (CoverSettings) -> CoverSettings) {
            state.value = transform(state.value)
        }
    }

    private class FakeReadSettingsGateway : ReadSettingsGateway {
        private val state = MutableStateFlow(ReadSettings())
        override val currentSettings: ReadSettings get() = state.value
        override val settings: Flow<ReadSettings> = state

        override suspend fun update(transform: (ReadSettings) -> ReadSettings) {
            state.value = transform(state.value)
        }
    }

    private class FakeThemeSettingsGateway : ThemeSettingsGateway {
        private val state = MutableStateFlow(ThemeSettings())
        override val currentSettings: ThemeSettings get() = state.value
        override val settings: Flow<ThemeSettings> = state

        override suspend fun update(transform: (ThemeSettings) -> ThemeSettings) {
            state.value = transform(state.value)
        }
    }
}
