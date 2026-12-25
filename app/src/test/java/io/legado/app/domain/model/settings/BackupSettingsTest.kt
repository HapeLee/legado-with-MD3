package io.legado.app.domain.model.settings

import org.junit.Assert.assertEquals
import org.junit.Test

class BackupSettingsTest {

    @Test
    fun parseWebDavBackupLimitInput_blankMeansUnlimited() {
        assertEquals(0, parseWebDavBackupLimitInput(""))
        assertEquals(0, parseWebDavBackupLimitInput("   "))
        assertEquals(0, parseWebDavBackupLimitInput("0"))
        assertEquals(3, parseWebDavBackupLimitInput("3"))
        assertEquals(50, parseWebDavBackupLimitInput(" 50 "))
        assertEquals(0, parseWebDavBackupLimitInput("-5"))
        assertEquals(0, parseWebDavBackupLimitInput("abc"))
    }
}