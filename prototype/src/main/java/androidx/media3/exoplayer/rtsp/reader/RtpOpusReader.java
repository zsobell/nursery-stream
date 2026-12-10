package androidx.media3.exoplayer.rtsp.reader;

import androidx.media3.common.C;
import androidx.media3.common.util.ParsableByteArray;
import androidx.media3.exoplayer.rtsp.RtpPayloadFormat;
import androidx.media3.extractor.ExtractorOutput;
import androidx.media3.extractor.TrackOutput;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;

/** Adapts RFC 7587 packets to Android's Opus decoder configuration. */
final class RtpOpusReader implements RtpPayloadReader {
    private static final byte[] OPUS_HEAD = {'O', 'p', 'u', 's', 'H', 'e', 'a', 'd'};
    private static final byte[] OPUS_TAGS = {'O', 'p', 'u', 's', 'T', 'a', 'g', 's'};
    private final RtpPayloadFormat payloadFormat;
    private TrackOutput output;
    private long previousTimestamp;
    private long elapsedTicks;
    private long offsetUs;
    private boolean hasTimestamp;
    private int packetStep = 960;

    public RtpOpusReader(RtpPayloadFormat payloadFormat) {
        this.payloadFormat = payloadFormat;
    }

    @Override
    public void createTracks(ExtractorOutput extractor, int trackId) {
        output = extractor.track(trackId, C.TRACK_TYPE_AUDIO);
        setFormat(ByteBuffer.allocate(19).order(ByteOrder.LITTLE_ENDIAN)
                .put(OPUS_HEAD).put((byte) 1).put((byte) 2)
                .putShort((short) 0).putInt(48_000).putShort((short) 0).put((byte) 0).array());
    }

    private void setFormat(byte[] header) {
        int channels = header[9] & 0xff;
        int preSkip = (header[10] & 0xff) | ((header[11] & 0xff) << 8);
        output.format(payloadFormat.format.buildUpon().setChannelCount(channels).setSampleRate(48_000)
                .setInitializationData(Arrays.asList(header,
                        nanos(preSkip * 1_000_000_000L / 48_000), nanos(80_000_000L))).build());
    }

    private static byte[] nanos(long value) {
        return ByteBuffer.allocate(8).order(ByteOrder.nativeOrder()).putLong(value).array();
    }

    @Override
    public void onReceivingFirstPacket(long timestamp, int sequenceNumber) {
        hasTimestamp = false;
    }

    @Override
    public void consume(ParsableByteArray packet, long timestamp, int sequenceNumber, boolean marker) {
        byte[] bytes = packet.getData();
        int start = packet.getPosition();
        int length = packet.bytesLeft();
        if (length == 0) return;
        if (length >= 19 && startsWith(bytes, start, OPUS_HEAD)) {
            setFormat(Arrays.copyOfRange(bytes, start, start + length));
            return;
        }
        if (length >= 8 && startsWith(bytes, start, OPUS_TAGS)) return;
        if (hasTimestamp) {
            // A signed 32-bit delta handles RTP wraparound. Treat a clock reset as a
            // discontinuity and carry on at the preceding packet cadence.
            int delta = (int) (timestamp - previousTimestamp);
            if (delta < 0 || delta > 96_000) delta = packetStep;
            if (delta > 0 && delta <= 5_760) packetStep = delta;
            elapsedTicks += delta;
        }
        previousTimestamp = timestamp;
        hasTimestamp = true;
        long timeUs = offsetUs + elapsedTicks * 1_000_000L / 48_000;
        output.sampleData(packet, length);
        output.sampleMetadata(timeUs, C.BUFFER_FLAG_KEY_FRAME, length, 0, null);
    }

    private static boolean startsWith(byte[] bytes, int start, byte[] prefix) {
        for (int i = 0; i < prefix.length; i++) {
            if (bytes[start + i] != prefix[i]) return false;
        }
        return true;
    }

    @Override
    public void seek(long timestamp, long timeUs) {
        previousTimestamp = timestamp;
        hasTimestamp = true;
        elapsedTicks = 0;
        offsetUs = timeUs;
    }
}
