package io.legado.app.ui.book.read

import io.legado.app.constant.ReadMenuBlurMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Test

class ReadBookMenuEInkContractTest {

    @Test
    fun resolveReadMenuSurfaceAlphaForcesOpaqueInEInkMode() {
        assertEquals(100, resolveReadMenuSurfaceAlpha(configuredAlpha = 45, isDragging = false, isEInkMode = true))
        assertEquals(100, resolveReadMenuSurfaceAlpha(configuredAlpha = 45, isDragging = true, isEInkMode = true))
        assertEquals(45, resolveReadMenuSurfaceAlpha(configuredAlpha = 45, isDragging = false, isEInkMode = false))
        assertEquals(30, resolveReadMenuSurfaceAlpha(configuredAlpha = 45, isDragging = true, isEInkMode = false))
    }

    @Test
    fun effectiveForEInkStripsBlurTintsAndEnforcesMonochromeBorder() {
        val raw = ReadMenuConfig(
            readMenuBorderWidth = 0,
            readMenuBorderColor = 0xFF00AA99.toInt(),
            readMenuBorderColorNight = 0xFF00AA99.toInt(),
            readMenuTextColor = 0xFF112233.toInt(),
            readMenuTextColorNight = 0xFF445566.toInt(),
            readMenuBlurAlpha = 42,
            readMenuBlurColor = 0xFF2288AA.toInt(),
            readMenuBlurColorNight = 0xFF334455.toInt(),
            readMenuTopBarBlurMode = ReadMenuBlurMode.Haze,
            readMenuBottomBarBlurMode = ReadMenuBlurMode.LiquidGlass,
            readMenuTopBarLiquidGlassButtons = true,
            readMenuBottomBarLiquidGlassButtons = true,
            readMenuFloatingIconLiquidGlass = true,
        )

        assertSame(raw, raw.effectiveForEInk(isEInkMode = false, outlineColorArgb = 0xFF000000.toInt()))

        val effective = raw.effectiveForEInk(isEInkMode = true, outlineColorArgb = 0xFF000000.toInt())
        assertEquals(100, effective.readMenuBlurAlpha)
        assertEquals(ReadMenuBlurMode.None, effective.readMenuTopBarBlurMode)
        assertEquals(ReadMenuBlurMode.None, effective.readMenuBottomBarBlurMode)
        assertFalse(effective.readMenuTopBarLiquidGlassButtons)
        assertFalse(effective.readMenuBottomBarLiquidGlassButtons)
        assertFalse(effective.readMenuFloatingIconLiquidGlass)
        assertEquals(0, effective.readMenuBlurColor)
        assertEquals(0, effective.readMenuBlurColorNight)
        assertEquals(0, effective.readMenuTextColor)
        assertEquals(0, effective.readMenuTextColorNight)
        assertEquals(1, effective.readMenuBorderWidth)
        assertEquals(0xFF000000.toInt(), effective.readMenuBorderColor)
        assertEquals(0xFF000000.toInt(), effective.readMenuBorderColorNight)
    }
}
