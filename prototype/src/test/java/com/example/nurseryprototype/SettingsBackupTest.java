package com.example.nurseryprototype;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Map;
import javax.crypto.BadPaddingException;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;

public final class SettingsBackupTest {
    private static final char[] PASSWORD = "a sample backup passphrase".toCharArray();

    @Test public void encryptedBackupRoundTripsOnlyPortableSettings() throws Exception {
        Map<String, String> captured = SettingsBackup.capture(Map.of(
                "stream_url", "rtsp://camera.test/private-stream",
                "talk_key", "protect-secret",
                "talk_pin", "test-fingerprint",
                "room_token", "home-assistant-secret",
                "room_humidity", "sensor.nursery_humidity",
                "locked_audio", false,
                "auto_play", true,
                "asked_alerts", true));
        byte[] file = SettingsBackup.encrypt(captured, PASSWORD);
        String fileText = new String(file, StandardCharsets.ISO_8859_1);
        assertFalse(fileText.contains("private-stream"));
        assertFalse(fileText.contains("protect-secret"));
        assertFalse(fileText.contains("home-assistant-secret"));
        Map<String, String> restored = SettingsBackup.decrypt(new ByteArrayInputStream(file), PASSWORD);
        assertEquals(captured, restored);
        assertEquals("false", restored.get("locked_audio"));
        assertFalse(restored.containsKey("asked_alerts"));
        assertFalse(Arrays.equals(file, SettingsBackup.encrypt(captured, PASSWORD)));
    }

    @Test public void alteredBackupAndIncorrectPasswordAreRejected() throws Exception {
        byte[] file = SettingsBackup.encrypt(Map.of("talk_key", "test-secret"), PASSWORD);
        assertThrows(BadPaddingException.class, () -> SettingsBackup.decrypt(new ByteArrayInputStream(file),
                "wrong passphrase".toCharArray()));
        file[file.length - 1] ^= 1;
        assertThrows(BadPaddingException.class, () -> SettingsBackup.decrypt(new ByteArrayInputStream(file), PASSWORD));
    }

    @Test public void malformedUnrecognizedAndOversizedFilesAreRejected() throws Exception {
        assertThrows(IOException.class, () -> SettingsBackup.decrypt(new ByteArrayInputStream(new byte[5]), PASSWORD));
        assertThrows(IOException.class, () -> SettingsBackup.decrypt(new ByteArrayInputStream(new byte[65_537]), PASSWORD));
        byte[] file = SettingsBackup.encrypt(Map.of("unrecognized_setting", "value"), PASSWORD);
        assertThrows(IOException.class, () -> SettingsBackup.decrypt(new ByteArrayInputStream(file), PASSWORD));
    }
}
