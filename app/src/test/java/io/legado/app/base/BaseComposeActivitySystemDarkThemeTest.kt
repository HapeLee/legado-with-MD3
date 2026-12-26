package io.legado.app.base

import android.app.Application
import android.app.UiModeManager
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.os.Looper
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.runtime.Composable
import androidx.core.view.WindowCompat
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import io.legado.app.R
import io.legado.app.constant.PreferKey
import io.legado.app.data.repository.AppUiConfigurationRepository
import io.legado.app.domain.gateway.AppLocaleGateway
import io.legado.app.domain.gateway.AppShellSettingsGateway
import io.legado.app.domain.gateway.AppUiConfigurationGateway
import io.legado.app.domain.gateway.ThemeSettingsGateway
import io.legado.app.domain.model.settings.AppShellSettings
import io.legado.app.domain.model.settings.AppUiConfiguration
import io.legado.app.domain.model.settings.ThemeSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import splitties.init.injectAsAppCtx

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [26, 33, 35])
class BaseComposeActivitySystemDarkThemeTest {

    private lateinit var application: Application
    private lateinit var testScope: CoroutineScope
    private lateinit var preferencesFlow: MutableStateFlow<Preferences>

    @Before
    fun setUp() {
        application = RuntimeEnvironment.getApplication()
        application.injectAsAppCtx()
        registerTestActivityInfo()
        AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM)
        setSystemNightMode(isNight = false)
        testScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        preferencesFlow = MutableStateFlow(mutablePreferencesOf())
    }

    @After
    fun tearDown() {
        AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM)
        setSystemNightMode(isNight = false)
        stopKoin()
        testScope.cancel()
    }

    @Test
    fun `onStart refreshes stale system dark theme after background switch without onConfigurationChanged`() {
        val repository = startKoinWithRealRepository(initialSystemDarkTheme = false)
        val controller = buildTestActivity()
        val activity = controller.create().start().resume().get()
        shadowOf(Looper.getMainLooper()).idle()

        val insetsController =
            WindowCompat.getInsetsController(activity.window, activity.window.decorView)
        assertFalse(activity.currentAppDarkTheme())
        assertTrue(insetsController.isAppearanceLightStatusBars)
        assertTrue(insetsController.isAppearanceLightNavigationBars)

        // 先发生一次与深浅色无关的配置变化（如旋转/字号变化），写入 latestSystemDarkTheme = false。
        activity.onConfigurationChanged(Configuration(application.resources.configuration))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, activity.configurationChangedCount)
        assertFalse(activity.currentAppDarkTheme())
        assertTrue(insetsController.isAppearanceLightStatusBars)

        // 退回后台期间系统切为深色，且未回调 Activity.onConfigurationChanged。
        controller.pause().stop()
        setSystemNightMode(isNight = true, activity = activity)

        // 回到前台：屏蔽 AppCompatDelegate.onStart() 合成的 onConfigurationChanged，严格验证 onStart() 自身校准路径。
        activity.deliverOnConfigurationChangedToBase = false
        controller.start().resume()
        activity.deliverOnConfigurationChangedToBase = true
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(activity.isDestroyed)
        assertEquals(1, activity.configurationChangedCount)
        assertTrue(repository.currentConfiguration.isSystemDarkTheme)
        assertTrue(activity.currentAppDarkTheme())
        assertFalse(insetsController.isAppearanceLightStatusBars)
        assertFalse(insetsController.isAppearanceLightNavigationBars)

        // 再次退回后台切回浅色，同样不经 onConfigurationChanged，验证双向校准均不残留旧值。
        controller.pause().stop()
        setSystemNightMode(isNight = false, activity = activity)

        activity.deliverOnConfigurationChangedToBase = false
        controller.start().resume()
        activity.deliverOnConfigurationChangedToBase = true
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(activity.isDestroyed)
        assertEquals(1, activity.configurationChangedCount)
        assertFalse(repository.currentConfiguration.isSystemDarkTheme)
        assertFalse(activity.currentAppDarkTheme())
        assertTrue(insetsController.isAppearanceLightStatusBars)
        assertTrue(insetsController.isAppearanceLightNavigationBars)

        controller.pause().stop().destroy()
    }

    @Test
    fun `onStart updates system bars even when Application already synced gateway in background`() {
        val repository = startKoinWithRealRepository(initialSystemDarkTheme = false)
        val controller = buildTestActivity()
        val activity = controller.create().start().resume().get()
        shadowOf(Looper.getMainLooper()).idle()

        val insetsController =
            WindowCompat.getInsetsController(activity.window, activity.window.decorView)
        activity.onConfigurationChanged(Configuration(application.resources.configuration))
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(insetsController.isAppearanceLightStatusBars)

        // 模拟后台朗读期间 App.onConfigurationChanged 先行同步网关，随后 Activity 回到前台。
        controller.pause().stop()
        setSystemNightMode(isNight = true, activity = activity)
        repository.synchronizeSystemDarkTheme(true)

        activity.deliverOnConfigurationChangedToBase = false
        controller.start().resume()
        activity.deliverOnConfigurationChangedToBase = true
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(activity.isDestroyed)
        assertEquals(1, activity.configurationChangedCount)
        assertTrue(activity.currentAppDarkTheme())
        assertFalse(insetsController.isAppearanceLightStatusBars)
        assertFalse(insetsController.isAppearanceLightNavigationBars)

        controller.pause().stop().destroy()
    }

    @Test
    fun `onStart calibration keeps fixed themeMode override intact`() {
        AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_NO)
        preferencesFlow.value = mutablePreferencesOf(
            stringPreferencesKey(PreferKey.themeMode) to "1",
        )
        val repository = startKoinWithRealRepository(initialSystemDarkTheme = false)
        val controller = buildTestActivity()
        val activity = controller.create().start().resume().get()
        shadowOf(Looper.getMainLooper()).idle()

        val insetsController =
            WindowCompat.getInsetsController(activity.window, activity.window.decorView)
        activity.onConfigurationChanged(Configuration(application.resources.configuration))
        controller.pause().stop()
        // 固定浅色模式下 AppCompat 保持 Activity 浅色配置，仅系统级配置切为深色。
        setSystemNightMode(isNight = true, activity = null)

        controller.start().resume()
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(activity.isDestroyed)
        assertEquals(1, activity.configurationChangedCount)
        assertTrue(repository.currentConfiguration.isSystemDarkTheme)
        assertFalse(activity.currentAppDarkTheme())
        assertTrue(insetsController.isAppearanceLightStatusBars)
        assertTrue(insetsController.isAppearanceLightNavigationBars)

        controller.pause().stop().destroy()
    }

    @Test
    fun `onStart updates latestSystemDarkTheme immediately even with delayed gateway propagation`() {
        val delayedGateway = DelayedAppUiConfigurationGateway(initialSystemDarkTheme = false)
        startKoinWithGateway(delayedGateway)
        val controller = buildTestActivity()
        val activity = controller.create().start().resume().get()
        shadowOf(Looper.getMainLooper()).idle()

        val insetsController =
            WindowCompat.getInsetsController(activity.window, activity.window.decorView)
        activity.onConfigurationChanged(Configuration(application.resources.configuration))
        assertFalse(activity.currentAppDarkTheme())
        assertTrue(insetsController.isAppearanceLightStatusBars)

        controller.pause().stop()
        setSystemNightMode(isNight = true, activity = activity)

        // onStart 执行后即便异步网关尚未发布新配置，isAppDarkTheme 也不应停留在旧值 false。
        activity.deliverOnConfigurationChangedToBase = false
        controller.start().resume()
        activity.deliverOnConfigurationChangedToBase = true
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(activity.isDestroyed)
        assertEquals(1, activity.configurationChangedCount)
        assertTrue(activity.currentAppDarkTheme())

        // 异步网关最终发布新配置后，observeAppUiConfiguration 刷新系统栏应使用深色外壳。
        delayedGateway.flushPendingSystemDarkTheme()
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(activity.currentAppDarkTheme())
        assertFalse(insetsController.isAppearanceLightStatusBars)
        assertFalse(insetsController.isAppearanceLightNavigationBars)

        controller.pause().stop().destroy()
    }

    @Test
    fun `foreground gateway update after prior onConfigurationChanged is not shadowed by stale cache`() {
        val repository = startKoinWithRealRepository(initialSystemDarkTheme = false)
        val controller = buildTestActivity()
        val activity = controller.create().start().resume().get()
        shadowOf(Looper.getMainLooper()).idle()

        val insetsController =
            WindowCompat.getInsetsController(activity.window, activity.window.decorView)
        activity.onConfigurationChanged(Configuration(application.resources.configuration))
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(insetsController.isAppearanceLightStatusBars)

        // 模拟前台下 Application.onConfigurationChanged 早于 Activity.onConfigurationChanged 同步网关。
        setSystemNightMode(isNight = true)
        repository.synchronizeSystemDarkTheme(true)
        shadowOf(Looper.getMainLooper()).idle()

        assertTrue(activity.currentAppDarkTheme())
        assertFalse(insetsController.isAppearanceLightStatusBars)
        assertFalse(insetsController.isAppearanceLightNavigationBars)

        controller.pause().stop().destroy()
    }

    private fun buildTestActivity() =
        Robolectric.buildActivity(TestSystemBarComposeActivity::class.java).also { controller ->
            controller.get().setTheme(R.style.Base_AppTheme)
        }

    private fun startKoinWithRealRepository(initialSystemDarkTheme: Boolean): AppUiConfigurationRepository {
        val localeGateway = FakeAppLocaleGateway()
        val repository = AppUiConfigurationRepository(
            appLocaleGateway = localeGateway,
            preferencesFlow = preferencesFlow,
            processScope = testScope,
            initialSystemDarkTheme = initialSystemDarkTheme,
        )
        startKoinWithGateway(repository, localeGateway)
        return repository
    }

    private fun startKoinWithGateway(
        uiConfigurationGateway: AppUiConfigurationGateway,
        localeGateway: AppLocaleGateway = FakeAppLocaleGateway(),
    ) {
        stopKoin()
        startKoin {
            modules(
                module {
                    single<AppLocaleGateway> { localeGateway }
                    single<AppUiConfigurationGateway> { uiConfigurationGateway }
                    single<ThemeSettingsGateway> {
                        object : ThemeSettingsGateway {
                            override val currentSettings = ThemeSettings()
                            override val settings = flowOf(currentSettings)
                            override suspend fun update(transform: (ThemeSettings) -> ThemeSettings) = Unit
                        }
                    }
                    single<AppShellSettingsGateway> {
                        object : AppShellSettingsGateway {
                            override val currentSettings = AppShellSettings()
                            override val settings = flowOf(currentSettings)
                            override suspend fun update(transform: (AppShellSettings) -> AppShellSettings) = Unit
                        }
                    }
                },
            )
        }
    }

    private fun registerTestActivityInfo() {
        val activityInfo = ActivityInfo().apply {
            packageName = application.packageName
            name = TestSystemBarComposeActivity::class.java.name
            configChanges = ActivityInfo.CONFIG_LOCALE or
                ActivityInfo.CONFIG_LAYOUT_DIRECTION or
                ActivityInfo.CONFIG_UI_MODE or
                ActivityInfo.CONFIG_SCREEN_LAYOUT or
                ActivityInfo.CONFIG_ORIENTATION or
                ActivityInfo.CONFIG_SCREEN_SIZE or
                ActivityInfo.CONFIG_SMALLEST_SCREEN_SIZE
        }
        shadowOf(application.packageManager).addOrUpdateActivity(activityInfo)
    }

    private fun setSystemNightMode(
        isNight: Boolean,
        activity: BaseComposeActivity? = null,
    ) {
        val uiModeManager = application.getSystemService(UiModeManager::class.java)
        uiModeManager.setNightMode(
            if (isNight) UiModeManager.MODE_NIGHT_YES else UiModeManager.MODE_NIGHT_NO,
        )
        val nightBits = if (isNight) {
            Configuration.UI_MODE_NIGHT_YES
        } else {
            Configuration.UI_MODE_NIGHT_NO
        }
        fun updateConfig(config: Configuration) {
            config.uiMode = (config.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or nightBits
        }
        updateConfig(application.resources.configuration)
        activity?.resources?.configuration?.let(::updateConfig)
    }

    private class FakeAppLocaleGateway : AppLocaleGateway {
        private val state = MutableStateFlow("auto")
        override val currentLanguage: String get() = state.value
        override val language: StateFlow<String> = state.asStateFlow()
        override fun setLanguage(language: String) {
            state.value = language
        }
        override fun synchronizeFromPlatform() = Unit
        override fun migrateLegacyLanguage(language: String) = Unit
    }

    private class DelayedAppUiConfigurationGateway(
        initialSystemDarkTheme: Boolean,
    ) : AppUiConfigurationGateway {
        private val state = MutableStateFlow(
            AppUiConfiguration(isSystemDarkTheme = initialSystemDarkTheme),
        )
        private var pendingSystemDarkTheme: Boolean = initialSystemDarkTheme

        override val configuration: StateFlow<AppUiConfiguration> = state.asStateFlow()
        override val currentConfiguration: AppUiConfiguration get() = state.value

        override fun synchronizeSystemDarkTheme(isDarkTheme: Boolean) {
            pendingSystemDarkTheme = isDarkTheme
        }

        fun flushPendingSystemDarkTheme() {
            state.value = state.value.copy(isSystemDarkTheme = pendingSystemDarkTheme)
        }
    }
}

internal class TestSystemBarComposeActivity : BaseComposeActivity(imageBg = false) {
    var deliverOnConfigurationChangedToBase: Boolean = true
    var configurationChangedCount: Int = 0
        private set

    @Composable
    override fun Content() = Unit

    override fun observeLiveBus() = Unit

    override fun onConfigurationChanged(newConfig: Configuration) {
        if (!deliverOnConfigurationChangedToBase) return
        configurationChangedCount += 1
        super.onConfigurationChanged(newConfig)
    }

    fun currentAppDarkTheme(): Boolean = isAppDarkTheme()
}
