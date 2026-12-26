package io.legado.app.ui.book.read

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadMenuSourcePolicyTest {
    @Test
    fun narrowRowShowsOnlyCurrentNameAndReservedDecorations() {
        val layout = readMenuSourceLayout(328f, 56f, 65f, 110f)
        assertFalse(layout.prefixVisible)
        assertEquals(121f, layout.width, 0.01f)
        assertEquals(56f, layout.sourceNameWidth, 0.01f)
        assertFalse(readMenuSourceLayout(358f, 10f, 65f, 70f).prefixVisible)
    }

    @Test
    fun wideRowIncludesDefaultPrefixWhenBothSourcesFit() {
        val layout = readMenuSourceLayout(1248f, 126f, 65f, 190f)
        assertTrue(layout.prefixVisible)
        assertEquals(381f, layout.width, 0.01f)
        assertEquals(126f, layout.sourceNameWidth, 0.01f)
    }

    @Test
    fun insufficientRoomDropsPrefixBeforeTruncatingCurrentSource() {
        val layout = readMenuSourceLayout(620f, 126f, 65f, 190f)
        assertFalse(layout.prefixVisible)
        assertEquals(191f, layout.width, 0.01f)
        assertEquals(126f, layout.sourceNameWidth, 0.01f)
    }

    @Test
    fun longCurrentNameUsesRemainingWidthWithoutReducingBadgeAndArrow() {
        val layout = readMenuSourceLayout(328f, 700f, 65f, 190f)
        assertFalse(layout.prefixVisible)
        assertEquals(328f * 0.46f, layout.width, 0.01f)
        assertEquals(65f, layout.width - layout.sourceNameWidth, 0.01f)
        assertTrue(layout.sourceNameWidth > 0f)
    }

    @Test
    fun largerFontMeasurementsHidePrefixAndRetainDecorations() {
        val layout = readMenuSourceLayout(620f, 252f, 100f, 300f)
        assertFalse(layout.prefixVisible)
        assertEquals(100f, layout.width - layout.sourceNameWidth, 0.01f)
    }

    @Test
    fun overrideShowsSummaryAndRestoreAlongsideConditionalActions() {
        val all = readMenuSourceContent(true, true, true)
        assertTrue(all.summaryVisible)
        assertTrue(all.restoreVisible)
        assertTrue(all.loginVisible)
        assertTrue(all.payVisible)
        assertTrue(all.hasContent)

        val restoreOnly = readMenuSourceContent(true, false, false)
        assertTrue(restoreOnly.summaryVisible)
        assertTrue(restoreOnly.restoreVisible)
        assertFalse(restoreOnly.loginVisible)
        assertFalse(restoreOnly.payVisible)
        assertTrue(restoreOnly.hasContent)
    }

    @Test
    fun ordinaryStateHasOnlyConditionalActionsAndNeverAnEmptyPopup() {
        val empty = readMenuSourceContent(false, false, false)
        assertFalse(empty.summaryVisible)
        assertFalse(empty.restoreVisible)
        assertFalse(empty.hasContent)
        assertTrue(readMenuSourceContent(false, true, false).hasContent)
        assertTrue(readMenuSourceContent(false, false, true).hasContent)
    }
}
