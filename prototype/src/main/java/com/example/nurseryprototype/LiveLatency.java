package com.example.nurseryprototype;

/** Uses received media as the live reference because Protect's RTSP stream has no seekable live edge. */
final class LiveLatency {
    private static final long SPEED_UP_AT_MS = 1_200;
    private static final long NORMAL_SPEED_AT_MS = 650;
    private static final long REJOIN_AT_MS = 3_200;
    private static final long REJOIN_HOLD_MS = 3_000;
    private static final long REJOIN_COOLDOWN_MS = 30_000;

    enum Action {
        NORMAL(1f), CATCH_UP(1.08f), REJOIN(1f);

        final float speed;
        Action(float speed) { this.speed = speed; }
    }

    private boolean catchingUp;
    private long aboveLimitSinceMs = -1;
    private long rejoinAllowedAtMs;

    Action update(long nowMs, long queuedMs, boolean canCatchUp) {
        if (!canCatchUp) {
            reset();
            return Action.NORMAL;
        }
        if (queuedMs < REJOIN_AT_MS) {
            aboveLimitSinceMs = -1;
        } else {
            if (aboveLimitSinceMs < 0) aboveLimitSinceMs = nowMs;
            if (nowMs - aboveLimitSinceMs >= REJOIN_HOLD_MS && nowMs >= rejoinAllowedAtMs) {
                rejoinAllowedAtMs = nowMs + REJOIN_COOLDOWN_MS;
                reset();
                return Action.REJOIN;
            }
        }
        if (queuedMs >= SPEED_UP_AT_MS) catchingUp = true;
        if (queuedMs <= NORMAL_SPEED_AT_MS) catchingUp = false;
        return catchingUp ? Action.CATCH_UP : Action.NORMAL;
    }

    void reset() {
        catchingUp = false;
        aboveLimitSinceMs = -1;
    }
}
