package com.ivanyabl.leaderboard;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
class ResultPolicy {
    private static final long EXIT_HOLD_MS = 1_000;
    private static final long CLOCK_TOLERANCE_MS = 2_000;
    private final long checkoutMinMs;

    ResultPolicy(@Value("${leaderboard.checkout-min-ms}") long checkoutMinMs) {
        if (checkoutMinMs < 1) {
            throw new IllegalArgumentException("CHECKOUT_MIN_MS must be positive");
        }
        this.checkoutMinMs = checkoutMinMs;
    }

    enum Rejection { NEGATIVE_LEVELS, TOO_MANY_LEVELS, TIME_TOO_SHORT, TIME_EXCEEDS_RUN }

    Rejection rejection(Game game, long result, long elapsedMs) {
        return switch (game) {
            case PLATFORMULATION -> {
                if (result < 0) yield Rejection.NEGATIVE_LEVELS;
                // Divide first so even Long.MAX_VALUE levels cannot overflow.
                if (result > elapsedMs / EXIT_HOLD_MS) yield Rejection.TOO_MANY_LEVELS;
                yield null;
            }
            case THE_LAST_CHECKOUT -> {
                if (result < checkoutMinMs) yield Rejection.TIME_TOO_SHORT;
                if (result - CLOCK_TOLERANCE_MS > elapsedMs) yield Rejection.TIME_EXCEEDS_RUN;
                yield null;
            }
        };
    }
}
