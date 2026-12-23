package io.legado.app.domain.model.readaloud

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 播放倍速上限叠加逻辑（播放-4）。
 *
 * 上限只收窄不放大：用户设 9× 不能让 8.0× 的 ExoPlayer 链路跑到 9×，
 * 否则界面显示的倍率与实际出声又对不上。
 */
class ReadAloudSpeedCapTest {

    @Test
    fun `zeroCapKeepsChainLimit`() {
        assertEquals(8.0f, ReadAloudSpeedLimit.cap(8.0f, 0f), 0.001f)
        assertEquals(8.5f, ReadAloudSpeedLimit.cap(8.5f, 0f), 0.001f)
    }

    @Test
    fun `userCapBelowChainLimitWins`() {
        assertEquals(2.0f, ReadAloudSpeedLimit.cap(8.0f, 2.0f), 0.001f)
    }

    @Test
    fun `userCapAboveChainLimitIsIgnored`() {
        assertEquals(8.0f, ReadAloudSpeedLimit.cap(8.0f, 12.0f), 0.001f)
    }

    @Test
    fun `negativeCapFallsBackToChainLimit`() {
        assertEquals(8.5f, ReadAloudSpeedLimit.cap(8.5f, -1f), 0.001f)
    }

    @Test
    fun `clampRateCapsActualRateAtUserCap`() {
        assertEquals(2.0f, ReadAloudSpeedLimit.clampRate(8.5f, 2.0f), 0.001f)
        assertEquals(3.0f, ReadAloudSpeedLimit.clampRate(3.0f, 8.0f), 0.001f)
        assertEquals(8.5f, ReadAloudSpeedLimit.clampRate(8.5f, 0f), 0.001f)
    }

    @Test
    fun `positive cap below minimum clamps to half speed`() {
        assertEquals(0.5f, ReadAloudSpeedLimit.normalizeCap(0.1f), 0.001f)
        assertEquals(0.5f, ReadAloudSpeedLimit.normalizeCap(0.5f), 0.001f)
        assertEquals(0f, ReadAloudSpeedLimit.normalizeCap(0f), 0.001f)
        assertEquals(0.5f, ReadAloudSpeedLimit.cap(8f, 0.1f), 0.001f)
        assertEquals(0.5f, ReadAloudSpeedLimit.clampRate(2f, 0.1f), 0.001f)
    }

    @Test
    fun `systemTtsMaxMatchesEngineCeiling`() {
        assertEquals(4.0f, ReadAloudSpeedLimit.SYSTEM_TTS_MAX, 0.001f)
        assertEquals(35, ReadAloudSpeedLimit.sliderMax(ReadAloudSpeedLimit.SYSTEM_TTS_MAX))
    }

    @Test
    fun `sliderMaxMatchesCapForWholeRange`() {
        // 上限滑块按 0.1× 刻度存，换算回滑杆档位必须能对齐（8.5× → 80）
        assertEquals(80, ReadAloudSpeedLimit.sliderMax(8.5f))
        assertEquals(75, ReadAloudSpeedLimit.sliderMax(8.0f))
        assertEquals(15, ReadAloudSpeedLimit.sliderMax(2.0f))
    }
}
