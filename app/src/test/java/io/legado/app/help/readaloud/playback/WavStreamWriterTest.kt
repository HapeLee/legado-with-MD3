package io.legado.app.help.readaloud.playback

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class WavStreamWriterTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun `分块写入与整段包装字节一致`() {
        val pcm = ByteArray(6_000) { (it % 128).toByte() }
        val streamed = File(folder.root, "streamed.wav")
        WavStreamWriter(streamed, 24_000).use { writer ->
            pcm.asList().chunked(500).forEach { writer.write(it.toByteArray()) }
        }
        assertArrayEquals(pcm16MonoToWav(pcm, 24_000), streamed.readBytes())
        assertEquals(44, streamed.readBytes().size - pcm.size)
    }

    @Test
    fun `空数据只留合法头`() {
        val empty = File(folder.root, "empty.wav")
        WavStreamWriter(empty, 24_000).use { }
        assertArrayEquals(pcm16MonoToWav(ByteArray(0), 24_000), empty.readBytes())
    }

    @Test
    fun `写入中头部长度为零，关闭后回填`() {
        val partial = File(folder.root, "partial.wav")
        val writer = WavStreamWriter(partial, 24_000)
        writer.write(ByteArray(1_000))
        val duringWrite = partial.readBytes()
        assertEquals(1_044, duringWrite.size)
        assertEquals(0, duringWrite.copyOfRange(40, 44).decodeInt())
        writer.close()
        assertEquals(1_000, partial.readBytes().copyOfRange(40, 44).decodeInt())
    }

    private fun ByteArray.decodeInt(): Int {
        val bytes = this
        return (bytes[0].toInt() and 0xFF) or
            ((bytes[1].toInt() and 0xFF) shl 8) or
            ((bytes[2].toInt() and 0xFF) shl 16) or
            ((bytes[3].toInt() and 0xFF) shl 24)
    }
}
