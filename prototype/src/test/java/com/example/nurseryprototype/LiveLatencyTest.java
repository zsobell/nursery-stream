package com.example.nurseryprototype;

import org.junit.Test;

import static com.example.nurseryprototype.LiveLatency.Action.CATCH_UP;
import static com.example.nurseryprototype.LiveLatency.Action.NORMAL;
import static com.example.nurseryprototype.LiveLatency.Action.REJOIN;
import static org.junit.Assert.assertEquals;

public class LiveLatencyTest {
    @Test public void modestBacklogUsesCatchUpUntilTheQueueIsNearLiveAgain() {
        LiveLatency latency = new LiveLatency();
        assertEquals(NORMAL, latency.update(0, 800, true));
        assertEquals(CATCH_UP, latency.update(1_000, 1_400, true));
        assertEquals(CATCH_UP, latency.update(2_000, 800, true));
        assertEquals(NORMAL, latency.update(3_000, 650, true));
    }

    @Test public void shortSpikesAndInterruptedSamplesDoNotRejoin() {
        LiveLatency latency = new LiveLatency();
        assertEquals(CATCH_UP, latency.update(0, 4_000, true));
        assertEquals(CATCH_UP, latency.update(2_000, 4_000, true));
        assertEquals(NORMAL, latency.update(3_000, 400, true));
        assertEquals(CATCH_UP, latency.update(4_000, 4_000, true));
        assertEquals(NORMAL, latency.update(6_000, 4_000, false));
        assertEquals(CATCH_UP, latency.update(7_000, 4_000, true));
        assertEquals(CATCH_UP, latency.update(9_999, 4_000, true));
    }

    @Test public void rejoinRequiresSustainedBacklogAndIsRateLimitedAcrossConnections() {
        LiveLatency latency = new LiveLatency();
        assertEquals(CATCH_UP, latency.update(0, 10_000, true));
        assertEquals(REJOIN, latency.update(3_000, 10_000, true));
        latency.reset();
        assertEquals(CATCH_UP, latency.update(5_000, 10_000, true));
        assertEquals(CATCH_UP, latency.update(8_000, 10_000, true));
        assertEquals(CATCH_UP, latency.update(32_999, 10_000, true));
        assertEquals(REJOIN, latency.update(33_000, 10_000, true));
    }
}
