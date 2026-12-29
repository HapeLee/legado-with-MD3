package io.legado.app.ui.dict

import android.app.Application
import android.content.Intent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class ColorDictProtocolIntentTest {

    private val app = ColorDictApp(
        label = "Test Dict",
        packageName = "com.example.dict",
        className = "com.example.dict.Main",
        action = ColorDictProtocol.ACTION_SEARCH,
        icon = null,
    )

    @Test
    fun `search intent carries query and geometry extras`() {
        val geometry = ColorDictGeometry(gravity = 48, height = 700, width = 1080)

        val intent = ColorDictProtocol.buildSearchIntent(app, "hello", geometry)

        assertEquals(ColorDictProtocol.ACTION_SEARCH, intent.action)
        assertEquals("com.example.dict", intent.component?.packageName)
        assertEquals("com.example.dict.Main", intent.component?.className)
        assertEquals("hello", intent.getStringExtra("EXTRA_QUERY"))
        assertFalse(intent.getBooleanExtra("EXTRA_FULLSCREEN", true))
        assertEquals(48, intent.getIntExtra("EXTRA_GRAVITY", -1))
        assertEquals(700, intent.getIntExtra("EXTRA_HEIGHT", -1))
        assertEquals(1080, intent.getIntExtra("EXTRA_WIDTH", -1))
        assertEquals(4, intent.getIntExtra("EXTRA_MARGIN_LEFT", -1))
        assertEquals(4, intent.getIntExtra("EXTRA_MARGIN_TOP", -1))
        assertEquals(4, intent.getIntExtra("EXTRA_MARGIN_RIGHT", -1))
        assertEquals(4, intent.getIntExtra("EXTRA_MARGIN_BOTTOM", -1))
    }

    @Test
    fun `search intent without geometry omits geometry extras`() {
        val intent = ColorDictProtocol.buildSearchIntent(app, "hello", null)

        assertEquals("hello", intent.getStringExtra("EXTRA_QUERY"))
        assertFalse(intent.hasExtra("EXTRA_GRAVITY"))
        assertFalse(intent.hasExtra("EXTRA_HEIGHT"))
        assertFalse(intent.hasExtra("EXTRA_WIDTH"))
        assertFalse(intent.hasExtra("EXTRA_MARGIN_LEFT"))
        assertNull(intent.extras?.get("EXTRA_GRAVITY"))
    }

    @Test
    fun `golden dict action is preserved`() {
        val golden = app.copy(action = ColorDictProtocol.ACTION_GOLDENDICT_SEARCH)

        val intent = ColorDictProtocol.buildSearchIntent(golden, "world", null)

        assertEquals(ColorDictProtocol.ACTION_GOLDENDICT_SEARCH, intent.action)
        assertTrue(intent.hasExtra("EXTRA_QUERY"))
    }
}
