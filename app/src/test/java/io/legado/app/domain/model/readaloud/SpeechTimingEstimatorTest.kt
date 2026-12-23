package io.legado.app.domain.model.readaloud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechTimingEstimatorTest {

    @Test
    fun `pure cjk text falls back to character ratio`() {
        assertEquals(0, SpeechTimingEstimator.permilleAt("前面后面", 0))
        assertEquals(500, SpeechTimingEstimator.permilleAt("前面后面", 2))
        assertEquals(1000, SpeechTimingEstimator.permilleAt("前面后面", 4))
    }

    @Test
    fun `latin letters weigh less than cjk characters`() {
        // 10 个字母（5.0）+ 3 个汉字（3.0）：按字符占比是 769，按时长加权是 625。
        val text = "abcdefghij中文汉"
        val permille = SpeechTimingEstimator.permilleAt(text, 10)

        assertEquals(625, permille)
        assertTrue(permille < 1000 * 10 / text.length)
    }

    @Test
    fun `empty text reports fully spoken`() {
        assertEquals(1000, SpeechTimingEstimator.permilleAt("", 3))
    }

    @Test
    fun `estimate scales with speed and never drops below the floor`() {
        val text = "一个字".repeat(10)
        val slow = SpeechTimingEstimator.estimateMs(text, 1f)
        val fast = SpeechTimingEstimator.estimateMs(text, 2f)

        assertTrue(slow > fast)
        assertEquals(SpeechTimingEstimator.MIN_ESTIMATED_MS, SpeechTimingEstimator.estimateMs("字", 100f))
    }
}
