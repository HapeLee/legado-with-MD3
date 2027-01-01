package io.legado.app.ui.main

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderSharedTransitionStateTest {

    @Test
    fun `detail cover transition does not raise shelf shell into shared overlay`() {
        assertFalse(
            shelfShellShouldRenderInOverlay(
                isTransitionActive = true,
                readerInSharedTransition = false,
            )
        )
    }

    @Test
    fun `shelf shell renders in overlay only during reader transitions`() {
        assertTrue(
            shelfShellShouldRenderInOverlay(
                isTransitionActive = true,
                readerInSharedTransition = true,
            )
        )
        assertFalse(
            shelfShellShouldRenderInOverlay(
                isTransitionActive = false,
                readerInSharedTransition = true,
            )
        )
    }

    @Test
    fun `reader transition stays active until every reader token is released`() {
        val state = ReaderSharedTransitionState()
        val textReader = "reader:text"
        val mangaReader = "reader:manga"
        assertFalse(state.isActive)

        state.update(textReader, active = true)
        state.update(mangaReader, active = true)
        assertTrue(state.isActive)

        state.update(textReader, active = false)
        assertTrue(state.isActive)

        state.update(mangaReader, active = false)
        assertFalse(state.isActive)
    }
}
