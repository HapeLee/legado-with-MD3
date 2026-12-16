package io.legado.app.domain.model.readaloud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 全局倍率在合成端与播放端之间的拆分（播放-5）。
 *
 * 核心约束：两边相乘必须还原全局倍率，否则会听到第三种语速。
 */
class ReadAloudSpeedSplitTest {

    private fun assertRoundTrip(globalRate: Float, part: Float) {
        assertEquals(
            globalRate,
            part * ReadAloudSpeedSplit.playerPart(globalRate, part),
            0.001f,
        )
    }

    @Test
    fun `disabledKeepsEverythingOnPlayerSide`() {
        val part = ReadAloudSpeedSplit.synthesisPart(
            globalRate = 3f,
            enabled = false,
            supportsSynthesisSpeed = true,
        )
        assertEquals(1f, part, 0.001f)
        assertEquals(3f, ReadAloudSpeedSplit.playerPart(3f, part), 0.001f)
        assertRoundTrip(3f, part)
    }

    @Test
    fun `unsupportedProviderKeepsEverythingOnPlayerSide`() {
        val part = ReadAloudSpeedSplit.synthesisPart(
            globalRate = 2.5f,
            enabled = true,
            supportsSynthesisSpeed = false,
        )
        assertEquals(1f, part, 0.001f)
        assertRoundTrip(2.5f, part)
    }

    @Test
    fun `withinSynthesisMaxGoesEntirelyToSynthesis`() {
        val part = ReadAloudSpeedSplit.synthesisPart(
            globalRate = 1.8f,
            enabled = true,
            supportsSynthesisSpeed = true,
        )
        assertEquals(1.8f, part, 0.001f)
        assertEquals(1f, ReadAloudSpeedSplit.playerPart(1.8f, part), 0.001f)
        assertRoundTrip(1.8f, part)
    }

    @Test
    fun `beyondSynthesisMaxSplitsTheRestToPlayer`() {
        val part = ReadAloudSpeedSplit.synthesisPart(
            globalRate = 6f,
            enabled = true,
            supportsSynthesisSpeed = true,
        )
        assertEquals(ReadAloudSpeedSplit.SYNTHESIS_MAX, part, 0.001f)
        assertEquals(3f, ReadAloudSpeedSplit.playerPart(6f, part), 0.001f)
        assertRoundTrip(6f, part)
    }

    @Test
    fun `slowerThanRealTimeIsPassedToSynthesis`() {
        val part = ReadAloudSpeedSplit.synthesisPart(
            globalRate = 0.6f,
            enabled = true,
            supportsSynthesisSpeed = true,
        )
        assertEquals(0.6f, part, 0.001f)
        assertEquals(1f, ReadAloudSpeedSplit.playerPart(0.6f, part), 0.001f)
        assertRoundTrip(0.6f, part)
    }

    @Test
    fun `voiceSpeedTimesRequestedIsClampedByProviderRange`() {
        // 音色自带 1.5×，全局 2×：乘积 3× 被 provider 上界 2× 夹住，实际只生效 2/1.5 倍
        val part = ReadAloudSpeedSplit.synthesisPart(
            globalRate = 2f,
            enabled = true,
            supportsSynthesisSpeed = true,
            voiceSpeed = 1.5f,
            speedRange = 0.5f..2f,
        )
        assertEquals(2f / 1.5f, part, 0.001f)
        assertEquals(1.5f, ReadAloudSpeedSplit.playerPart(2f, part), 0.001f)
        assertRoundTrip(2f, part)
    }

    @Test
    fun `voiceSpeedBelowRangeLowerBoundClampsDown`() {
        // 音色 0.25× 低于 provider 下界 0.5×：实际生效 0.5×，播放端要补偿回 0.5×
        val part = ReadAloudSpeedSplit.synthesisPart(
            globalRate = 1f,
            enabled = true,
            supportsSynthesisSpeed = true,
            voiceSpeed = 0.25f,
            speedRange = 0.5f..2f,
        )
        assertEquals(2f, part, 0.001f)
        assertEquals(0.5f, ReadAloudSpeedSplit.playerPart(1f, part), 0.001f)
        assertRoundTrip(1f, part)
    }

    /** 缓存-1：合成端不承担倍速时，键里不该出现倍率，否则改语速就丢整章缓存。 */
    @Test
    fun `cacheKeySuffixIsEmptyWhenSynthesisStaysAtRealTime`() {
        assertEquals("", ReadAloudSpeedSplit.cacheKeySuffix(1f))
        // 关闭播放-5 或引擎不支持时 synthesisPart 恒为 1×
        val off = ReadAloudSpeedSplit.synthesisPart(3.5f, enabled = false, supportsSynthesisSpeed = true)
        assertEquals("", ReadAloudSpeedSplit.cacheKeySuffix(off))
        val unsupported =
            ReadAloudSpeedSplit.synthesisPart(3.5f, enabled = true, supportsSynthesisSpeed = false)
        assertEquals("", ReadAloudSpeedSplit.cacheKeySuffix(unsupported))
    }

    /** 合成端真的变速时必须进键，且不同倍率互不冲突。 */
    @Test
    fun `cacheKeySuffixDistinguishesRealSynthesisSpeeds`() {
        val slow = ReadAloudSpeedSplit.cacheKeySuffix(0.6f)
        val fast = ReadAloudSpeedSplit.cacheKeySuffix(2f)

        assertTrue(slow.startsWith(":"))
        assertTrue(fast.startsWith(":"))
        assertNotEquals(slow, fast)
        assertEquals(":x0.600", slow)
        assertEquals(":x2.000", fast)
    }
}
