package io.legado.app.ui.dict

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ColorDictProtocolTest {

    private val topGravity = 48   // Gravity.TOP
    private val bottomGravity = 80 // Gravity.BOTTOM

    @Test
    fun `lower half selection keeps window at top with height up to selection top`() {
        val geometry = ColorDictProtocol.computeGeometry(
            usableWidth = 1080,
            usableHeight = 2000,
            wordTop = 1500,
            wordBottom = 1540,
            topGravity = topGravity,
            bottomGravity = bottomGravity,
        )

        assertEquals(topGravity, geometry!!.gravity)
        assertEquals(1500, geometry.height)
        assertEquals(1080, geometry.width)
    }

    @Test
    fun `upper half selection keeps window at bottom with height down to usable bottom`() {
        val geometry = ColorDictProtocol.computeGeometry(
            usableWidth = 1080,
            usableHeight = 2000,
            wordTop = 200,
            wordBottom = 240,
            topGravity = topGravity,
            bottomGravity = bottomGravity,
        )

        assertEquals(bottomGravity, geometry!!.gravity)
        assertEquals(1760, geometry.height)
        assertEquals(1080, geometry.width)
    }

    @Test
    fun `center exactly at half height uses top gravity`() {
        val geometry = ColorDictProtocol.computeGeometry(
            usableWidth = 1080,
            usableHeight = 2000,
            wordTop = 980,
            wordBottom = 1020,
            topGravity = topGravity,
            bottomGravity = bottomGravity,
        )

        assertEquals(topGravity, geometry!!.gravity)
        assertEquals(980, geometry.height)
    }

    @Test
    fun `full-height selection clamps top height to at least one pixel`() {
        val geometry = ColorDictProtocol.computeGeometry(
            usableWidth = 1080,
            usableHeight = 2000,
            wordTop = 0,
            wordBottom = 2000,
            topGravity = topGravity,
            bottomGravity = bottomGravity,
        )

        assertEquals(topGravity, geometry!!.gravity)
        assertEquals(1, geometry.height)
    }

    @Test
    fun `selection at top edge at bottom gravity clamps height to at least one pixel`() {
        val geometry = ColorDictProtocol.computeGeometry(
            usableWidth = 1080,
            usableHeight = 2000,
            wordTop = 0,
            wordBottom = 0,
            topGravity = topGravity,
            bottomGravity = bottomGravity,
        )

        assertEquals(bottomGravity, geometry!!.gravity)
        assertEquals(2000, geometry.height)
    }

    @Test
    fun `zero usable size returns null geometry`() {
        assertNull(
            ColorDictProtocol.computeGeometry(
                usableWidth = 0,
                usableHeight = 2000,
                wordTop = 100,
                wordBottom = 120,
                topGravity = topGravity,
                bottomGravity = bottomGravity,
            )
        )
        assertNull(
            ColorDictProtocol.computeGeometry(
                usableWidth = 1080,
                usableHeight = 0,
                wordTop = 100,
                wordBottom = 120,
                topGravity = topGravity,
                bottomGravity = bottomGravity,
            )
        )
    }
}
