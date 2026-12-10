package androidx.media3.exoplayer.rtsp.reader;

import androidx.media3.common.C;
import androidx.media3.common.DataReader;
import androidx.media3.common.Format;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.util.ParsableByteArray;
import androidx.media3.exoplayer.rtsp.RtpPayloadFormat;
import androidx.media3.extractor.ExtractorOutput;
import androidx.media3.extractor.SeekMap;
import androidx.media3.extractor.TrackOutput;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Map;
import org.junit.Test;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

public class RtpOpusReaderTest {
    @Test public void firstOrdinaryRtpPacketBecomesAudio() {
        Capture capture = new Capture();
        RtpOpusReader reader = reader(capture);
        byte[] opus = {(byte) 0xf8, (byte) 0xff, (byte) 0xfe};

        reader.onReceivingFirstPacket(90_000, 42);
        reader.consume(new ParsableByteArray(opus), 90_000, 42, false);
        assertArrayEquals(opus, capture.sample);
        assertEquals(0, capture.timeUs);
        assertEquals(2, capture.format.channelCount);
        assertEquals(48_000, capture.format.sampleRate);
        assertEquals(19, capture.format.initializationData.get(0).length);

        reader.consume(new ParsableByteArray(opus), 90_960, 43, false);
        assertEquals(20_000, capture.timeUs);
        reader.seek(12_000, 250_000);
        reader.consume(new ParsableByteArray(opus), 12_960, 44, false);
        assertEquals(270_000, capture.timeUs);
    }

    @Test public void optionalHeadersConfigureDecoderWithoutEmittingAudioSamples() {
        Capture capture = new Capture();
        RtpOpusReader reader = reader(capture);
        byte[] header = ByteBuffer.allocate(19).order(ByteOrder.LITTLE_ENDIAN)
                .put("OpusHead".getBytes(StandardCharsets.US_ASCII)).put((byte) 1).put((byte) 1)
                .putShort((short) 312).putInt(48_000).putShort((short) 0).put((byte) 0).array();
        reader.onReceivingFirstPacket(0, 1);
        reader.consume(new ParsableByteArray(header), 0, 1, false);
        reader.consume(new ParsableByteArray("OpusTags".getBytes(StandardCharsets.US_ASCII)),
                0, 2, false);

        assertEquals(0, capture.count);
        assertEquals(1, capture.format.channelCount);
        assertArrayEquals(header, capture.format.initializationData.get(0));
        assertEquals(6_500_000, ByteBuffer.wrap(capture.format.initializationData.get(1))
                .order(ByteOrder.nativeOrder()).getLong());
    }

    @Test public void skipsAnHoursLongClockJumpAndHandlesRtpWraparound() {
        Capture capture = new Capture();
        RtpOpusReader reader = reader(capture);
        reader.onReceivingFirstPacket(0xffff_ff00L, 1);
        byte[] opus = {(byte) 0xf8, (byte) 0xff, (byte) 0xfe};
        reader.consume(new ParsableByteArray(opus), 0xffff_ff00L, 1, false);
        reader.consume(new ParsableByteArray(opus), 704, 2, false);
        assertEquals(20_000, capture.timeUs);
        reader.consume(new ParsableByteArray(opus), 968_660_000, 3, false);
        assertEquals(40_000, capture.timeUs);
        reader.consume(new ParsableByteArray(opus), 968_660_960, 4, false);
        assertEquals(60_000, capture.timeUs);
    }

    private static RtpOpusReader reader(Capture capture) {
        Format format = new Format.Builder().setSampleMimeType(MimeTypes.AUDIO_OPUS).build();
        RtpOpusReader reader = new RtpOpusReader(new RtpPayloadFormat(
                format, 97, 48_000, Map.of(), RtpPayloadFormat.RTP_MEDIA_OPUS));
        reader.createTracks(new ExtractorOutput() {
            @Override public TrackOutput track(int id, int type) {
                assertEquals(C.TRACK_TYPE_AUDIO, type);
                return capture;
            }
            @Override public void endTracks() {}
            @Override public void seekMap(SeekMap seekMap) {}
        }, 1);
        return reader;
    }

    private static final class Capture implements TrackOutput {
        Format format;
        byte[] sample;
        long timeUs;
        int count;

        @Override public void format(Format value) { format = value; }
        @Override public int sampleData(DataReader input, int length, boolean allowEnd, int part) {
            throw new AssertionError("Expected the RTP packet in memory");
        }
        @Override public void sampleData(ParsableByteArray input, int length, int part) {
            int start = input.getPosition();
            sample = Arrays.copyOfRange(input.getData(), start, start + length);
            input.setPosition(start + length);
        }
        @Override public void sampleMetadata(long timestampUs, int flags, int size, int offset,
                                             CryptoData crypto) {
            assertEquals(sample.length, size);
            timeUs = timestampUs;
            count++;
        }
    }
}
