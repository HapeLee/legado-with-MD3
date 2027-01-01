package io.legado.app.help

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppWebDavBackupPolicyTest {

    private fun entry(name: String, time: Long) = WebDavBackupEntry(name, time)

    @Test
    fun limitZero_disablesCleanup() {
        val backups = listOf(
            entry("backup2026-12-20.zip", 20),
            entry("backup2026-12-21.zip", 30),
        )
        assertTrue(selectWebDavBackupDeleteNames(backups, "backup2026-12-22.zip", 0).isEmpty())
        assertTrue(selectWebDavBackupDeleteNames(backups, "backup2026-12-22.zip", -1).isEmpty())
    }

    @Test
    fun keepsUploadedBackup_andNewestRemainingUntilLimit() {
        val backups = listOf(
            entry("backup2026-12-21.zip", 100),
            entry("backup2026-12-20.zip", 90),
            entry("backup2026-12-19.zip", 80),
            entry("backup2026-12-18.zip", 70),
        )
        // 刚上传的文件即使时间戳还没出现在列表里，也必须保留；其余取最新的两个。
        val deleted = selectWebDavBackupDeleteNames(
            backups = backups,
            keepName = "backup2026-12-22.zip",
            limit = 3,
        )
        assertEquals(
            listOf("backup2026-12-19.zip", "backup2026-12-18.zip"),
            deleted,
        )
    }

    @Test
    fun limitOne_keepsOnlyUploadedBackup() {
        val backups = listOf(
            entry("backup2026-12-21.zip", 100),
            entry("backup2026-12-20.zip", 90),
        )
        assertEquals(
            listOf("backup2026-12-21.zip", "backup2026-12-20.zip"),
            selectWebDavBackupDeleteNames(backups, "backup2026-12-22.zip", 1),
        )
    }

    @Test
    fun sortsByModifyTimeDescending_thenNameDescending() {
        val backups = listOf(
            entry("backup2026-12-18.zip", 50),
            entry("backup2026-12-20.zip", 80),
            entry("backup2026-12-19.zip", 80),
            entry("backup2026-12-21.zip", 90),
        )
        // 时间相同（80）时，按名称降序保留 backup2026-12-20.zip，删除 backup2026-12-19.zip。
        val deleted = selectWebDavBackupDeleteNames(
            backups = backups,
            keepName = "backup2026-12-22.zip",
            limit = 3,
        )
        assertEquals(listOf("backup2026-12-19.zip", "backup2026-12-18.zip"), deleted)
    }

    @Test
    fun limitLargerThanExisting_deletesNothing() {
        val backups = listOf(
            entry("backup2026-12-21.zip", 100),
            entry("backup2026-12-20.zip", 90),
        )
        assertTrue(selectWebDavBackupDeleteNames(backups, "backup2026-12-22.zip", 10).isEmpty())
        assertTrue(selectWebDavBackupDeleteNames(backups, "backup2026-12-22.zip", Int.MAX_VALUE).isEmpty())
    }

    @Test
    fun cloudBackupList_acceptsVisibleZipRegardlessOfDeviceSuffix() {
        assertTrue(isWebDavRestorableBackupName("backup2026-12-23-设备A.zip"))
        assertTrue(isWebDavRestorableBackupName("backup2026-12-23-设备B.zip"))
        assertTrue(isWebDavRestorableBackupName("backup2026-12-23.zip"))
        assertTrue(isWebDavRestorableBackupName("本机手动备份.zip"))
        assertTrue(isWebDavRestorableBackupName("Backup-UPPER.ZIP"))
        assertFalse(isWebDavRestorableBackupName("bookProgress", isDir = true))
        assertFalse(isWebDavRestorableBackupName(".DS_Store"))
        assertFalse(isWebDavRestorableBackupName(".hidden.zip"))
        assertFalse(isWebDavRestorableBackupName("notes.txt"))
        assertFalse(isWebDavRestorableBackupName("backup.zip.png"))
        assertFalse(isWebDavRestorableBackupName("   "))
    }

    @Test
    fun autoRestoreOnlyTreatsBackupArchivesAsCandidates() {
        assertTrue(isWebDavBackupArchiveName("backup2026-12-23-设备A.zip"))
        assertTrue(isWebDavBackupArchiveName("Backup-UPPER.ZIP"))
        assertFalse(isWebDavBackupArchiveName("说明.txt"))
        assertFalse(isWebDavBackupArchiveName("本机手动备份.zip"))
        assertFalse(isWebDavBackupArchiveName("backup2026-12-23-设备A.zip", isDir = true))
    }

    @Test
    fun deviceScopeSeparatesOtherDevicesAndPlainBackups() {
        assertEquals("-设备A", webDavBackupDeviceScope("backup2026-12-23-设备A.zip"))
        assertEquals("-设备B", webDavBackupDeviceScope("backup2026-12-23-设备B.zip"))
        assertEquals(null, webDavBackupDeviceScope("backup2026-12-23.zip"))
        assertEquals(null, webDavBackupDeviceScope("backup2026-12-23-   .zip"))
        assertEquals(null, webDavBackupDeviceScope("backupxxxx-xx-xx-A.zip"))
        assertEquals(null, webDavBackupDeviceScope("backup.zip"))
        assertEquals(null, webDavBackupDeviceScope("说明.txt"))
    }
}
