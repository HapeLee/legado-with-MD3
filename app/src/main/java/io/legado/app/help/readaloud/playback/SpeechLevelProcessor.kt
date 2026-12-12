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

    // Keep the processor in the chain so switching during playback needs no player rebuild.
    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat =
        if (inputAudioFormat.encoding == C.ENCODING_PCM_16BIT) inputAudioFormat else AudioFormat.NOT_SET

    override fun onFlush(streamMetadata: StreamMetadata) {
        leveler = null
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val output = replaceOutputBuffer(inputBuffer.remaining())
        if (enabled) {
            val current = leveler ?: SpeechLeveler(
                inputAudioFormat.sampleRate,
                inputAudioFormat.channelCount,
            ).also { leveler = it }
            current.process(inputBuffer, output)
        } else {
            leveler = null
            output.put(inputBuffer)
        }
        output.flip()
    }
}
