package io.legado.app.help.readaloud.playback

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.AudioProcessor.StreamMetadata
import androidx.media3.common.util.UnstableApi
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

@UnstableApi
class SpeechLevelProcessorTest {
    private val processor = SpeechLevelProcessor(enabled = false)

    private fun configure(rate: Int = 24000, channels: Int = 1) {
        processor.configure(AudioFormat(rate, channels, C.ENCODING_PCM_16BIT))
        processor.flush(StreamMetadata.DEFAULT)
    }

    private fun feed(bytes: ByteArray): ByteArray {
        val input = ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder())
        input.put(bytes).flip()
        processor.queueInput(input)
        assertFalse(input.hasRemaining())
        val output = processor.output
        return ByteArray(output.remaining()).also { output.get(it) }
    }

    private fun play(samples: Int, amplitude: Int = 12000): ShortArray {
        val pcm = ByteBuffer.allocate(samples * 2).order(ByteOrder.nativeOrder())
        repeat(samples) { pcm.putShort(amplitude.toShort()) }
        val result = ByteBuffer.wrap(feed(pcm.array())).order(ByteOrder.nativeOrder())
        return ShortArray(samples).also { result.asShortBuffer().get(it) }
    }

    @Test
    fun sharedEmptyInputBeforeFirstFrameAndBetweenPartialFramesIsIgnored() {
        configure()
        // 首次取输出时 Media3 传入共享空缓冲区，另建零长度缓冲区无法复现自拷贝。
        processor.queueInput(AudioProcessor.EMPTY_BUFFER)
        assertFalse(processor.output.hasRemaining())

        assertTrue(feed(byteArrayOf(1)).isEmpty())
        processor.queueInput(AudioProcessor.EMPTY_BUFFER)
        assertFalse(processor.output.hasRemaining())
        assertArrayEquals(byteArrayOf(1, 2), feed(byteArrayOf(2)))
    }

    @Test
    fun disabledPassesThroughAndNonPcm16IsInactive() {
        configure()
        val bytes = ByteArray(2048) { it.toByte() }
        assertArrayEquals(bytes, feed(bytes))
        processor.enabled = true
        assertEquals(AudioFormat.NOT_SET, processor.configure(AudioFormat(48000, 2, C.ENCODING_PCM_FLOAT)))
        assertFalse(processor.isActive)
    }

    @Test
    fun switchingOffReturnsToUnityOverTwentyMillisecondsAcrossBuffers() {
        configure()
        processor.enabled = true
        val settled = play(24000).last().toInt()
        assertEquals(3600, settled)
        processor.enabled = false
        val ramp = play(160) + play(320)
        assertTrue(ramp.first().toInt() in settled..settled + 20)
        assertTrue((1 until ramp.size).all { ramp[it] - ramp[it - 1] in 0..20 })
        assertEquals(12000, ramp.last().toInt())
        assertEquals(12000, play(1).single().toInt())
    }

    @Test
    fun loudStereoTransientDuringFadeKeepsBothChannelsInRange() {
        configure(channels = 2)
        processor.enabled = true
        assertTrue(play(48000, 1200).last() > 3000)
        processor.enabled = false
        val frame = ByteBuffer.allocate(4).order(ByteOrder.nativeOrder())
        frame.putShort(Short.MIN_VALUE).putShort(16384)
        assertArrayEquals(frame.array(), feed(frame.array()))
    }

    @Test
    fun splitStereoFramesMatchContiguousInput() {
        processor.enabled = true
        configure(channels = 2)
        val bytes = ByteArray(16000) { it.toByte() }
        val expected = feed(bytes)
        processor.flush(StreamMetadata.DEFAULT)
        val first = feed(bytes.copyOfRange(0, 8001))
        assertEquals(8000, first.size)
        assertTrue(feed(bytes.copyOfRange(8001, 8003)).isEmpty())
        assertArrayEquals(expected, first + feed(bytes.copyOfRange(8003, bytes.size)))
    }

    @Test
    fun flushDiscardsPartialFrameAndStartsNewFormatAtUnity() {
        processor.enabled = true
        configure()
        assertEquals(3600, play(24000).last().toInt())
        assertTrue(feed(byteArrayOf(42)).isEmpty())
        configure(rate = 48000, channels = 2)
        assertArrayEquals(shortArrayOf(12000, 12000), play(2))
    }
}
