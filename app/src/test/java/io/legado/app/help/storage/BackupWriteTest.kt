package io.legado.app.help.storage

import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class BackupWriteTest {

    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun automaticBackupChecksRemoteOnlyWhenNeeded() = runBlocking {
        for (configured in listOf(false, true)) {
            assertEquals("local", autoBackupMode("local", configured) { error("不应访问云端") })
        }
        assertEquals("local", autoBackupMode("both", false) { error("不应访问云端") })
        assertEquals("webdav", autoBackupMode("webdav", false) { error("不应复用旧账号结果") })
        assertEquals("both", autoBackupMode("both", true) { false })
        assertEquals("local", autoBackupMode("both", true) { true })
        assertEquals("webdav", autoBackupMode("webdav", true) { false })
        assertEquals(null, autoBackupMode("webdav", true) { true })
    }

    @Test
    fun firstBackupStagesBeforePublishingEvenWithoutRename() = runBlocking {
        for (rename in listOf(true, false)) {
            val target = File(folder.newFolder(), "backup.zip")
            val writes = mutableListOf<File>()
            save(target, rename) { file, _ ->
                writes.add(file)
                if (file == target) assertEquals("new", writes.first().readText())
            }
            assertTrue(writes.first().name.startsWith("pending-"))
            assertOnly(target, "new")
        }
    }

    @Test
    fun replacementWorksWithOrWithoutRename() = runBlocking {
        for (rename in listOf(true, false)) {
            val target = File(folder.newFolder(), "backup.zip").apply { writeText("old") }
            save(target, rename)
            assertOnly(target, "new")
        }
    }

    @Test
    fun failureToPublishRestoresOriginalAndRemovesPendingFile() = runBlocking {
        val target = folder.newFile("backup.zip").apply { writeText("old") }
        val result = runCatching { save(target, failPublish = true) }
        assertTrue(result.isFailure)
        assertOnly(target, "old")
    }

    @Test
    fun incompleteSafetyCopyNeverOverwritesOriginal() = runBlocking {
        val target = folder.newFile("backup.zip").apply { writeText("old") }
        val result = runCatching {
            save(target, rename = false) { file, source ->
                if (source == target) {
                    file.writeText("partial")
                    throw IOException()
                }
            }
        }
        assertTrue(result.isFailure)
        assertOnly(target, "old")
    }

    @Test
    fun cancellationDuringSafetyCopyLeavesOriginalUntouched() = runBlocking {
        val target = folder.newFile("backup.zip").apply { writeText("old") }
        launch {
            save(target, rename = false) { file, source ->
                if (source == target) cancel()
                check(file != target) { "取消后不应覆盖原文件" }
            }
        }.join()
        assertOnly(target, "old")
    }

    @Test
    fun failedOverwriteWithoutRenameRestoresOriginal() = runBlocking {
        val target = folder.newFile("backup.zip").apply { writeText("old") }
        val result = runCatching {
            save(target, rename = false) { file, source ->
                if (file == target && source == null) {
                    file.writeText("partial")
                    throw IOException()
                }
            }
        }
        assertTrue(result.isFailure)
        assertOnly(target, "old")
    }

    @Test
    fun failedRollbackReportsWhereTheOnlyCompleteCopyWasKept() = runBlocking {
        val target = folder.newFile("backup.zip").apply { writeText("old") }
        val result = runCatching {
            save(target, rename = false) { file, _ ->
                if (file == target) {
                    file.writeText("partial")
                    throw IOException()
                }
            }
        }
        val saved = folder.root.listFiles()!!.single { it != target }
        assertEquals("old", saved.readText())
        assertTrue(result.exceptionOrNull()?.message?.contains(saved.name) == true)
    }

    // 模拟 DocumentFile 重命名成功时更新同一文档对象的路径。
    private class Document(var file: File)

    private suspend fun save(
        target: File,
        rename: Boolean = true,
        failPublish: Boolean = false,
        beforeWrite: (File, File?) -> Unit = { _, _ -> }
    ) {
        saveBackupDocument(
            target.name, target.takeIf { it.exists() }?.let(::Document),
            create = { Document(File(target.parentFile, it)) },
            write = { document, source ->
                beforeWrite(document.file, source?.file)
                document.file.writeText(source?.file?.readText() ?: "new")
            },
            rename = { document, name ->
                val destination = File(target.parentFile, name)
                val fail = failPublish && document.file.name.startsWith("pending-")
                (rename && !fail && document.file.renameTo(destination)).also {
                    if (it) document.file = destination
                }
            },
            delete = { it.file.delete() }
        )
    }

    private fun assertOnly(target: File, value: String) {
        assertEquals(listOf(target), target.parentFile!!.listFiles()!!.toList())
        assertEquals(value, target.readText())
    }
}
