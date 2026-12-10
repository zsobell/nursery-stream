package com.example.nurseryprototype;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class ConnectionMonitorTest {
    @Test public void longRunningStreamGetsTimeToRecoverFromBriefBuffering() {
        assertFalse(PlaybackService.retryDue(false, 101_000, 1_000, 100_000));
        assertTrue(PlaybackService.retryDue(false, 115_000, 1_000, 100_000));
    }

    @Test public void retryGetsAFullStartupWindowEvenWhenTheOutageIsAlreadyLong() {
        assertFalse(PlaybackService.retryDue(false, 120_000, 115_000, 100_000));
        assertTrue(PlaybackService.retryDue(false, 130_000, 115_000, 100_000));
    }

    @Test public void readyPlayerThatStopsDeliveringMediaRetriesSooner() {
        assertFalse(PlaybackService.retryDue(true, 105_999, 1_000, 100_000));
        assertTrue(PlaybackService.retryDue(true, 106_000, 1_000, 100_000));
    }
}
