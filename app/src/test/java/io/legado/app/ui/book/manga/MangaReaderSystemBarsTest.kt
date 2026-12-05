package io.legado.app.ui.book.manga

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MangaReaderSystemBarsTest {

    @Test
    fun `hides system bars when top route regains focus without modal overlay and menu is hidden`() {
        assertEquals(
            false,
            resolveMangaReaderSystemBarsVisible(
                isTopRoute = true,
                menuVisible = false,
                hasModalOverlay = false,
                hasWindowFocus = true,
            ),
        )
    }

    @Test
    fun `shows system bars when menu is visible without modal overlay`() {
        assertEquals(
            true,
            resolveMangaReaderSystemBarsVisible(
                isTopRoute = true,
                menuVisible = true,
                hasModalOverlay = false,
                hasWindowFocus = true,
            ),
        )
    }

    @Test
    fun `skips system bar sync while modal sheet or dialog is open`() {
        assertNull(
            resolveMangaReaderSystemBarsVisible(
                isTopRoute = true,
                menuVisible = false,
                hasModalOverlay = true,
                hasWindowFocus = true,
            ),
        )
    }

    @Test
    fun `skips system bar sync when host window does not have focus`() {
        assertNull(
            resolveMangaReaderSystemBarsVisible(
                isTopRoute = true,
                menuVisible = false,
                hasModalOverlay = false,
                hasWindowFocus = false,
            ),
        )
    }

    @Test
    fun `skips system bar sync when reader is not top route`() {
        assertNull(
            resolveMangaReaderSystemBarsVisible(
                isTopRoute = false,
                menuVisible = false,
                hasModalOverlay = false,
                hasWindowFocus = true,
            ),
        )
    }
}
