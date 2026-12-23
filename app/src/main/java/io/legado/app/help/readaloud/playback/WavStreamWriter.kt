package io.legado.app.help.readaloud.playback

import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile

/**
 * 边收边写的 WAV 容器。
 *
 * 打开时先落 44 字节 RIFF 头（`data` 长度先记 0），写入过程只追加 PCM，
 * `close()` 回退到文件头重写真实长度。写入期间文件结构合法但时长为 0，
 * 调用方应在 close 之后才对外暴露该文件。
 */
internal class WavStreamWriter(
    private val file: File,
    private val sampleRate: Int,
) : Closeable {
    private val out = RandomAccessFile(file, "rw").apply {
        setLength(0)
        write(wavHeader(dataBytes = 0, sampleRate = sampleRate))
    }
    private var dataBytes = 0
    private var closed = false

    fun write(pcm: ByteArray) {
        if (pcm.isEmpty()) return
        out.write(pcm)
        dataBytes += pcm.size
    }

    override fun close() {
        if (closed) return
        closed = true
        runCatching {
            out.seek(0)
            out.write(wavHeader(dataBytes = dataBytes, sampleRate = sampleRate))
        }
        out.close()
    }
}

/** 44 字节 WAV 头（单声道 16 位 PCM）。 */
internal fun wavHeader(dataBytes: Int, sampleRate: Int): ByteArray {
    val output = java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN)
    output.put("RIFF".toByteArray()).putInt(36 + dataBytes).put("WAVE".toByteArray())
    output.put("fmt ".toByteArray()).putInt(16).putShort(1.toShort()).putShort(1.toShort())
    output.putInt(sampleRate).putInt(sampleRate * 2).putShort(2.toShort()).putShort(16.toShort())
    output.put("data".toByteArray()).putInt(dataBytes)
    return output.array()
}
