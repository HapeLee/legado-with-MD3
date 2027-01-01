package io.legado.app.utils

import org.junit.Test

class LogUtilsStartupTest {
    @Test
    fun deviceInfoBeforeLoggerAndKoinInitializationIsSkipped() {
        LogUtils.logDeviceInfo()
    }
}
