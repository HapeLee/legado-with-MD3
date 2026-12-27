package io.legado.app.ui.main

import android.view.KeyEvent
import io.legado.app.base.resolveComposeAppDarkTheme
import io.legado.app.domain.model.settings.AppShellSettings
import io.legado.app.domain.model.settings.AppUiConfiguration
import io.legado.app.ui.book.read.ReadBookInputHandler
import io.legado.app.ui.book.read.ReadBookRouteHost
import io.legado.app.ui.book.read.page.entities.PageDirection
import io.legado.app.ui.rss.read.MainRouteRssRead
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class MainSystemBarPolicyTest {

    private val readBookRouteA = MainRouteReadBook(bookUrl = "book://a")
    private val readBookRouteB = MainRouteReadBook(bookUrl = "book://b")
    private val mangaRoute = MainRouteReadManga(bookUrl = "manga://a")
    private val videoRoute = MainRouteVideoPlay(bookUrl = "video://a")
    private val rssRoute = MainRouteRssRead(
        origin = "https://example.com/rss",
        link = "https://example.com/post/1",
    )

    @Test
    fun `playback overlay takes precedence over foreground reader and manga routes`() {
        assertEquals(
            MainSystemBarMode.PlaybackOverlay,
            resolveMainSystemBarMode(
                currentRoute = readBookRouteA,
                isPlaybackOverlayVisible = true,
                hasForegroundReadBookHost = true,
                isRssReadFullscreen = false,
            ),
        )
        assertEquals(
            MainSystemBarMode.PlaybackOverlay,
            resolveMainSystemBarMode(
                currentRoute = mangaRoute,
                isPlaybackOverlayVisible = true,
                hasForegroundReadBookHost = false,
                isRssReadFullscreen = false,
            ),
        )
    }

    @Test
    fun `foreground read book route owns system bars only when its host is mounted`() {
        assertEquals(
            MainSystemBarMode.ReadBook,
            resolveMainSystemBarMode(
                currentRoute = readBookRouteA,
                isPlaybackOverlayVisible = false,
                hasForegroundReadBookHost = true,
                isRssReadFullscreen = false,
            ),
        )
        assertEquals(
            MainSystemBarMode.AppShell,
            resolveMainSystemBarMode(
                currentRoute = readBookRouteA,
                isPlaybackOverlayVisible = false,
                hasForegroundReadBookHost = false,
                isRssReadFullscreen = false,
            ),
        )
    }

    @Test
    fun `subpages pushed over reader and home restore app shell system bars`() {
        assertEquals(
            MainSystemBarMode.AppShell,
            resolveMainSystemBarMode(
                currentRoute = MainRouteHome,
                isPlaybackOverlayVisible = false,
                hasForegroundReadBookHost = false,
                isRssReadFullscreen = false,
            ),
        )
        assertEquals(
            MainSystemBarMode.AppShell,
            resolveMainSystemBarMode(
                currentRoute = MainRouteToc(bookUrl = "book://a"),
                isPlaybackOverlayVisible = false,
                hasForegroundReadBookHost = false,
                isRssReadFullscreen = false,
            ),
        )
        assertEquals(
            MainSystemBarMode.AppShell,
            resolveMainSystemBarMode(
                currentRoute = MainRouteBookInfo(
                    name = "Test",
                    author = "Author",
                    bookUrl = "book://a",
                ),
                isPlaybackOverlayVisible = false,
                hasForegroundReadBookHost = false,
                isRssReadFullscreen = false,
            ),
        )
    }

    @Test
    fun `manga and video routes use appearance-only sync so visibility stays single-sourced`() {
        assertEquals(
            MainSystemBarMode.SelfManagedVisibility,
            resolveMainSystemBarMode(
                currentRoute = mangaRoute,
                isPlaybackOverlayVisible = false,
                hasForegroundReadBookHost = false,
                isRssReadFullscreen = false,
            ),
        )
        assertEquals(
            MainSystemBarMode.SelfManagedVisibility,
            resolveMainSystemBarMode(
                currentRoute = videoRoute,
                isPlaybackOverlayVisible = false,
                hasForegroundReadBookHost = false,
                isRssReadFullscreen = false,
            ),
        )
    }

    @Test
    fun `rss read route joins self-managed visibility only while embedded video is fullscreen`() {
        assertEquals(
            MainSystemBarMode.AppShell,
            resolveMainSystemBarMode(
                currentRoute = rssRoute,
                isPlaybackOverlayVisible = false,
                hasForegroundReadBookHost = false,
                isRssReadFullscreen = false,
            ),
        )
        assertEquals(
            MainSystemBarMode.SelfManagedVisibility,
            resolveMainSystemBarMode(
                currentRoute = rssRoute,
                isPlaybackOverlayVisible = false,
                hasForegroundReadBookHost = false,
                isRssReadFullscreen = true,
            ),
        )
        // 栈顶已不是 RSS 时，即使残留全屏标记也不能影响其它路由分类
        assertEquals(
            MainSystemBarMode.AppShell,
            resolveMainSystemBarMode(
                currentRoute = MainRouteHome,
                isPlaybackOverlayVisible = false,
                hasForegroundReadBookHost = false,
                isRssReadFullscreen = true,
            ),
        )
    }

    @Test
    fun `playback overlay restore skips if overlay reopened during grace delay`() {
        assertEquals(
            PlaybackOverlayRestoreAction.Skip,
            resolvePlaybackOverlayRestoreAction(
                currentRoute = readBookRouteA,
                capturedRoute = readBookRouteA,
                isPlaybackOverlayVisible = true,
                isRssReadFullscreen = false,
            ),
        )
    }

    @Test
    fun `playback overlay restore delegates to current route for reader or after leaving reader`() {
        assertEquals(
            PlaybackOverlayRestoreAction.SyncCurrentRoute,
            resolvePlaybackOverlayRestoreAction(
                currentRoute = readBookRouteA,
                capturedRoute = readBookRouteA,
                isPlaybackOverlayVisible = false,
                isRssReadFullscreen = false,
            ),
        )
        assertEquals(
            PlaybackOverlayRestoreAction.SyncCurrentRoute,
            resolvePlaybackOverlayRestoreAction(
                currentRoute = MainRouteHome,
                capturedRoute = readBookRouteA,
                isPlaybackOverlayVisible = false,
                isRssReadFullscreen = false,
            ),
        )
    }

    @Test
    fun `playback overlay restore preserves captured visibility only for self-managed non-reader routes`() {
        for (route in listOf(mangaRoute, videoRoute)) {
            assertEquals(
                PlaybackOverlayRestoreAction.RestoreCapturedVisibility,
                resolvePlaybackOverlayRestoreAction(
                    currentRoute = route,
                    capturedRoute = route,
                    isPlaybackOverlayVisible = false,
                    isRssReadFullscreen = false,
                ),
            )
        }
        // RSS 全屏视频与宿主统一分类一致，退出播放浮层后按捕获的隐藏态还原
        assertEquals(
            PlaybackOverlayRestoreAction.RestoreCapturedVisibility,
            resolvePlaybackOverlayRestoreAction(
                currentRoute = rssRoute,
                capturedRoute = rssRoute,
                isPlaybackOverlayVisible = false,
                isRssReadFullscreen = true,
            ),
        )
        // 普通 RSS 页面由 AppShell 管理显隐，不应走自管理路由的捕获态还原
        assertEquals(
            PlaybackOverlayRestoreAction.SyncCurrentRoute,
            resolvePlaybackOverlayRestoreAction(
                currentRoute = rssRoute,
                capturedRoute = rssRoute,
                isPlaybackOverlayVisible = false,
                isRssReadFullscreen = false,
            ),
        )
        assertEquals(
            PlaybackOverlayRestoreAction.SyncCurrentRoute,
            resolvePlaybackOverlayRestoreAction(
                currentRoute = mangaRoute,
                capturedRoute = readBookRouteA,
                isPlaybackOverlayVisible = false,
                isRssReadFullscreen = false,
            ),
        )
    }

    @Test
    fun `stacked reader routes retain earlier host after newer reader disposes`() {
        val registry = ReadBookHostRegistry()
        val hostA = FakeReadBookHost()
        val hostB = FakeReadBookHost()

        registry.register(readBookRouteA, hostA)
        registry.register(readBookRouteB, hostB)
        assertTrue(registry.hasActive)
        assertSame(hostB, registry.foregroundHandler(readBookRouteB, isPlaybackOverlayVisible = false))
        assertFalse(registry.isForeground(hostA, readBookRouteB, isPlaybackOverlayVisible = false))

        // 返回到覆盖子页或播放浮层时，阅读器失去系统栏控制权
        assertNull(registry.foregroundHandler(MainRouteToc(bookUrl = "book://b"), isPlaybackOverlayVisible = false))
        assertFalse(registry.isForeground(hostB, MainRouteToc(bookUrl = "book://b"), isPlaybackOverlayVisible = false))
        assertFalse(registry.isForeground(hostB, readBookRouteB, isPlaybackOverlayVisible = true))

        // 卸载后进入的阅读页 B，先前压栈的阅读页 A 仍保持已注册且回到栈顶时可重新接管
        registry.unregister(readBookRouteB, hostB)
        assertTrue(registry.hasActive)
        assertEquals(readBookRouteA, registry.lastActiveRoute)
        assertTrue(registry.isForeground(hostA, readBookRouteA, isPlaybackOverlayVisible = false))

        registry.unregister(readBookRouteA, hostA)
        assertFalse(registry.hasActive)
        assertNull(registry.lastActiveRoute)
    }

    @Test
    fun `late dispose of superseded reader host does not unregister newer host for same route`() {
        val registry = ReadBookHostRegistry()
        val oldHost = FakeReadBookHost()
        val newHost = FakeReadBookHost()

        registry.register(readBookRouteA, oldHost)
        registry.register(readBookRouteA, newHost)
        registry.unregister(readBookRouteA, oldHost)

        assertTrue(registry.hasActive)
        assertTrue(registry.isForeground(newHost, readBookRouteA, isPlaybackOverlayVisible = false))
    }

    @Test
    fun `compose app dark theme honors explicit themeMode override and latest platform night mode`() {
        val followSystemLight = AppUiConfiguration(
            appShell = AppShellSettings(themeMode = "0"),
            isSystemDarkTheme = false,
        )
        // onConfigurationChanged 尚未经后台 combine 回写前，优先读最新系统深色标志
        assertTrue(resolveComposeAppDarkTheme(followSystemLight, latestSystemDarkTheme = true))
        assertFalse(resolveComposeAppDarkTheme(followSystemLight, latestSystemDarkTheme = false))

        // 阅读页内切换日夜只改 DataStore themeMode（不走 AppCompatDelegate），仍以显式模式为准
        val forcedDark = AppUiConfiguration(
            appShell = AppShellSettings(themeMode = "2"),
            isSystemDarkTheme = false,
        )
        assertTrue(resolveComposeAppDarkTheme(forcedDark, latestSystemDarkTheme = false))

        val forcedLight = AppUiConfiguration(
            appShell = AppShellSettings(themeMode = "1"),
            isSystemDarkTheme = true,
        )
        assertFalse(resolveComposeAppDarkTheme(forcedLight, latestSystemDarkTheme = true))
    }

    private class FakeReadBookHost : ReadBookInputHandler, ReadBookRouteHost {
        override val isInMultiWindowModeCompat: Boolean = false
        override fun closeReadBook() = Unit
        override fun previewBrightness(value: Int) = Unit
        override fun upSystemUiVisibility() = Unit
        override fun upSystemUiVisibility(isInMultiWindow: Boolean, toolBarHide: Boolean) = Unit
        override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean = false
        override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean = false
        override fun mouseWheelPage(direction: PageDirection) = Unit
        override fun handleKeyPage(direction: PageDirection, longPress: Boolean) = Unit
        override fun toggleMenu() = Unit
    }
}
