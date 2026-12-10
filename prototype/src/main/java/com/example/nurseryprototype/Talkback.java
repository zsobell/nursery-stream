package com.example.nurseryprototype;

import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaCodec;
import android.media.MediaFormat;
import android.media.MediaRecorder;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import org.json.JSONObject;
import org.json.JSONArray;

import java.io.InputStream;
import java.io.ByteArrayOutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.List;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

/** A foreground-only microphone session. No camera credentials or audio enter the logs. */
final class Talkback {
    private static final int CLOCK_RATE = 48_000;
    private static final int FRAME_US = 20_000;
    private static final int PAYLOAD_TYPE = 97;
    private static final SecureRandom RANDOM = new SecureRandom();
    private final Handler main = new Handler(Looper.getMainLooper());
    private Session active;

    record Config(String host, String cameraId, String apiKey, String fingerprint) {}
    record Camera(String id, String name) {}
    private record Destination(URI uri, int sampleRate) {}
    interface Listener { void onStatus(boolean active, String message); }

    void start(Config config, Listener listener) {
        stop();
        Session session = new Session();
        active = session;
        new Thread(() -> {
            String result = "Talk stopped";
            try {
                Destination target = negotiate(config);
                if (!session.stopped) sendAudio(session, target, () -> main.post(() -> {
                    if (active == session) listener.onStatus(true, "Microphone on");
                }));
            } catch (Exception error) {
                if (!session.stopped) {
                    result = failureMessage(error, "Start Talk");
                }
            }
            String message = result;
            main.post(() -> {
                if (active != session) return;
                active = null;
                listener.onStatus(false, message);
            });
        }, "NurseryTalkback").start();
    }

    void stop() {
        if (active != null) active.stopped = true;
        active = null;
    }

    private static final class Session {
        volatile boolean stopped;
    }

    private static Destination negotiate(Config config) throws Exception {
        JSONObject response = new JSONObject(request(config, "POST",
                "/cameras/" + config.cameraId() + "/talkback-session"));
        URI uri = URI.create(response.getString("url"));
        if (!"rtp".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null
                || uri.getPort() < 1 || uri.getPort() > 65535
                || !"opus".equalsIgnoreCase(response.getString("codec"))) {
            throw new TalkError("Protect did not offer Opus over RTP");
        }
        return new Destination(uri, opusSampleRate(response.optInt("samplingRate", 24_000)));
    }

    static List<Camera> cameras(Config config) throws Exception {
        JSONArray response = new JSONArray(request(config, "GET", "/cameras"));
        List<Camera> cameras = new ArrayList<>();
        for (int i = 0; i < response.length(); i++) {
            JSONObject camera = response.getJSONObject(i);
            String id = camera.optString("id");
            if (id.matches("[0-9a-fA-F]{24}")) cameras.add(new Camera(id, camera.optString("name", id)));
        }
        return cameras;
    }

    static String failureMessage(Exception error, String action) {
        // Log the exception type only. Messages and causes can contain network addresses or secrets.
        Log.w("NurseryStream", action + " failed: " + error.getClass().getSimpleName()
                + (error instanceof ProtectHttpError http ? " HTTP " + http.code : ""));
        if (error instanceof ProtectHttpError http) return httpError(http.code, http.lookup);
        if (error instanceof TalkError) return error.getMessage();
        if (error instanceof org.json.JSONException) {
            return "Protect sent an unexpected response. Check that this address opens the Cloud Key running Protect.";
        }
        if (error instanceof SecurityException) {
            return "Android blocked microphone access. Allow Microphone in Nursery Stream’s app permissions.";
        }
        if (error instanceof MediaCodec.CodecException) {
            return "This phone could not start the Opus encoder. Room audio is still available.";
        }
        if (error instanceof SocketTimeoutException) {
            return "The Cloud Key did not respond in time. Check Wi-Fi and try again.";
        }
        if (error instanceof ConnectException || error instanceof NoRouteToHostException
                || error instanceof UnknownHostException) {
            return "Cannot reach the local address. Check Wi-Fi and confirm you can open the Cloud Key in a browser.";
        }
        return action.equals("Find camera") ? "Camera lookup failed. Open Protect in a browser and try again."
                : "Could not send microphone audio. Check that the phone can reach the camera’s network.";
    }

