package io.legado.app.help.storage

import io.legado.app.domain.model.BackupConfigKeyStatus
import org.junit.Assert.assertEquals
import org.junit.Test

class BackupConfigIntegrityCheckerTest {

    @Test
    fun `statuses are mutually exclusive and missing required keys are visible`() {
        val report = BackupConfigIntegrityChecker.check(
            snapshotKeys = setOf("written", "ignored", "unsupported", "failed"),
            written = setOf("written", "ignored"),
            ignored = setOf("ignored", "failed"),
            unsupported = setOf("unsupported", "failed"),
            failed = setOf("failed"),
            requiredKeys = setOf("written", "notSet", "default"),
            defaultKeys = setOf("default"),
        )

        assertEquals(BackupConfigKeyStatus.WRITTEN, report.statuses["written"])
        assertEquals(BackupConfigKeyStatus.IGNORED, report.statuses["ignored"])
        assertEquals(BackupConfigKeyStatus.UNSUPPORTED, report.statuses["unsupported"])
        assertEquals(BackupConfigKeyStatus.WRITE_FAILED, report.statuses["failed"])
        assertEquals(BackupConfigKeyStatus.NOT_SET, report.statuses["notSet"])
        assertEquals(BackupConfigKeyStatus.DEFAULT, report.statuses["default"])
    }
}
