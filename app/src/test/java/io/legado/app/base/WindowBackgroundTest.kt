package io.legado.app.base

import org.junit.Assert.assertEquals
import org.junit.Test

class WindowBackgroundTest {
    @Test
    fun noImageUsesTheWindowColorUnlessExplicitlyTransparent() {
        assertEquals(
            WindowBackgroundMode.Color,
            resolveWindowBackgroundMode(transparent = false, imageHasAlpha = null),
        )
        assertEquals(
            WindowBackgroundMode.Transparent,
            resolveWindowBackgroundMode(transparent = true, imageHasAlpha = null),
        )
    }

    @Test
    fun onlyRegularWindowsNeedAColorBehindAnAlphaImage() {
        assertEquals(
            WindowBackgroundMode.ImageOnColor,
            resolveWindowBackgroundMode(transparent = false, imageHasAlpha = true),
        )
        assertEquals(
            WindowBackgroundMode.Image,
            resolveWindowBackgroundMode(transparent = true, imageHasAlpha = true),
        )
    }

    @Test
    fun opaqueImagesAreDrawnDirectly() {
        for (transparent in listOf(false, true)) {
            assertEquals(
                WindowBackgroundMode.Image,
                resolveWindowBackgroundMode(transparent = transparent, imageHasAlpha = false),
            )
        }
    }
}
