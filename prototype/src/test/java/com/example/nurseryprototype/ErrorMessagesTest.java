package com.example.nurseryprototype;

import androidx.media3.common.PlaybackException;
import org.junit.Test;

import static org.junit.Assert.assertTrue;

public class ErrorMessagesTest {
    @Test public void authenticationAndPermissionsHaveDifferentRemedies() {
        assertTrue(Talkback.httpError(401, true).contains("Paste a local Protect API key"));
        assertTrue(Talkback.httpError(403, true).contains("administrator account"));
    }

    @Test public void certificateErrorsTellUserWhetherToAddOrUpdateFingerprint() {
        assertTrue(Talkback.certificateError(false).contains("Enter its verified"));
        assertTrue(Talkback.certificateError(true).contains("update Talk setup"));
    }

    @Test public void playbackErrorsIdentifyNetworkVersusDecoderProblems() {
        assertTrue(PlaybackService.playbackError(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT)
                .contains("Check Wi-Fi"));
        assertTrue(PlaybackService.playbackError(PlaybackException.ERROR_CODE_DECODER_INIT_FAILED)
                .contains("stream quality"));
    }
}
