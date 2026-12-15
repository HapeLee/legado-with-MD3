package io.legado.app.help.readaloud.playback;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import org.junit.Test;

public class SpeechLevelerTest {
    private static ByteBuffer pcm(int samples) {
        return ByteBuffer.allocate(samples * 2).order(ByteOrder.nativeOrder());
    }

    private static int endLevel(SpeechLeveler leveler, int amplitude) {
        ByteBuffer input = pcm(48000);
        while (input.hasRemaining()) {
            input.putShort((short) amplitude).putShort((short) -amplitude);
        }
        input.flip();
        leveler.process(input);
        return Math.abs((int) input.getShort(input.limit() - 2));
    }

    @Test
    public void convergesAcrossQuietAndLoudVoicesAt24Khz() {
        SpeechLeveler leveler = new SpeechLeveler(24000, 1);
        assertEquals(3600, endLevel(leveler, 1500), 30);
        assertEquals(3600, endLevel(leveler, 12000), 30);
        assertEquals(3600, endLevel(leveler, 1500), 30);
    }

    @Test
    public void ignoresSilenceAndNoiseAndCapsBoost() {
        SpeechLeveler leveler = new SpeechLeveler(24000, 1);
        assertEquals(0, endLevel(leveler, 0));
        assertEquals(80, endLevel(leveler, 80));
        assertTrue(endLevel(leveler, 400) <= 1200);
    }

    @Test
    public void limitsBothChannelsTogetherAfterQuietSpeech() {
        SpeechLeveler leveler = new SpeechLeveler(24000, 2);
        endLevel(leveler, 1200);
        ByteBuffer input = pcm(2);
        input.putShort(Short.MIN_VALUE).putShort((short) 16384).flip();
        leveler.process(input);
        assertEquals(-31000, input.getShort(0));
        assertEquals(15500, input.getShort(2));
    }

    @Test
    public void decoderChunkBoundariesDoNotChangeSamplesOrDuration() {
        ByteBuffer input = pcm(44100);
        while (input.hasRemaining()) {
            input.putShort((short) (2000 * Math.sin(input.position() * 0.07)));
        }
        input.flip();
        ByteBuffer whole = pcm(44100);
        whole.put(input).flip();
        new SpeechLeveler(44100, 1).process(whole);
        input.rewind();
        SpeechLeveler leveler = new SpeechLeveler(44100, 1);
        while (input.position() < input.capacity()) {
            input.limit(Math.min(input.capacity(), input.position() + 514));
            leveler.process(input);
            input.position(input.limit());
        }
        assertArrayEquals(whole.array(), input.array());
    }
}
