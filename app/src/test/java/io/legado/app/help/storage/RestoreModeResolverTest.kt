package io.legado.app.help.storage

import io.legado.app.domain.model.RestoreMode
import org.junit.Assert.assertEquals
import org.junit.Test

class RestoreModeResolverTest {

    @Test
    fun `global merge and application-first modes apply to every category`() {
        assertEquals(
            RestoreMode.USE_BACKUP,
            RestoreModeResolver.resolve(RestoreMode.USE_BACKUP, "bookSource", emptyMap()),
        )
        assertEquals(
            RestoreMode.KEEP_APPLICATION,
            RestoreModeResolver.resolve(RestoreMode.KEEP_APPLICATION, "bookSource", emptyMap()),
        )
    }

    @Test
    fun `global clear mode overrides category choices`() {
        assertEquals(
            RestoreMode.CLEAR_THEN_RESTORE,
            RestoreModeResolver.resolve(
                RestoreMode.CLEAR_THEN_RESTORE,
                "bookSource",
                mapOf("bookSource" to RestoreMode.USE_BACKUP),
            ),
        )
    }

    @Test
    fun `category mode supports application-first and backup-first`() {
        assertEquals(
            RestoreMode.KEEP_APPLICATION,
            RestoreModeResolver.resolve(
                RestoreMode.BY_CATEGORY,
                "bookSource",
                mapOf("bookSource" to RestoreMode.KEEP_APPLICATION),
            ),
        )
        assertEquals(
            RestoreMode.USE_BACKUP,
            RestoreModeResolver.resolve(
                RestoreMode.BY_CATEGORY,
                "bookSource",
                mapOf("bookSource" to RestoreMode.USE_BACKUP),
            ),
        )
    }

    @Test
    fun `custom category defaults to application-first and rejects clear`() {
        assertEquals(
            RestoreMode.KEEP_APPLICATION,
            RestoreModeResolver.resolve(RestoreMode.BY_CATEGORY, "bookSource", emptyMap()),
        )
        assertEquals(
            RestoreMode.KEEP_APPLICATION,
            RestoreModeResolver.resolve(
                RestoreMode.BY_CATEGORY,
                "bookSource",
                mapOf("bookSource" to RestoreMode.CLEAR_THEN_RESTORE),
            ),
        )
    }
}
