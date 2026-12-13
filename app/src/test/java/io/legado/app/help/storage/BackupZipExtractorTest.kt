package io.legado.app.help.storage

import kotlinx.coroutines.CancellationException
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

    @Test
    fun `rejects backslash traversal, drive prefix, case-insensitive duplicates, and entry or total limits`() {
        val target = folder.newFolder("target")

        listOf("..\\outside.txt", "C:\\evil.txt", "D:relative.txt").forEach { entry ->
            assertThrows(IllegalStateException::class.java) {
                BackupZipExtractor.extract(ByteArrayInputStream(zipOf(entry to "bad")), target)
            }
        }

        assertThrows(IllegalStateException::class.java) {
            BackupZipExtractor.extract(
                ByteArrayInputStream(zipOf("A.txt" to "1", "a.txt" to "2")),
                target,
            )
        }

        assertThrows(IllegalStateException::class.java) {
            BackupZipExtractor.extract(
                input = ByteArrayInputStream(zipOf("1.txt" to "1", "2.txt" to "2", "3.txt" to "3")),
                targetDir = target,
                limits = BackupZipExtractor.Limits(maxEntryCount = 2),
            )
        }

        assertThrows(IllegalStateException::class.java) {
            BackupZipExtractor.extract(
                input = ByteArrayInputStream(zipOf("1.txt" to "1234", "2.txt" to "5678")),
                targetDir = target,
                limits = BackupZipExtractor.Limits(maxEntryBytes = 10, maxTotalBytes = 6),
            )
        }
    }

    @Test
    fun `filter extracts matching entries only and validate checks zip without writing files`() {
        val target = folder.newFolder("filtered")
        val validZip = zipOf("bookshelf.json" to "[]", "background/bg.png" to "img")

        val extracted = BackupZipExtractor.extract(
            input = ByteArrayInputStream(validZip),
            targetDir = target,
            filter = { it == "bookshelf.json" },
        )

        assertEquals(1, extracted.size)
        assertTrue(File(target, "bookshelf.json").isFile)
        assertFalse(File(target, "background/bg.png").exists())

        assertTrue(BackupZipExtractor.validate(ByteArrayInputStream(validZip)))
        assertFalse(BackupZipExtractor.validate(ByteArrayInputStream(zipOf("../bad.txt" to "x"))))
        assertFalse(BackupZipExtractor.validate(ByteArrayInputStream(zipOf())))
    }

    @Test
    fun `extract and validate propagate CancellationException when cancelled`() {
        val zip = zipOf("bookshelf.json" to "[]", "bookmark.json" to "[]")
        val target = folder.newFolder("cancelled")

        var extractChecks = 0
        assertThrows(CancellationException::class.java) {
            BackupZipExtractor.extract(
                input = ByteArrayInputStream(zip),
                targetDir = target,
                checkCancelled = {
                    if (++extractChecks >= 2) throw CancellationException("cancelled")
                },
            )
        }

        var validateChecks = 0
        assertThrows(CancellationException::class.java) {
            BackupZipExtractor.validate(
                input = ByteArrayInputStream(zip),
                checkCancelled = {
                    if (++validateChecks >= 2) throw CancellationException("cancelled")
                },
            )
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
