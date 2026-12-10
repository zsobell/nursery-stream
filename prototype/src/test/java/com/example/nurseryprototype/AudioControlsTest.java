package com.example.nurseryprototype;

import java.nio.ByteBuffer;
import org.junit.Test;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class AudioControlsTest {
    @Test public void lockedAudioDefaultsCanBeOverriddenWithoutStoppingPlayback() {
        assertTrue(PlaybackService.shouldPlayAudio(true, false, true));
        assertFalse(PlaybackService.shouldPlayAudio(false, false, false));
        assertFalse(PlaybackService.shouldPlayAudio(false, true, true));
        assertTrue(PlaybackService.shouldPlayAudio(false, true, false));
    }

    @Test public void talkbackPacketPreservesRtpHeaderAndEncodedOpusPayload() {
        byte[] packet = Talkback.rtpPacket(65_537, 960, 0x01020304,
                ByteBuffer.wrap(new byte[]{9, 5, 4}, 1, 2));
        assertArrayEquals(new byte[]{(byte) 0x80, 97, 0, 1, 0, 0, 3, (byte) 0xc0,
                1, 2, 3, 4, 5, 4}, packet);
        assertEquals(24_000, Talkback.opusSampleRate(22_050));
        assertEquals(16_000, Talkback.opusSampleRate(16_000));
    }
}
