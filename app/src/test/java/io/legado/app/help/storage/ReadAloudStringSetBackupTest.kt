package io.legado.app.help.storage

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.lang.reflect.InvocationTargetException

/**
 * 朗读配置里的 StringSet（自定义切分标点、纠音表）在备份/恢复往返中不能丢失。
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [26])
class ReadAloudStringSetBackupTest {

    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun `StringSet 经 XML 备份与解析后仍为集合`() {
        val original = linkedSetOf("，", "。；", "a\tb", "\"引号\"", "<>&")
        val xml = buildConfigXml(
            configMap = mapOf("contentSplitSymbols" to original, "plain" to "a<b"),
            keyIsExported = { true },
            encryptPassword = { it },
        )
        assertTrue(xml.contains("<set name=\"contentSplitSymbols\">"))
        assertTrue(xml.contains("<string>&lt;&gt;&amp;</string>"))

        val file = File(folder.root, "config.xml").apply { writeText(xml) }
        val parsed = readXmlToMap(file)

        assertEquals(original, parsed["contentSplitSymbols"])
        assertEquals("a<b", parsed["plain"])

        val normalized = normalizeConfigMap(
            map = parsed,
            keyIsNotIgnore = { true },
            decryptWebDavPassword = { null },
            hasLocalWebDavPassword = false,
        )
        assertEquals(original, normalized["contentSplitSymbols"])
    }

    private fun readXmlToMap(file: File): Map<String, Any?> {
        val method = Restore::class.java.getDeclaredMethod("readXmlToMap", File::class.java)
            .apply { isAccessible = true }
        return try {
            @Suppress("UNCHECKED_CAST")
            method.invoke(Restore, file) as Map<String, Any?>
        } catch (e: InvocationTargetException) {
            throw e.targetException
        }
    }
}