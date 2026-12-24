package io.legado.app.help.config

import org.junit.Assert.assertEquals
import org.junit.Test

class ReadStyleResolverTest {

    @Test
    fun `system dark mode selects night reading style`() {
        assertEquals(
            ReadStyleResolver.ReadStyleMode.Night,
            resolveReadStyleMode(isEInkMode = false, isNightTheme = true)
        )
        assertEquals(
            ReadStyleResolver.ReadStyleMode.Day,
            resolveReadStyleMode(isEInkMode = false, isNightTheme = false)
        )
    }

    @Test
    fun `e ink follows the day style in light mode and the night style in dark mode`() {
        assertEquals(
            ReadStyleResolver.ReadStyleMode.Day,
            resolveReadStyleMode(isEInkMode = true, isNightTheme = false)
        )
        assertEquals(
            ReadStyleResolver.ReadStyleMode.Night,
            resolveReadStyleMode(isEInkMode = true, isNightTheme = true)
        )
    }

    @Test
    fun `e ink reads the same background as day and night`() {
        val config = ReadBookConfig.Config(
            bgStr = "#111111",
            bgStrNight = "#222222",
            bgStrEInk = "#333333",
        )
        // 电纸书模式不再读取 bgStrEInk / bgTypeEInk，日间取白天配置，夜间取夜间配置
        assertEquals(
            ReadStyleResolver.ReadBackground(config.bgType, "#111111"),
            ReadStyleResolver.currentBackground(
                config,
                resolveReadStyleMode(isEInkMode = true, isNightTheme = false)
            )
        )
        assertEquals(
            ReadStyleResolver.ReadBackground(config.bgTypeNight, "#222222"),
            ReadStyleResolver.currentBackground(
                config,
                resolveReadStyleMode(isEInkMode = true, isNightTheme = true)
            )
        )
    }
}
