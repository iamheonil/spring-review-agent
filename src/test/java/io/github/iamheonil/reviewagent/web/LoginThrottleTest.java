package io.github.iamheonil.reviewagent.web;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class LoginThrottleTest {

    /** 테스트에서 시간을 앞으로 돌리는 시계 */
    static class MovableClock extends Clock {
        Instant now = Instant.parse("2026-12-12T00:00:00Z");

        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    }

    @Test
    void 다섯_번_틀리면_잠그고_시간이_지나면_풀린다() {
        MovableClock clock = new MovableClock();
        LoginThrottle t = new LoginThrottle(clock);
        for (int i = 0; i < LoginThrottle.MAX_FAILURES - 1; i++) {
            t.failed("1.2.3.4");
        }
        assertThat(t.lockedFor("1.2.3.4")).isNull();
        t.failed("1.2.3.4");
        assertThat(t.lockedFor("1.2.3.4")).isEqualTo(LoginThrottle.LOCK);
        assertThat(t.lockedFor("5.6.7.8")).as("다른 주소는 그대로").isNull();

        clock.now = clock.now.plus(LoginThrottle.LOCK).plusSeconds(1);
        assertThat(t.lockedFor("1.2.3.4")).isNull();
    }

    @Test
    void 성공하면_세던_걸_지우고_오래된_실패는_다시_센다() {
        MovableClock clock = new MovableClock();
        LoginThrottle t = new LoginThrottle(clock);
        for (int i = 0; i < 4; i++) {
            t.failed("a");
        }
        t.succeeded("a");
        t.failed("a");
        assertThat(t.lockedFor("a")).isNull();

        for (int i = 0; i < 3; i++) {
            t.failed("b");
        }
        clock.now = clock.now.plus(LoginThrottle.WINDOW).plus(Duration.ofSeconds(1));
        t.failed("b");
        t.failed("b");
        assertThat(t.lockedFor("b")).as("10분 지나 처음부터 다시 셈 (2번)").isNull();
    }
}
