package io.legado.app.help.readaloud.playback;

import java.nio.ByteBuffer;

/** Streaming PCM16 speech AGC. Analysis follows audio time, independent of decoder buffer size. */
final class SpeechLeveler {
    private static final double TARGET_RMS = 3600; // roughly -19 dBFS
    private static final double NOISE_GATE = 180;
    private static final double MAX_GAIN = 3;
    private static final double PEAK_LIMIT = 31000;

    private final int channels;
    private final int windowFrames;
    private final double attack;
    private final double release;
    private double gain = 1;
    private double target = 1;
    private long energy;
    private int frames;
    private int fadeFramesLeft;

    SpeechLeveler(int sampleRate, int channels) {
        this.channels = channels;
        windowFrames = Math.max(1, sampleRate / 50); // 20 ms
        attack = 1 - Math.exp(-1.0 / (sampleRate * 0.025));
        release = 1 - Math.exp(-1.0 / (sampleRate * 0.4));
    }

    // Work in-place on the processor's output, leaving the decoder's buffer untouched.
    void process(ByteBuffer pcm) {
        fadeFramesLeft = windowFrames;
        int frameBytes = channels * Short.BYTES;
        for (int start = pcm.position(); start <= pcm.limit() - frameBytes; start += frameBytes) {
            int peak = 0;
            for (int channel = 0; channel < channels; channel++) {
                int sample = pcm.getShort(start + channel * Short.BYTES);
                peak = Math.max(peak, Math.abs(sample));
                energy += sample * sample;
            }
            if (++frames == windowFrames) {
                double rms = Math.sqrt((double) energy / (channels * frames));
                // Never chase silence. Ease back to unity in long pauses.
                target = rms < NOISE_GATE ? 1 : Math.min(MAX_GAIN, TARGET_RMS / rms);
                frames = 0;
                energy = 0;
            }

            // A shared gain preserves the stereo image. Limit transients before narrowing to PCM16.
            gain += (target - gain) * (target < gain ? attack : release);
            if (peak * gain > PEAK_LIMIT) {
                gain = PEAK_LIMIT / peak;
            }
            applyGain(pcm, start);
        }
    }

    /** Return to unity over one 20 ms window, even when split across decoder buffers. */
    boolean fadeToUnity(ByteBuffer pcm) {
        frames = 0;
        energy = 0;
        target = 1;
        int frameBytes = channels * Short.BYTES;
        for (int start = pcm.position(); start <= pcm.limit() - frameBytes; start += frameBytes) {
            if (fadeFramesLeft == 0) break;
            gain += (1 - gain) / fadeFramesLeft;
            fadeFramesLeft--;
            // A loud transient can arrive while ramping down from a boosted voice.
            // Keep the same gain on both channels and allow full-scale samples at unity.
            if (gain > 1) {
                for (int channel = 0; channel < channels; channel++) {
                    int sample = pcm.getShort(start + channel * Short.BYTES);
                    if (Math.abs(sample) * gain > PEAK_LIMIT) {
                        gain = Math.max(1, PEAK_LIMIT / Math.abs(sample));
                    }
                }
            }
            applyGain(pcm, start);
        }
        return fadeFramesLeft == 0;
    }

    private void applyGain(ByteBuffer pcm, int start) {
        for (int channel = 0; channel < channels; channel++) {
            int offset = start + channel * Short.BYTES;
            pcm.putShort(offset, (short) Math.round(pcm.getShort(offset) * gain));
        }
    }
}
