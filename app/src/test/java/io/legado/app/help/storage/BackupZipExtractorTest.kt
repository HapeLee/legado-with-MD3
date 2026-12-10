package io.legado.app.help.storage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class BackupZipExtractorTest {

    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun `extracts nested backup files inside target directory`() {
        val zip = zipOf("bookshelf.json" to "[]", "background/bg.png" to "image")
        val target = folder.newFolder("target")

        val files = BackupZipExtractor.extract(ByteArrayInputStream(zip), target)

        assertEquals(2, files.size)
        assertEquals("[]", File(target, "bookshelf.json").readText())
        assertEquals("image", File(target, "background/bg.png").readText())
    }

    @Test
    fun `rejects path traversal before writing outside target`() {
        val zip = zipOf("../outside.txt" to "bad")
        val target = folder.newFolder("target")

        assertThrows(IllegalStateException::class.java) {
            BackupZipExtractor.extract(ByteArrayInputStream(zip), target)
        }
        assertFalse(File(folder.root, "outside.txt").exists())
    }

    @Test
    fun `rejects absolute entry paths`() {
        val zip = zipOf("/absolute.txt" to "bad")
        val target = folder.newFolder("target")

        assertThrows(IllegalStateException::class.java) {
            BackupZipExtractor.extract(ByteArrayInputStream(zip), target)
        }
    }
    @Test
    fun `rejects normalized duplicate entries`() {
        val zip = zipOf("a.txt" to "first", "./a.txt" to "second")
        val target = folder.newFolder("target")

        assertThrows(IllegalStateException::class.java) {
            BackupZipExtractor.extract(ByteArrayInputStream(zip), target)
        }
    }

    @Test
    fun `rejects entries larger than configured limit`() {
        val zip = zipOf("large.txt" to "123456789")
        val target = folder.newFolder("target")

        assertThrows(IllegalStateException::class.java) {
            BackupZipExtractor.extract(
                input = ByteArrayInputStream(zip),
                targetDir = target,
                limits = BackupZipExtractor.Limits(maxEntryBytes = 5),
            )
        }
        assertTrue(File(target, "large.txt").length() <= 5)
    }

    @Test
    fun `rejects non-zip or empty archives`() {
        val target = folder.newFolder("target")

        assertThrows(IllegalStateException::class.java) {
            BackupZipExtractor.extract(ByteArrayInputStream("not a zip".toByteArray()), target)
        }
        assertThrows(IllegalStateException::class.java) {
            BackupZipExtractor.extract(ByteArrayInputStream(zipOf()), target)
        }
    }

    private fun zipOf(vararg entries: Pair<String, String>): ByteArray {
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            entries.forEach { (name, content) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.toByteArray())
                zip.closeEntry()
            }
        }
        return output.toByteArray()
    }
}
