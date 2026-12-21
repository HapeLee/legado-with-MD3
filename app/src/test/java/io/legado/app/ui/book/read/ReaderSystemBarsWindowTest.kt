package io.legado.app.ui.book.read

import android.app.Application
import android.os.Build
import android.view.View
import androidx.activity.ComponentActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat
import io.legado.app.utils.applyAppSystemBarAppearance
import io.legado.app.utils.applyAppSystemBars
import io.legado.app.utils.setLightStatusBar
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [26, 33, 35])
class ReaderSystemBarsWindowTest {

    @Test
    fun `exiting reader with white status bar icons restores light app shell appearance and clears legacy immersive flags`() {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val activity = controller.get()
        val insetsController =
            WindowCompat.getInsetsController(activity.window, activity.window.decorView)

        activity.applyAppSystemBars(isLightBar = true, showSystemBars = true)
        assertTrue(insetsController.isAppearanceLightStatusBars)

        // 模拟进入日间浅色外壳下 darkStatusIcon = false 的阅读预设（如默认预设3）
        applyReaderSystemBars(
            activity = activity,
            isInMultiWindow = false,
            toolBarHide = true,
            hideStatusBar = true,
            hideNavigationBar = true,
            lightStatusBar = false,
        )
        assertFalse(insetsController.isAppearanceLightStatusBars)
        assertFalse(insetsController.isAppearanceLightNavigationBars)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            @Suppress("DEPRECATION")
            val vis = activity.window.decorView.systemUiVisibility
            @Suppress("DEPRECATION")
            val legacyReaderLayoutOrHide = View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_FULLSCREEN or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
            assertEquals(
                "API 30+ 阅读器不应手写旧 systemUiVisibility 布局/隐藏标志",
                0,
                vis and legacyReaderLayoutOrHide,
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
                @Suppress("DEPRECATION")
                val legacyImmersive = View.SYSTEM_UI_FLAG_IMMERSIVE or
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                assertEquals(
                    "API 35+ 不应向 decorView.systemUiVisibility 写入任何旧沉浸式标志",
                    0,
                    vis and legacyImmersive,
                )
            }
            assertEquals(
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE,
                insetsController.systemBarsBehavior,
            )
        }

        // 退出阅读页回浅色书架：应恢复深色状态栏/导航栏图标并清除旧沉浸式标志
        activity.applyAppSystemBars(isLightBar = true, showSystemBars = true)
        assertTrue(insetsController.isAppearanceLightStatusBars)
        assertTrue(insetsController.isAppearanceLightNavigationBars)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            assertEquals(
                WindowInsetsControllerCompat.BEHAVIOR_DEFAULT,
                insetsController.systemBarsBehavior,
            )
            @Suppress("DEPRECATION")
            assertEquals(
                0,
                activity.window.decorView.systemUiVisibility and View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY,
            )
        } else {
            @Suppress("DEPRECATION")
            val vis = activity.window.decorView.systemUiVisibility
            @Suppress("DEPRECATION")
            val leakedMask = View.SYSTEM_UI_FLAG_IMMERSIVE or
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                View.SYSTEM_UI_FLAG_FULLSCREEN or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
            assertEquals(0, vis and leakedMask)
            @Suppress("DEPRECATION")
            val edgeToEdgeMask = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            assertEquals(edgeToEdgeMask, vis and edgeToEdgeMask)
        }

        controller.destroy()
    }

    @Test
    fun `exiting reader with dark status bar icons into dark app shell restores light icons`() {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val activity = controller.get()
        val insetsController =
            WindowCompat.getInsetsController(activity.window, activity.window.decorView)

        applyReaderSystemBars(
            activity = activity,
            isInMultiWindow = false,
            toolBarHide = true,
            hideStatusBar = false,
            hideNavigationBar = false,
            lightStatusBar = true,
        )
        assertTrue(insetsController.isAppearanceLightStatusBars)
        assertTrue(insetsController.isAppearanceLightNavigationBars)

        activity.applyAppSystemBars(isLightBar = false, showSystemBars = true)
        assertFalse(insetsController.isAppearanceLightStatusBars)
        assertFalse(insetsController.isAppearanceLightNavigationBars)

        controller.destroy()
    }

    @Test
    fun `appearance-only sync restores light icons for manga route after reader`() {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val activity = controller.get()
        val insetsController =
            WindowCompat.getInsetsController(activity.window, activity.window.decorView)

        applyReaderSystemBars(
            activity = activity,
            isInMultiWindow = false,
            toolBarHide = true,
            hideStatusBar = false,
            hideNavigationBar = false,
            lightStatusBar = false,
        )
        assertFalse(insetsController.isAppearanceLightStatusBars)
        assertFalse(insetsController.isAppearanceLightNavigationBars)

        activity.applyAppSystemBarAppearance(isLightBar = true)
        assertTrue(insetsController.isAppearanceLightStatusBars)
        assertTrue(insetsController.isAppearanceLightNavigationBars)

        controller.destroy()
    }

    @Test
    fun `hiding app shell status bar still restores icon appearance after reader`() {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val activity = controller.get()
        val insetsController =
            WindowCompat.getInsetsController(activity.window, activity.window.decorView)

        applyReaderSystemBars(
            activity = activity,
            isInMultiWindow = false,
            toolBarHide = true,
            hideStatusBar = true,
            hideNavigationBar = false,
            lightStatusBar = false,
        )
        assertFalse(insetsController.isAppearanceLightStatusBars)
        assertFalse(insetsController.isAppearanceLightNavigationBars)

        activity.applyAppSystemBars(isLightBar = true, showSystemBars = false)
        assertTrue(insetsController.isAppearanceLightStatusBars)
        assertTrue(insetsController.isAppearanceLightNavigationBars)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            assertEquals(
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE,
                insetsController.systemBarsBehavior,
            )
        }

        controller.destroy()
    }

    @Test
    fun `setLightStatusBar toggles appearance through WindowInsetsControllerCompat across API levels`() {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val activity = controller.get()
        val insetsController =
            WindowCompat.getInsetsController(activity.window, activity.window.decorView)

        activity.setLightStatusBar(true)
        assertTrue(insetsController.isAppearanceLightStatusBars)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            @Suppress("DEPRECATION")
            assertEquals(
                0,
                activity.window.decorView.systemUiVisibility and View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR,
            )
        }

        activity.setLightStatusBar(false)
        assertFalse(insetsController.isAppearanceLightStatusBars)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            @Suppress("DEPRECATION")
            assertEquals(
                0,
                activity.window.decorView.systemUiVisibility and View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR,
            )
        }

        controller.destroy()
    }

    @Test
    fun `showing reader menu restores default bar behavior on API 30+`() {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val activity = controller.get()
        val insetsController =
            WindowCompat.getInsetsController(activity.window, activity.window.decorView)

        applyReaderSystemBars(
            activity = activity,
            isInMultiWindow = false,
            toolBarHide = true,
            hideStatusBar = true,
            hideNavigationBar = true,
            lightStatusBar = false,
        )
        assertFalse(insetsController.isAppearanceLightNavigationBars)
        applyReaderSystemBars(
            activity = activity,
            isInMultiWindow = false,
            toolBarHide = false,
            hideStatusBar = true,
            hideNavigationBar = true,
            lightStatusBar = true,
        )
        assertTrue(insetsController.isAppearanceLightStatusBars)
        assertTrue(insetsController.isAppearanceLightNavigationBars)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            assertEquals(
                WindowInsetsControllerCompat.BEHAVIOR_DEFAULT,
                insetsController.systemBarsBehavior,
            )
        }

        controller.destroy()
    }
}
