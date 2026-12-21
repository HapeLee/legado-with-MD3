package io.legado.app.help.config

import androidx.core.graphics.toColorInt
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 电纸书模式沿用日间/夜间配色：确认电纸书实际读取的是日间（或夜间）的背景、正文、
 * 强调色和状态栏图标，而不是电纸书专属字段。
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [35])
class ReadStyleEInkStyleTest {

    private val config = ReadBookConfig.Config(
        bgType = 0,
        bgStr = "#111111",
        bgStrNight = "#222222",
        bgStrEInk = "#333333",
        textColor = "#112233",
        textColorNight = "#445566",
        textColorEInk = "#778899",
        textAccentColor = "#AABBCC",
        textAccentColorNight = "#DDEEFF",
        textAccentColorEInk = "#123456",
        darkStatusIcon = true,
        darkStatusIconNight = false,
        darkStatusIconEInk = false,
    )

    private val dayMode = resolveReadStyleMode(isEInkMode = true, isNightTheme = false)
    private val nightMode = resolveReadStyleMode(isEInkMode = true, isNightTheme = true)

    @Test
    fun `e ink in light mode reads day background text accent and status icon`() {
        assertEquals(
            ReadStyleResolver.ReadBackground(0, "#111111"),
            ReadStyleResolver.currentBackground(config, dayMode)
        )
        assertEquals("#112233".toColorInt(), config.curTextColor(dayMode))
        assertEquals("#AABBCC".toColorInt(), config.curTextAccentColor(dayMode))
        assertEquals(true, config.curStatusIconDark(dayMode))
    }

    @Test
    fun `e ink in dark mode reads night background text accent and status icon`() {
        assertEquals(
            ReadStyleResolver.ReadBackground(0, "#222222"),
            ReadStyleResolver.currentBackground(config, nightMode)
        )
        assertEquals("#445566".toColorInt(), config.curTextColor(nightMode))
        assertEquals("#DDEEFF".toColorInt(), config.curTextAccentColor(nightMode))
        assertEquals(false, config.curStatusIconDark(nightMode))
    }
}
