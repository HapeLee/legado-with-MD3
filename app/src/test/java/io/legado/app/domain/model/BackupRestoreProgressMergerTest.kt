package io.legado.app.domain.model

import org.junit.Assert.assertEquals
import org.junit.Test

class BackupRestoreProgressMergerTest {

    @Test
    fun `different operation ids are isolated`() {
        val previous = BackupRestoreProgress(
            operationId = "old",
            stage = BackupRestoreStage.EXPORT_DATABASE,
            current = 3,
            total = 8,
        )
        val incoming = BackupRestoreProgress(
            operationId = "new",
            stage = BackupRestoreStage.PREPARE,
        )

        val merged = BackupRestoreProgressMerger.merge(previous, incoming)

        assertEquals("new", merged.operationId)
        assertEquals(0, merged.current)
        assertEquals(0, merged.total)
    }

    @Test
    fun `same operation keeps cumulative totals when a stage has no reliable total`() {
        val previous = BackupRestoreProgress(
            operationId = "same",
            stage = BackupRestoreStage.RESTORE_DATABASE,
            current = 4,
            total = 9,
            warnings = 1,
            failures = 2,
        )
        val incoming = BackupRestoreProgress(
            operationId = "same",
            stage = BackupRestoreStage.RESTORE_CONFIG,
            warnings = 2,
            failures = 1,
        )

        val merged = BackupRestoreProgressMerger.merge(previous, incoming)

        assertEquals(BackupRestoreStage.RESTORE_CONFIG, merged.stage)
        assertEquals(4, merged.current)
        assertEquals(9, merged.total)
        assertEquals(2, merged.warnings)
        assertEquals(2, merged.failures)
    }

    @Test
    fun `same operation keeps cumulative warnings and failures monotonic when incoming has total`() {
        val previous = BackupRestoreProgress(
            operationId = "same",
            stage = BackupRestoreStage.RESTORE_DATABASE,
            current = 2,
            total = 5,
            warnings = 3,
            failures = 1,
        )
        val incoming = BackupRestoreProgress(
            operationId = "same",
            stage = BackupRestoreStage.REFRESH_RUNTIME,
            current = 5,
            total = 5,
            warnings = 1,
            failures = 0,
        )

        val merged = BackupRestoreProgressMerger.merge(previous, incoming)

        assertEquals(BackupRestoreStage.REFRESH_RUNTIME, merged.stage)
        assertEquals(5, merged.current)
        assertEquals(5, merged.total)
        assertEquals(3, merged.warnings)
        assertEquals(1, merged.failures)
    }
}
