package io.legado.app.help.readaloud.playback

import android.app.Application
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import splitties.init.injectAsAppCtx

/**
 * N-16 的「停用或卸载」两种状态都要被识别：
 * 卸载（包不在）与停用（包在但 applicationInfo.enabled=false）都判不可用。
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class SystemTtsVoiceCatalogUsabilityTest {

    private val packageName = "com.example.tts.engine"

    @Before fun setUp() {
        RuntimeEnvironment.getApplication().injectAsAppCtx()
    }

    @Test fun `未安装的引擎不可用`() {
        assertFalse(SystemTtsVoiceCatalog.isEngineUsable(packageName))
    }

    @Test fun `已安装且启用的引擎可用`() {
        shadowOf(RuntimeEnvironment.getApplication().packageManager).addPackage(packageName)
        assertTrue(SystemTtsVoiceCatalog.isEngineUsable(packageName))
    }

    @Test fun `已安装但停用的引擎不可用`() {
        val shadow = shadowOf(RuntimeEnvironment.getApplication().packageManager)
        shadow.addPackage(packageName)
        shadow.getInternalMutablePackageInfo(packageName).applicationInfo!!.enabled = false
        assertFalse("停用不是卸载，只查包存在会漏掉这种状态", SystemTtsVoiceCatalog.isEngineUsable(packageName))
    }
}