    static String httpError(int code, boolean lookup) {
        return switch (code) {
            case 401 -> "Protect rejected the API key (401). Paste a local Protect API key from this Cloud Key.";
            case 403 -> "The API key lacks permission (403). Create a Protect API key using an administrator account.";
            case 404, 405, 501 -> lookup
                    ? "Camera lookup is unavailable (HTTP " + code + "). Check the Cloud Key address and Protect version."
                    : "Talkback is unavailable (HTTP " + code + "). Run Find camera again and check the Protect version.";
            case 409 -> "The camera speaker is busy (409). Stop other talk sessions and try again.";
            case 429 -> "Protect is receiving too many requests (429). Wait a moment and try again.";
            default -> "Protect returned HTTP " + code + ". Check that Protect is running and try again.";
        };
    }

    static String certificateError(boolean hasPin) {
        return hasPin
                ? "The Cloud Key certificate did not match. Verify its current SHA-256 fingerprint and update Talk setup."
                : "The Cloud Key certificate is not trusted. Enter its verified SHA-256 fingerprint below the API key, then tap Find camera again.";
    }

    private static String request(Config config, String method, String path) throws Exception {
        URI endpoint = new URI("https", null, config.host(), 443,
                "/proxy/protect/integration/v1" + path, null, null);
        HttpsURLConnection connection = (HttpsURLConnection) endpoint.toURL().openConnection();
        try {
            if (!config.fingerprint().isEmpty()) {
                SSLContext tls = SSLContext.getInstance("TLS");
                tls.init(null, new TrustManager[]{new PinnedCertificate(config.fingerprint())}, null);
                connection.setSSLSocketFactory(tls.getSocketFactory());
                // The explicitly pinned leaf identifies a console whose IP is often absent from its cert.
                connection.setHostnameVerifier((host, session) -> config.host().equalsIgnoreCase(host));
            }
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(4_000);
            connection.setReadTimeout(4_000);
            connection.setRequestMethod(method);
            connection.setRequestProperty("X-API-KEY", config.apiKey());
            connection.setRequestProperty("Accept", "application/json");
            int code = connection.getResponseCode();
            if (code != 200) throw new ProtectHttpError(code, method.equals("GET"));
            try (InputStream input = connection.getInputStream()) {
                ByteArrayOutputStream body = new ByteArrayOutputStream();
                byte[] buffer = new byte[1_024];
                for (int count; (count = input.read(buffer)) != -1; ) {
                    if (body.size() + count > 262_144) throw new TalkError("Unexpected Protect response");
                    body.write(buffer, 0, count);
                }
                return new String(body.toByteArray(), StandardCharsets.UTF_8);
            }
        } catch (javax.net.ssl.SSLHandshakeException | javax.net.ssl.SSLPeerUnverifiedException error) {
            throw new TalkError(certificateError(!config.fingerprint().isEmpty()));
        } finally {
            connection.disconnect();
        }
    }

    private static final class PinnedCertificate implements X509TrustManager {
        private final String fingerprint;
        PinnedCertificate(String fingerprint) { this.fingerprint = fingerprint; }
        @Override public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
        @Override public void checkClientTrusted(X509Certificate[] chain, String auth)
                throws CertificateException { throw new CertificateException("Unexpected client certificate"); }
        @Override public void checkServerTrusted(X509Certificate[] chain, String auth)
                throws CertificateException {
            if (chain == null || chain.length == 0) throw new CertificateException("Missing certificate");
            try {
                chain[0].checkValidity();
                byte[] digest = MessageDigest.getInstance("SHA-256").digest(chain[0].getEncoded());
                StringBuilder hex = new StringBuilder();
                for (byte value : digest) hex.append(Character.forDigit((value & 0xff) >> 4, 16))
                        .append(Character.forDigit(value & 15, 16));
                if (!fingerprint.equalsIgnoreCase(hex.toString())) throw new CertificateException("Certificate mismatch");
            } catch (java.security.GeneralSecurityException exception) {
                throw new CertificateException(exception);
            }
        }
    }

