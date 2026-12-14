package io.legado.app.domain.model.readaloud

import org.junit.Assert.assertEquals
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
}
