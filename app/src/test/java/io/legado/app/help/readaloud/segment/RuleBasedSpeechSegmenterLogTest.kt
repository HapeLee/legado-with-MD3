package io.legado.app.help.readaloud.segment

import android.app.Application
import io.legado.app.constant.AppLog
import io.legado.app.domain.model.readaloud.CanonicalSpeechParagraph
import io.legado.app.domain.model.readaloud.SpeechRuleReason
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 文本-4 的运行期出口：分段器默认把判定依据写进 [AppLog]。
 *
 * `RuleBasedSpeechSegmenterTest` 是纯 JVM 测试，`android.util.Log` 未实现，那里必须把
 * [RuleBasedSpeechSegmenter.reasonSink] 置空；这里用 Robolectric 跑真实通道，
 * 确认装配没断、朗读日志页能读到那条汇总。
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [33])
class RuleBasedSpeechSegmenterLogTest {

    @Before
    fun reset() {
        AppLog.clear()
        RuleBasedSpeechSegmenter.reasonSink = { AppLog.put(it) }
    }

    @After
    fun restore() {
        RuleBasedSpeechSegmenter.reasonSink = { AppLog.put(it) }
        AppLog.clear()
    }

    @Test
    fun `reason summary reaches the app log`() {
        RuleBasedSpeechSegmenter.segment(
            listOf(
                CanonicalSpeechParagraph(0, "张三停下脚步。“你终于来了！”他看向门口。", 0),
            )
        )

        val line = AppLog.logs.firstOrNull { it.second.startsWith("朗读角色判定依据") }
        assertTrue(AppLog.logs.toString(), line != null)
        val message = line!!.second
        assertTrue(message, message.contains("共 3 段"))
        assertTrue(message, message.contains("${SpeechRuleReason.QUOTE_LONG}×1"))
        assertTrue(message, message.contains("${SpeechRuleReason.FALLBACK}×2"))
    }

    /** 空章节不该刷一条「共 0 段」。 */
    @Test
    fun `empty chapter writes nothing`() {
        RuleBasedSpeechSegmenter.segment(emptyList())

        assertEquals(0, AppLog.logs.count { it.second.startsWith("朗读角色判定依据") })
    }
}
