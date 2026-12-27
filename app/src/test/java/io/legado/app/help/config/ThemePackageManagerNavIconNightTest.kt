package io.legado.app.help.config

import android.app.Application
import android.net.Uri
import io.legado.app.domain.gateway.CoverAlbumGateway
import io.legado.app.domain.gateway.ThemePackageSettingsGateway
import io.legado.app.domain.model.CoverAlbum
import io.legado.app.domain.model.CoverAlbumImageInput
import io.legado.app.domain.model.CoverAlbumSelection
import io.legado.app.domain.model.settings.ThemeExportData
import io.legado.app.domain.usecase.CoverAlbumUseCase
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import splitties.init.injectAsAppCtx

/**
 * 夜间导航图标资产的主题包导出 → 导入 → 应用 roundtrip：
 * 10 个夜间键在 ASSET_NAV_*、assetSources()、legacyAssetKey、importAssets() 等多处手工维护，
 * 漏改一处这里就能发现。
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class ThemePackageManagerNavIconNightTest {

    private lateinit var application: Application

    @Before
    fun setUp() {
        // importPackage 在 IO 线程里切回 Dispatchers.Main.immediate，而 runBlocking 占住了主线程；
        // 不替换 Main 会互相等待直到 CI 6 小时超时。
        Dispatchers.setMain(UnconfinedTestDispatcher())
        application = RuntimeEnvironment.getApplication()
        application.injectAsAppCtx()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `夜间导航图标导出再导入后二十个槽位都能恢复`() = runBlocking {
        val sourceDir = File(application.cacheDir, "nav-icon-source").apply {
            deleteRecursively()
            mkdirs()
        }
        fun icon(name: String, content: String): String =
            File(sourceDir, "$name.png").apply { writeText(content) }.absolutePath

        val data = ThemeExportData(
            navIconHome = icon("day-home", "day-home"),
            navIconBookshelf = icon("day-bookshelf", "day-bookshelf"),
            navIconExplore = icon("day-explore", "day-explore"),
            navIconRss = icon("day-rss", "day-rss"),
            navIconMy = icon("day-my", "day-my"),
            navIconHomeSelected = icon("day-home-selected", "day-home-selected"),
            navIconBookshelfSelected = icon("day-bookshelf-selected", "day-bookshelf-selected"),
            navIconExploreSelected = icon("day-explore-selected", "day-explore-selected"),
            navIconRssSelected = icon("day-rss-selected", "day-rss-selected"),
            navIconMySelected = icon("day-my-selected", "day-my-selected"),
            navIconHomeNight = icon("night-home", "night-home"),
            navIconBookshelfNight = icon("night-bookshelf", "night-bookshelf"),
            navIconExploreNight = icon("night-explore", "night-explore"),
            navIconRssNight = icon("night-rss", "night-rss"),
            navIconMyNight = icon("night-my", "night-my"),
            navIconHomeNightSelected = icon("night-home-selected", "night-home-selected"),
            navIconBookshelfNightSelected = icon(
                "night-bookshelf-selected",
                "night-bookshelf-selected",
            ),
            navIconExploreNightSelected = icon(
                "night-explore-selected",
                "night-explore-selected",
            ),
            navIconRssNightSelected = icon("night-rss-selected", "night-rss-selected"),
            navIconMyNightSelected = icon("night-my-selected", "night-my-selected"),
        )
        val settingsGateway = RecordingThemeSettingsGateway(ThemeExportData())
        val manager = ThemePackageManager(
            context = application,
            coverAlbumUseCase = CoverAlbumUseCase(EmptyCoverAlbumGateway()),
            themePackageSettingsGateway = settingsGateway,
        )
        val zip = File(application.cacheDir, "nav-night.zip").apply { delete() }

        val exportResult = manager.exportPackage(
            uri = Uri.fromFile(zip),
            themeName = "nav-night",
            themeData = data,
        )
        assertTrue(exportResult.exceptionOrNull()?.message.orEmpty(), exportResult.isSuccess)

        val importResult = manager.importPackage(Uri.fromFile(zip))
        assertTrue(importResult.exceptionOrNull()?.message.orEmpty(), importResult.isSuccess)

        val applied = settingsGateway.current
        val navDir = File(application.filesDir, "nav_icons").canonicalPath
        val appliedIcons = listOf(
            "day-home" to applied.navIconHome,
            "day-bookshelf" to applied.navIconBookshelf,
            "day-explore" to applied.navIconExplore,
            "day-rss" to applied.navIconRss,
            "day-my" to applied.navIconMy,
            "day-home-selected" to applied.navIconHomeSelected,
            "day-bookshelf-selected" to applied.navIconBookshelfSelected,
            "day-explore-selected" to applied.navIconExploreSelected,
            "day-rss-selected" to applied.navIconRssSelected,
            "day-my-selected" to applied.navIconMySelected,
            "night-home" to applied.navIconHomeNight,
            "night-bookshelf" to applied.navIconBookshelfNight,
            "night-explore" to applied.navIconExploreNight,
            "night-rss" to applied.navIconRssNight,
            "night-my" to applied.navIconMyNight,
            "night-home-selected" to applied.navIconHomeNightSelected,
            "night-bookshelf-selected" to applied.navIconBookshelfNightSelected,
            "night-explore-selected" to applied.navIconExploreNightSelected,
            "night-rss-selected" to applied.navIconRssNightSelected,
            "night-my-selected" to applied.navIconMyNightSelected,
        )
        appliedIcons.forEach { (expectedContent, path) ->
            assertTrue("图标路径为空: $expectedContent", path.isNotEmpty())
            val file = File(path)
            assertTrue("图标文件不存在: $path", file.isFile)
            assertTrue("图标未复制到 nav_icons: $path", file.canonicalPath.startsWith(navDir))
            assertEquals(expectedContent, file.readText())
        }
    }

    @Test
    fun `旧主题包缺少夜间字段时导入后夜间槽位为空串`() = runBlocking {
        val sourceDir = File(application.cacheDir, "nav-icon-source-legacy").apply {
            deleteRecursively()
            mkdirs()
        }
        val dayHome = File(sourceDir, "home.png").apply { writeText("day-home") }
        val data = ThemeExportData(navIconHome = dayHome.absolutePath)
        val settingsGateway = RecordingThemeSettingsGateway(ThemeExportData())
        val manager = ThemePackageManager(
            context = application,
            coverAlbumUseCase = CoverAlbumUseCase(EmptyCoverAlbumGateway()),
            themePackageSettingsGateway = settingsGateway,
        )
        val zip = File(application.cacheDir, "nav-legacy.zip").apply { delete() }

        assertTrue(
            manager.exportPackage(
                uri = Uri.fromFile(zip),
                themeName = "nav-legacy",
                themeData = data,
            ).isSuccess
        )
        val importResult = manager.importPackage(Uri.fromFile(zip))
        assertTrue(importResult.exceptionOrNull()?.message.orEmpty(), importResult.isSuccess)

        val applied = settingsGateway.current
        assertTrue(applied.navIconHome.isNotEmpty())
        assertEquals("", applied.navIconHomeNight)
        assertEquals("", applied.navIconBookshelfNight)
        assertEquals("", applied.navIconMyNight)
        assertEquals("", applied.navIconHomeNightSelected)
        assertEquals("", applied.navIconMyNightSelected)
    }

    private class RecordingThemeSettingsGateway(
        initial: ThemeExportData,
    ) : ThemePackageSettingsGateway {
        var current: ThemeExportData = initial
            private set

        override fun exportCurrent(): ThemeExportData = current

        override suspend fun applyAndAwait(data: ThemeExportData) {
            current = data
        }
    }

    private class EmptyCoverAlbumGateway : CoverAlbumGateway {
        private val albumState = MutableStateFlow(emptyList<CoverAlbum>())
        private val selectionState = MutableStateFlow(CoverAlbumSelection())

        override val albums: StateFlow<List<CoverAlbum>> = albumState
        override val selection: StateFlow<CoverAlbumSelection> = selectionState

        override fun selectedImagePaths(isDark: Boolean): List<String> = emptyList()

        override suspend fun createAlbum(name: String): String = "album"

        override suspend fun importAlbum(
            name: String,
            lightImages: List<CoverAlbumImageInput>,
            darkImages: List<CoverAlbumImageInput>,
        ): String = "album"

        override suspend fun renameAlbum(albumId: String, name: String) = Unit

        override suspend fun deleteAlbum(albumId: String) = Unit

        override suspend fun addImages(
            albumId: String,
            isDark: Boolean,
            images: List<CoverAlbumImageInput>,
        ) = Unit

        override suspend fun removeImage(albumId: String, isDark: Boolean, imageId: String) = Unit

        override suspend fun selectAlbum(albumId: String?) {
            selectionState.value = CoverAlbumSelection(albumId)
        }
    }
}
