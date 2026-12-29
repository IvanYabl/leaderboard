package com.ivanyabl.leaderboard;

import org.junit.jupiter.api.Test;

import static com.ivanyabl.leaderboard.Game.*;
import static com.ivanyabl.leaderboard.ResultPolicy.Rejection.*;
import static org.assertj.core.api.Assertions.*;

class ResultPolicyTest {
    private final ResultPolicy policy = new ResultPolicy(10_000);

    @Test
    void exitRequiresOneSecondPerLevelAndZeroIsPossible() {
        assertThat(policy.rejection(PLATFORMULATION, 0, 0)).isNull();
        assertThat(policy.rejection(PLATFORMULATION, 2, 2_000)).isNull();
        assertThat(policy.rejection(PLATFORMULATION, 2, 1_999)).isEqualTo(TOO_MANY_LEVELS);
        assertThat(policy.rejection(PLATFORMULATION, Long.MAX_VALUE, 2_000)).isEqualTo(TOO_MANY_LEVELS);
        assertThat(policy.rejection(PLATFORMULATION, -1, 2_000)).isEqualTo(NEGATIVE_LEVELS);
    }

    @Test
    void checkoutUsesMillisecondsAndToleratesClockDrift() {
        assertThat(policy.rejection(THE_LAST_CHECKOUT, 9_999, 60_000)).isEqualTo(TIME_TOO_SHORT);
        assertThat(policy.rejection(THE_LAST_CHECKOUT, 10_000, 8_000)).isNull();
        assertThat(policy.rejection(THE_LAST_CHECKOUT, 10_001, 8_000)).isEqualTo(TIME_EXCEEDS_RUN);
        assertThat(policy.rejection(THE_LAST_CHECKOUT, Long.MAX_VALUE, 60_000)).isEqualTo(TIME_EXCEEDS_RUN);
        assertThatThrownBy(() -> new ResultPolicy(0)).isInstanceOf(IllegalArgumentException.class);
    }
}
