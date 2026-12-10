package com.example.nurseryprototype;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;

import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

final class SettingsBackup {
    private static final byte[] MAGIC = "NurseryStreamBackup1\n".getBytes(StandardCharsets.US_ASCII);
    private static final int SALT_BYTES = 16;
    private static final int NONCE_BYTES = 12;
    private static final int TAG_BYTES = 16;
    private static final int HEADER_BYTES = MAGIC.length + SALT_BYTES + NONCE_BYTES;
    private static final int MAX_BYTES = 64 * 1024;
    private static final SecureRandom RANDOM = new SecureRandom();
    static final String[] TEXT_KEYS = {
            "stream_url", "talk_host", "talk_camera", "talk_key", "talk_pin",
            "room_server", "room_token", "room_temperature", "room_humidity"
    };
    static final String[] BOOLEAN_KEYS = {"auto_play", "locked_audio"};

    static Map<String, String> capture(Map<String, ?> preferences) {
        Map<String, String> settings = new LinkedHashMap<>();
        for (String key : TEXT_KEYS) {
            if (preferences.get(key) instanceof String value) settings.put(key, value);
        }
        for (String key : BOOLEAN_KEYS) {
            if (preferences.get(key) instanceof Boolean value) settings.put(key, value.toString());
        }
        return settings;
    }

    static byte[] encrypt(Map<String, String> settings, char[] password)
            throws IOException, GeneralSecurityException {
        Properties properties = new Properties();
        properties.putAll(settings);
        ByteArrayOutputStream payload = new ByteArrayOutputStream();
        properties.store(payload, null);
        if (payload.size() > MAX_BYTES - HEADER_BYTES - TAG_BYTES) throw new IOException("Backup too large");
        byte[] plaintext = payload.toByteArray();
        try {
            byte[] header = new byte[HEADER_BYTES];
            RANDOM.nextBytes(header);
            System.arraycopy(MAGIC, 0, header, 0, MAGIC.length);
            byte[] ciphertext = cipher(Cipher.ENCRYPT_MODE, password, header).doFinal(plaintext);
            byte[] result = Arrays.copyOf(header, HEADER_BYTES + ciphertext.length);
            System.arraycopy(ciphertext, 0, result, HEADER_BYTES, ciphertext.length);
            return result;
        } finally {
            Arrays.fill(plaintext, (byte) 0);
        }
    }

    static Map<String, String> decrypt(InputStream input, char[] password)
            throws IOException, GeneralSecurityException {
        ByteArrayOutputStream file = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        for (int count; (count = input.read(buffer)) != -1; ) {
            if (file.size() + count > MAX_BYTES) throw new IOException("Backup too large");
            file.write(buffer, 0, count);
        }
        byte[] bytes = file.toByteArray();
        if (bytes.length < HEADER_BYTES + TAG_BYTES
                || !Arrays.equals(MAGIC, Arrays.copyOf(bytes, MAGIC.length))) {
            throw new IOException("Unsupported backup format");
        }
        byte[] header = Arrays.copyOf(bytes, HEADER_BYTES);
        byte[] plaintext = cipher(Cipher.DECRYPT_MODE, password, header)
                .doFinal(bytes, HEADER_BYTES, bytes.length - HEADER_BYTES);
        try {
            Properties properties = new Properties();
            properties.load(new ByteArrayInputStream(plaintext));
            Map<String, String> settings = new LinkedHashMap<>();
            for (String key : TEXT_KEYS) {
                if (properties.containsKey(key)) settings.put(key, properties.getProperty(key));
            }
            for (String key : BOOLEAN_KEYS) {
                String value = properties.getProperty(key);
                if (value == null) continue;
                if (!"true".equals(value) && !"false".equals(value)) throw new IOException("Invalid playback setting");
                settings.put(key, value);
            }
            if (settings.size() != properties.size()) throw new IOException("Unrecognized settings");
            return settings;
        } finally {
            Arrays.fill(plaintext, (byte) 0);
        }
    }

    private static Cipher cipher(int mode, char[] password, byte[] header) throws GeneralSecurityException {
        byte[] salt = Arrays.copyOfRange(header, MAGIC.length, MAGIC.length + SALT_BYTES);
        byte[] nonce = Arrays.copyOfRange(header, MAGIC.length + SALT_BYTES, HEADER_BYTES);
        PBEKeySpec specification = new PBEKeySpec(password, salt, 600_000, 256);
        byte[] key = null;
        try {
            key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(specification).getEncoded();
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(mode, new SecretKeySpec(key, "AES"), new GCMParameterSpec(TAG_BYTES * 8, nonce));
            cipher.updateAAD(header);
            return cipher;
        } finally {
            specification.clearPassword();
            if (key != null) Arrays.fill(key, (byte) 0);
        }
    }
}
