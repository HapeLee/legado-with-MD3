package io.legado.app.help.readaloud.playback

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.AudioProcessor.StreamMetadata
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer

@UnstableApi
internal class SpeechLevelProcessor(@Volatile var enabled: Boolean) : BaseAudioProcessor() {
    private var leveler: SpeechLeveler? = null
    private var tail = ByteArray(0)
    private var tailSize = 0

    // Keep the processor in the chain so switching during playback needs no player rebuild.
    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat =
        if (inputAudioFormat.encoding == C.ENCODING_PCM_16BIT) inputAudioFormat else AudioFormat.NOT_SET

    override fun onFlush(streamMetadata: StreamMetadata) {
        // A seek or a new format may start with a different voice. Start at unity.
        leveler = null
        tailSize = 0
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        // Media3 在首帧前可能传入共享空缓冲区，直接返回以免自拷贝，并保留待拼接的残帧。
        if (!inputBuffer.hasRemaining()) return
        val frameSize = inputAudioFormat.bytesPerFrame
        val output = replaceOutputBuffer(tailSize + inputBuffer.remaining())
        if (tailSize > 0) output.put(tail, 0, tailSize)
        output.put(inputBuffer)
        // A split frame belongs to the next buffer, never to the next stream.
        tailSize = output.position() % frameSize
        if (tailSize > 0) {
            if (tail.size < frameSize) tail = ByteArray(frameSize)
            val end = output.position() - tailSize
            output.position(end)
            output.get(tail, 0, tailSize)
            output.position(end)
        }
        output.flip()
        if (!output.hasRemaining()) return
        if (enabled) {
            val current = leveler ?: SpeechLeveler(
                inputAudioFormat.sampleRate,
                inputAudioFormat.channelCount,
            ).also { leveler = it }
            current.process(output)
        } else if (leveler?.fadeToUnity(output) == true) {
            leveler = null
        }
    }
}