    private static void sendAudio(Session session, Destination target, Runnable started) throws Exception {
        InetAddress address = InetAddress.getByName(target.uri().getHost());
        if (!address.isSiteLocalAddress() && !address.isLinkLocalAddress()) {
            throw new TalkError("Protect offered a non-local microphone destination");
        }
        int channel = AudioFormat.CHANNEL_IN_MONO;
        int pcm = AudioFormat.ENCODING_PCM_16BIT;
        int sampleRate = target.sampleRate();
        int minimum = AudioRecord.getMinBufferSize(sampleRate, channel, pcm);
        if (minimum <= 0) throw new TalkError("Microphone capture rate is unavailable");
        short[] frame = new short[sampleRate * FRAME_US / 1_000_000];
        int frameBytes = frame.length * Short.BYTES;
        MediaCodec encoder;
        try {
            encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_OPUS);
        } catch (java.io.IOException | IllegalArgumentException error) {
            throw new TalkError("This phone has no available Opus encoder for Talk.");
        }
        AudioRecord mic = null;
        try (DatagramSocket socket = new DatagramSocket()) {
            MediaFormat format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_OPUS, sampleRate, 1);
            format.setInteger(MediaFormat.KEY_BIT_RATE, 24_000);
            format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, frameBytes);
            encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            encoder.start();
            if (session.stopped) return;
            mic = new AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                    sampleRate, channel, pcm, Math.max(minimum, frameBytes * 4));
            mic.startRecording();
            if (mic.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) {
                throw new TalkError("The microphone could not start. Check microphone access in Android and close other recording apps.");
            }
            started.run();
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            int sequence = RANDOM.nextInt(65_536);
            int initialTimestamp = RANDOM.nextInt();
            int ssrc = RANDOM.nextInt();
            long inputUs = 0;
            long firstOutputUs = Long.MIN_VALUE;
            while (!session.stopped) {
                int index = encoder.dequeueInputBuffer(20_000);
                if (index >= 0) {
                    int offset = 0;
                    while (offset < frame.length && !session.stopped) {
                        int count = mic.read(frame, offset, frame.length - offset, AudioRecord.READ_BLOCKING);
                        if (count <= 0) throw new TalkError("Android stopped supplying microphone audio. Hold to talk again.");
                        offset += count;
                    }
                    if (session.stopped) break;
                    ByteBuffer input = encoder.getInputBuffer(index);
                    input.clear();
                    input.order(ByteOrder.nativeOrder()).asShortBuffer().put(frame);
                    encoder.queueInputBuffer(index, 0, frameBytes, inputUs, 0);
                    inputUs += FRAME_US;
                }
                int output;
                while (!session.stopped && (output = encoder.dequeueOutputBuffer(info, 0)) >= 0) {
                    try {
                        if (info.size > 0 && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                            if (firstOutputUs == Long.MIN_VALUE) firstOutputUs = info.presentationTimeUs;
                            int timestamp = initialTimestamp + (int) ((info.presentationTimeUs - firstOutputUs)
                                    * CLOCK_RATE / 1_000_000);
                            ByteBuffer data = encoder.getOutputBuffer(output);
                            data.position(info.offset).limit(info.offset + info.size);
                            byte[] packet = rtpPacket(sequence++, timestamp, ssrc, data);
                            socket.send(new DatagramPacket(packet, packet.length, address, target.uri().getPort()));
                        }
                    } finally {
                        encoder.releaseOutputBuffer(output, false);
                    }
                }
            }
        } finally {
            if (mic != null) mic.release();
            encoder.release();
        }
    }

    static byte[] rtpPacket(int sequence, int timestamp, int ssrc, ByteBuffer payload) {
        return ByteBuffer.allocate(12 + payload.remaining()).put((byte) 0x80).put((byte) PAYLOAD_TYPE)
                .putShort((short) sequence).putInt(timestamp).putInt(ssrc).put(payload).array();
    }

    static int opusSampleRate(int advertised) {
        return switch (advertised) {
            case 8_000, 12_000, 16_000, 24_000, 48_000 -> advertised;
            default -> 24_000;
        };
    }

    private static final class TalkError extends Exception {
        TalkError(String message) { super(message); }
    }

    private static final class ProtectHttpError extends Exception {
        final int code;
        final boolean lookup;
        ProtectHttpError(int code, boolean lookup) {
            this.code = code;
            this.lookup = lookup;
        }
    }
}
