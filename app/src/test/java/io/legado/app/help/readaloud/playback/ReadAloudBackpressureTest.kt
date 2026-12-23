package io.legado.app.help.readaloud.playback

import org.junit.Assert.assertEquals
import org.junit.Test

class ReadAloudBackpressureTest {
    @Test
    fun `容量是并发数的两倍`() {
        assertEquals(6, ReadAloudBackpressure.queueCapacity(3))
        assertEquals(2, ReadAloudBackpressure.queueCapacity(1))
    }

    @Test
    fun `并发数夹断在 1 到 8`() {
        assertEquals(1, ReadAloudBackpressure.consumerCount(0))
        assertEquals(1, ReadAloudBackpressure.consumerCount(-3))
        assertEquals(8, ReadAloudBackpressure.consumerCount(20))
        assertEquals(5, ReadAloudBackpressure.consumerCount(5))
    }

    @Test
    fun `越界并发数的容量同样有界`() {
        assertEquals(2, ReadAloudBackpressure.queueCapacity(0))
        assertEquals(16, ReadAloudBackpressure.queueCapacity(99))
    }
}
