package com.example.nurseryprototype;

import android.os.Handler;
import android.os.Looper;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.text.NumberFormat;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Consumer;

final class RoomSensors {
    private static final long POLL_MS = 30_000;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private Future<?> request;
    private int generation;

    record Config(String server, String token, String temperature, String humidity) {}

    record Readings(String temperature, String humidity) {
        String text() {
            if (temperature == null && humidity == null) return "Room readings unavailable";
            return (temperature == null ? "Temp —" : temperature) + "  ·  "
                    + (humidity == null ? "Humidity —" : humidity);
        }
    }

    void start(Config config, Consumer<Readings> listener) {
        stop();
        int current = generation;
        poll(config, listener, current);
    }

    private void poll(Config config, Consumer<Readings> listener, int current) {
        request = executor.submit(() -> {
            String temperature = read(config, config.temperature());
            if (Thread.currentThread().isInterrupted()) return;
            String humidity = read(config, config.humidity());
            main.post(() -> {
                if (current != generation) return;
                listener.accept(new Readings(temperature, humidity));
                main.postDelayed(() -> poll(config, listener, current), POLL_MS);
            });
        });
    }

    void stop() {
        generation++;
        main.removeCallbacksAndMessages(null);
        if (request != null) request.cancel(true);
    }

    void close() {
        stop();
        executor.shutdownNow();
    }

    static String serverAddress(String raw) {
        try {
            URI uri = URI.create(raw);
            if ((!"http".equals(uri.getScheme()) && !"https".equals(uri.getScheme()))
                    || uri.getHost() == null || uri.getUserInfo() != null
                    || uri.getQuery() != null || uri.getFragment() != null
                    || uri.getPort() > 65535 || uri.getPort() == 0) return null;
            return uri.toASCIIString().replaceFirst("/+$", "");
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    static boolean isSensor(String id) {
        return id.matches("sensor\\.[a-z0-9_]+");
    }

    private static String read(Config config, String entity) {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) URI.create(config.server() + "/api/states/" + entity)
                    .toURL().openConnection();
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(4_000);
            connection.setReadTimeout(4_000);
            connection.setRequestProperty("Authorization", "Bearer " + config.token());
            connection.setRequestProperty("Accept", "application/json");
            if (connection.getResponseCode() != HttpURLConnection.HTTP_OK) return null;
            try (InputStream input = connection.getInputStream()) {
                return formatState(new JSONObject(readState(input)));
            }
        } catch (Exception unavailable) {
            return null;
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    private static String readState(InputStream input) throws IOException {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        int count;
        while ((count = input.read(buffer)) != -1) {
            if (body.size() + count > 64 * 1024) throw new IOException("Sensor state is too large");
            body.write(buffer, 0, count);
        }
        return new String(body.toByteArray(), StandardCharsets.UTF_8);
    }

    private static String formatState(JSONObject state) {
        double value = state.optDouble("state", Double.NaN);
        JSONObject attributes = state.optJSONObject("attributes");
        if (!Double.isFinite(value) || attributes == null) return null;
        String unit = attributes.optString("unit_of_measurement");
        if (unit.trim().isEmpty()) return null;
        NumberFormat format = NumberFormat.getNumberInstance();
        format.setMaximumFractionDigits(1);
        return format.format(value) + unit;
    }
}
