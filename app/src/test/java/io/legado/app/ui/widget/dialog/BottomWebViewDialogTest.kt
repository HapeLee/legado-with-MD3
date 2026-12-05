package io.legado.app.ui.widget.dialog

import android.app.Application
import android.graphics.Rect
import android.os.Build
import android.os.Looper
import android.view.View
import android.view.WindowInsets
import android.webkit.WebView
import android.widget.FrameLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.core.graphics.Insets
import androidx.core.view.DisplayCutoutCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import io.legado.app.R
import io.legado.app.constant.BookType
import io.legado.app.data.entities.BookSource
import io.legado.app.domain.gateway.AppShellSettingsGateway
import io.legado.app.domain.gateway.AppUiConfigurationGateway
import io.legado.app.domain.gateway.DownloadCacheSettingsGateway
import io.legado.app.domain.gateway.OtherSettingsGateway
import io.legado.app.domain.model.settings.AppShellSettings
import io.legado.app.domain.model.settings.AppUiConfiguration
import io.legado.app.domain.model.settings.DownloadCacheSettings
import io.legado.app.domain.model.settings.OtherSettings
import io.legado.app.help.config.AppConfigStore
import io.legado.app.support.InMemoryAppDatabaseFixture
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.After
import org.junit.Assert.assertEquals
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
import java.net.ServerSocket
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class BottomWebViewDialogTest {
    private lateinit var fixture: InMemoryAppDatabaseFixture

    @Before
    fun setUp() {
        val application = RuntimeEnvironment.getApplication()
        application.injectAsAppCtx()
        AppConfigStore.init(application)
        fixture = InMemoryAppDatabaseFixture(application)
        stopKoin()
        startKoin {
            modules(module {
                single<AppUiConfigurationGateway> {
                    object : AppUiConfigurationGateway {
                        override val configuration = MutableStateFlow(AppUiConfiguration())
                        override val currentConfiguration get() = configuration.value
                        override fun synchronizeSystemDarkTheme(isDarkTheme: Boolean) = Unit
                    }
                }
                single<AppShellSettingsGateway> {
                    object : AppShellSettingsGateway {
                        override val currentSettings = AppShellSettings()
                        override val settings = flowOf(currentSettings)
                        override suspend fun update(transform: (AppShellSettings) -> AppShellSettings) = Unit
                    }
                }
                single<OtherSettingsGateway> {
                    object : OtherSettingsGateway {
                        override val currentSettings = OtherSettings()
                        override val settings = flowOf(currentSettings)
                        override suspend fun update(transform: (OtherSettings) -> OtherSettings) = Unit
                    }
                }
                single<DownloadCacheSettingsGateway> {
                    object : DownloadCacheSettingsGateway {
                        override val currentSettings = DownloadCacheSettings(userAgent = "fallback-UA")
                        override val settings = flowOf(currentSettings)
                        override suspend fun update(transform: (DownloadCacheSettings) -> DownloadCacheSettings) = Unit
                    }
                }
            })
        }
    }

    @After
    fun tearDown() {
        fixture.close()
        stopKoin()
    }

    @Test
    fun inlineHtmlUsesSourceUserAgentAndInjectsPreloadBeforePageScript() {
        val source = source("https://source.test")
        fixture.database.bookSourceDao.insert(source)
        withDialog(source, source.bookSourceUrl, "<html><head></head><body>inline-page</body></html>") { webView ->
            await { shadowOf(webView).lastLoadDataWithBaseURL != null }
            assertEquals("source-UA", webView.settings.userAgentString)
            val html = shadowOf(webView).lastLoadDataWithBaseURL.data
            assertTrue(html.indexOf("preloadedMarker") < html.indexOf("inline-page"))
        }
    }

    @Test
    fun firstUrlRequestIncludesSourceAndLoginHeaders() {
        ServerSocket(0).use { server ->
            val executor = Executors.newSingleThreadExecutor()
            try {
                val request = executor.submit<List<String>> {
                    server.accept().use { socket ->
                        socket.soTimeout = 5_000
                        val reader = socket.getInputStream().bufferedReader()
                        val lines = generateSequence { reader.readLine()?.takeIf { it.isNotEmpty() } }.toList()
                        val body = "<html><head></head><body>remote-page</body></html>".toByteArray()
                        socket.getOutputStream().apply {
                            write("HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray())
                            write(body)
                            flush()
                        }
                        lines
                    }
                }
                val url = "http://127.0.0.1:${server.localPort}/review"
                val source = source(url)
                fixture.database.bookSourceDao.insert(source)
                source.putLoginHeader("""{"Authorization":"Bearer login-token"}""")
                withDialog(source, url, null) { webView ->
                    await { shadowOf(webView).lastLoadDataWithBaseURL != null }
                    val headers = request.get(5, TimeUnit.SECONDS)
                        .drop(1).associate { it.substringBefore(':').lowercase() to it.substringAfter(':').trim() }
                    assertEquals("source-UA", headers["user-agent"])
                    assertEquals("https://source.test/", headers["referer"])
                    assertEquals("Bearer login-token", headers["authorization"])
                    assertTrue(shadowOf(webView).lastLoadDataWithBaseURL.data.contains("remote-page"))
                }
            } finally {
                executor.shutdownNow()
            }
        }
    }

    @Test
    fun selectedHeightOverridesInitialAndUpdatedSourceHeight() {
        val source = source("https://source.test")
        fixture.database.bookSourceDao.insert(source)
        val dialog = BottomWebViewDialog(
            source.getKey(),
            BookType.text,
            source.bookSourceUrl,
            html = "<html>comments</html>",
            config = """{"dialogHeight":400,"peekHeight":200,"maxHeight":450,"setFitToContents":false}""",
            heightPercent = 30,
        )
        showDialog(dialog) { webView ->
            await { shadowOf(webView).lastLoadDataWithBaseURL != null }
            val metrics = dialog.requireActivity().windowManager.currentWindowMetrics
            val insets = metrics.windowInsets.getInsetsIgnoringVisibility(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout(),
            )
            val expectedHeight = ((metrics.bounds.height() - insets.top - insets.bottom) * 0.3f).roundToInt()
            val behavior = sheetBehavior(dialog)
            assertEquals(expectedHeight, behavior.maxHeight)
            assertEquals(expectedHeight, behavior.peekHeight)
            assertTrue(behavior.isFitToContents)

            dialog.upConfig("""{"heightPercentage":0.9,"peekHeight":700,"maxHeight":800,"maxWidth":320}""")
            await { behavior.maxWidth == 320 }
            assertEquals(expectedHeight, behavior.maxHeight)
            assertEquals(expectedHeight, behavior.peekHeight)
        }
    }

    @Test
    fun defaultHeightFollowsSource() {
        val source = source("https://source.test")
        fixture.database.bookSourceDao.insert(source)
        val dialog = BottomWebViewDialog(
            source.getKey(),
            BookType.text,
            source.bookSourceUrl,
            html = "<html>comments</html>",
            config = """{"dialogHeight":400,"peekHeight":240,"maxHeight":400}""",
        )
        showDialog(dialog) { webView ->
            await { shadowOf(webView).lastLoadDataWithBaseURL != null }
            val behavior = sheetBehavior(dialog)
            assertEquals(400, behavior.maxHeight)
            assertEquals(240, behavior.peekHeight)
        }
    }

    @Test
    @Config(sdk = [29, 35])
    fun sheetBelowStatusBarDoesNotForwardTopInsetsForSourceOrSelectedHeight() {
        val source = source("https://source.test")
        fixture.database.bookSourceDao.insert(source)
        for (heightPercent in listOf(0, 30, 90)) {
            val dialog = BottomWebViewDialog(
                source.getKey(), BookType.text, source.bookSourceUrl,
                html = "<html>comments</html>",
                config = """{"peekHeight":1250}""",
                heightPercent = heightPercent,
            )
            showDialog(dialog) { webView ->
                await { shadowOf(webView).lastLoadDataWithBaseURL != null }
                layoutDialog(dialog)
                val container = webView.parent as View
                val location = IntArray(2)
                container.getLocationInWindow(location)
                assertTrue("Sheet must be below the top safe area", location[1] > 96)
                var delivered: WindowInsetsCompat? = null
                webView.setOnApplyWindowInsetsListener { _, insets ->
                    delivered = WindowInsetsCompat.toWindowInsetsCompat(insets)
                    insets
                }

                val input = windowInsets()
                ViewCompat.dispatchApplyWindowInsets(
                    dialog.requireDialog().findViewById(com.google.android.material.R.id.container),
                    input,
                )
                container.viewTreeObserver.dispatchOnPreDraw()

                assertEquals(0, requireNotNull(delivered).getInsets(WindowInsetsCompat.Type.statusBars()).top)
                assertEquals(0, requireNotNull(delivered).getInsets(WindowInsetsCompat.Type.displayCutout()).top)
                assertOtherInsetsUnchanged(input, requireNotNull(delivered))
            }
        }
    }

    @Test
    @Config(sdk = [29, 35])
    fun movingSheetRecalculatesTopInsetsAndAccountsForNativePadding() {
        val source = source("https://source.test")
        fixture.database.bookSourceDao.insert(source)
        val dialog = BottomWebViewDialog(
            source.getKey(), BookType.text, source.bookSourceUrl,
            html = "<html>comments</html>",
            config = """{"peekHeight":1250}""",
        )
        showDialog(dialog) { webView ->
            await { shadowOf(webView).lastLoadDataWithBaseURL != null }
            layoutDialog(dialog)
            val container = webView.parent as View
            val sheet = dialog.requireDialog()
                .findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
            val deliveries = mutableListOf<WindowInsetsCompat>()
            webView.setOnApplyWindowInsetsListener { _, insets ->
                deliveries += WindowInsetsCompat.toWindowInsetsCompat(insets)
                insets
            }
            val input = windowInsets()
            ViewCompat.dispatchApplyWindowInsets(container, input)

            // BottomSheetBehavior offsets its ancestor while dragging without new system Insets.
            for (top in listOf(24, 0, 500, 0)) {
                sheet.offsetTopAndBottom(top - sheet.top)
                container.viewTreeObserver.dispatchOnPreDraw()
                val delivered = deliveries.last()
                assertEquals((72 - top).coerceAtLeast(0), delivered.getInsets(WindowInsetsCompat.Type.statusBars()).top)
                assertEquals((96 - top).coerceAtLeast(0), delivered.getInsets(WindowInsetsCompat.Type.displayCutout()).top)
                assertOtherInsetsUnchanged(input, delivered)
            }

            // Material's edge-to-edge callback may already pad the expanded sheet below the bar.
            sheet.setPadding(0, 72, 0, 0)
            sheet.measure(
                View.MeasureSpec.makeMeasureSpec(sheet.width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(sheet.height, View.MeasureSpec.EXACTLY),
            )
            sheet.layout(sheet.left, 0, sheet.right, sheet.height)
            container.viewTreeObserver.dispatchOnPreDraw()
            assertEquals(0, deliveries.last().getInsets(WindowInsetsCompat.Type.statusBars()).top)
            assertEquals(24, deliveries.last().getInsets(WindowInsetsCompat.Type.displayCutout()).top)

            val deliveryCount = deliveries.size
            repeat(3) { container.viewTreeObserver.dispatchOnPreDraw() }
            assertEquals("Stationary sheets must not redispatch Insets every frame", deliveryCount, deliveries.size)

            val updated = WindowInsetsCompat.Builder(input)
                .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, 100, 0, 0))
                .build()
            ViewCompat.dispatchApplyWindowInsets(container, updated)
            assertEquals(28, deliveries.last().getInsets(WindowInsetsCompat.Type.statusBars()).top)
        }
    }

    @Test
    @Config(sdk = [26, 28])
    fun legacyWebViewKeepsOriginalInsetsIncludingDisplayCutout() {
        val source = source("https://source.test")
        fixture.database.bookSourceDao.insert(source)
        val dialog = BottomWebViewDialog(
            source.getKey(), BookType.text, source.bookSourceUrl,
            html = "<html>comments</html>", config = """{"peekHeight":1250}""",
        )
        showDialog(dialog) { webView ->
            await { shadowOf(webView).lastLoadDataWithBaseURL != null }
            layoutDialog(dialog)
            val deliveries = mutableListOf<WindowInsets>()
            webView.setOnApplyWindowInsetsListener { _, insets ->
                deliveries += insets
                insets
            }
            val input = legacyWindowInsets()
            (webView.parent as View).dispatchApplyWindowInsets(input)
            assertEquals(input, deliveries.last())

            val sheet = dialog.requireDialog()
                .findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
            val count = deliveries.size
            sheet.offsetTopAndBottom(-sheet.top)
            webView.viewTreeObserver.dispatchOnPreDraw()
            assertEquals(count, deliveries.size)
        }
    }

    @Test
    @Config(sdk = [26, 28, 29, 35])
    fun webViewInsetsDoNotChangeFullscreenVideoSiblingInsets() {
        val source = source("https://source.test")
        fixture.database.bookSourceDao.insert(source)
        val dialog = BottomWebViewDialog(
            source.getKey(), BookType.text, source.bookSourceUrl,
            html = "<html>comments</html>", config = """{"peekHeight":1250}""",
        )
        showDialog(dialog) { webView ->
            await { shadowOf(webView).lastLoadDataWithBaseURL != null }
            layoutDialog(dialog)
            val video = View(webView.context)
            dialog.CustomWebChromeClient().onShowCustomView(video) {}
            val sheet = dialog.requireDialog()
                .findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
            sheet.setPadding(0, 72, 0, 0)
            sheet.measure(
                View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(2400, View.MeasureSpec.EXACTLY),
            )
            sheet.layout(0, 0, 1080, 2400)
            var delivered: WindowInsets? = null
            video.setOnApplyWindowInsetsListener { _, insets ->
                delivered = insets
                insets
            }
            val input = if (Build.VERSION.SDK_INT < 29) {
                legacyWindowInsets()
            } else {
                requireNotNull(windowInsets().toWindowInsets())
            }
            // Dispatch from the common parent: Android 10 forwards each child's return
            // value to the next sibling, including when the first child is invisible.
            dialog.requireView().dispatchApplyWindowInsets(input)
            assertEquals(input, delivered)
        }
    }

    @Test
    @Config(sdk = [29, 35])
    fun returningFromFullscreenVideoRecalculatesWebViewInsets() {
        val source = source("https://source.test")
        fixture.database.bookSourceDao.insert(source)
        val dialog = BottomWebViewDialog(
            source.getKey(), BookType.text, source.bookSourceUrl,
            html = "<html>comments</html>", config = """{"peekHeight":1250}""",
        )
        showDialog(dialog) { webView ->
            await { shadowOf(webView).lastLoadDataWithBaseURL != null }
            layoutDialog(dialog)
            var delivered: WindowInsetsCompat? = null
            webView.setOnApplyWindowInsetsListener { _, insets ->
                delivered = WindowInsetsCompat.toWindowInsetsCompat(insets)
                insets
            }
            ViewCompat.dispatchApplyWindowInsets(webView.parent as View, windowInsets())
            assertEquals(0, requireNotNull(delivered).getInsets(WindowInsetsCompat.Type.statusBars()).top)

            val chrome = dialog.CustomWebChromeClient()
            chrome.onShowCustomView(View(webView.context)) {}
            val sheet = dialog.requireDialog()
                .findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
            sheet.offsetTopAndBottom(-sheet.top)
            webView.viewTreeObserver.dispatchOnPreDraw()
            assertEquals(0, requireNotNull(delivered).getInsets(WindowInsetsCompat.Type.statusBars()).top)

            chrome.onHideCustomView()
            webView.viewTreeObserver.dispatchOnPreDraw()
            assertEquals(72, requireNotNull(delivered).getInsets(WindowInsetsCompat.Type.statusBars()).top)
            assertEquals(96, requireNotNull(delivered).getInsets(WindowInsetsCompat.Type.displayCutout()).top)
        }
    }

    @Suppress("DEPRECATION")
    private fun legacyWindowInsets(): WindowInsets {
        val systemInsets = Rect(12, 72, 24, 48)
        if (Build.VERSION.SDK_INT < 28) {
            return WindowInsets::class.java.getDeclaredConstructor(Rect::class.java)
                .newInstance(systemInsets)
        }
        // API 28 has no public WindowInsets builder. Seed a real platform cutout
        // in the test instead of relying on the Compat builder's unsupported setter.
        val constructor = WindowInsets::class.java.getDeclaredConstructor(
            Rect::class.java, Rect::class.java, Rect::class.java,
            Boolean::class.javaPrimitiveType, Boolean::class.javaPrimitiveType,
            android.view.DisplayCutout::class.java,
        )
        val cutout = android.view.DisplayCutout(
            Rect(12, 96, 24, 48), listOf(Rect(400, 0, 680, 96)),
        )
        return constructor.newInstance(systemInsets, null, systemInsets, false, false, cutout)
    }

    private fun layoutDialog(dialog: BottomWebViewDialog) {
        (dialog.requireDialog() as BottomSheetDialog).onAttachedToWindow()
        dialog.requireDialog().window!!.decorView.apply {
            measure(
                View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(2400, View.MeasureSpec.EXACTLY),
            )
            layout(0, 0, 1080, 2400)
        }
    }

    private fun windowInsets() = WindowInsetsCompat.Builder()
        .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, 72, 0, 0))
        .setInsetsIgnoringVisibility(WindowInsetsCompat.Type.statusBars(), Insets.of(0, 72, 0, 0))
        .setVisible(WindowInsetsCompat.Type.statusBars(), true)
        .setDisplayCutout(
            DisplayCutoutCompat(Insets.of(0, 96, 0, 0), null, Rect(400, 0, 680, 96), null, null, Insets.NONE),
        )
        .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(12, 0, 24, 48))
        .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, 320))
        .setInsets(WindowInsetsCompat.Type.systemGestures(), Insets.of(16, 48, 16, 64))
        .build()

    private fun assertOtherInsetsUnchanged(input: WindowInsetsCompat, delivered: WindowInsetsCompat) {
        // Before API 30, distinct IME/navigation types are reconstructed from platform Insets.
        val platformInput = WindowInsetsCompat.toWindowInsetsCompat(requireNotNull(input.toWindowInsets()))
        for (type in listOf(WindowInsetsCompat.Type.navigationBars(), WindowInsetsCompat.Type.ime())) {
            assertEquals(platformInput.getInsets(type), delivered.getInsets(type))
        }
        val gestures = delivered.getInsets(WindowInsetsCompat.Type.systemGestures())
        assertEquals(16, gestures.left)
        assertEquals(16, gestures.right)
        assertEquals(64, gestures.bottom)
    }

    private fun sheetBehavior(dialog: BottomWebViewDialog): BottomSheetBehavior<View> {
        val sheet = dialog.requireDialog().findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
        return BottomSheetBehavior.from(sheet)
    }

    private fun source(url: String) = BookSource(
        bookSourceUrl = url,
        header = """{"User-Agent":"source-UA","Referer":"https://source.test/"}""",
        enabledCookieJar = false,
    )

    private fun withDialog(source: BookSource, url: String, html: String?, verify: (WebView) -> Unit) {
        showDialog(
            BottomWebViewDialog(source.getKey(), BookType.text, url, html, "window.preloadedMarker = true;"),
            verify,
        )
    }

    private fun showDialog(dialog: BottomWebViewDialog, verify: (WebView) -> Unit) {
        val controller = Robolectric.buildActivity(AppCompatActivity::class.java)
        controller.get().setTheme(R.style.Base_AppTheme)
        val activity = controller.setup().visible().get()
        try {
            dialog.showNow(activity.supportFragmentManager, "review")
            val webView = dialog.requireView().findViewById<FrameLayout>(R.id.web_view_container)
                .getChildAt(0) as WebView
            verify(webView)
        } finally {
            dialog.dismissNow()
            controller.pause().stop().destroy()
        }
    }

    private fun await(condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (!condition() && System.nanoTime() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        assertTrue("WebView did not load before timeout", condition())
    }
}
