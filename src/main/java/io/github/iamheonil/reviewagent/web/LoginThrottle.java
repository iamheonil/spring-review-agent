package io.github.iamheonil.reviewagent.web;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 관리자 비밀번호를 무작위로 넣어 보는 걸 막는다.
 * 같은 주소에서 {@link #WINDOW} 안에 {@link #MAX_FAILURES}번 틀리면 {@link #LOCK} 동안 로그인을 받지 않는다 (맞는 비밀번호도).
 * 메모리에만 두므로 재시작하면 풀린다. 리버스 프록시 뒤라면 프록시 주소 하나로 묶이니 프록시에서도 제한을 건다.
 */
public class LoginThrottle {

    static final int MAX_FAILURES = 5;
    static final Duration WINDOW = Duration.ofMinutes(10);
    static final Duration LOCK = Duration.ofMinutes(10);
    /** 기록이 끝없이 쌓이지 않게, 이 수를 넘으면 오래된 기록을 정리한다 */
    private static final int MAX_TRACKED = 10_000;

    private record Attempts(int failures, Instant firstFailure, Instant lockedUntil) {
    }

    private final Map<String, Attempts> byKey = new ConcurrentHashMap<>();
    private final Clock clock;

    public LoginThrottle(Clock clock) {
        this.clock = clock;
    }

    /** 잠겨 있으면 풀릴 때까지 남은 시간, 아니면 null */
    public Duration lockedFor(String key) {
        Attempts a = byKey.get(key);
        Instant now = clock.instant();
        if (a == null || a.lockedUntil() == null || !a.lockedUntil().isAfter(now)) {
            return null;
        }
        return Duration.between(now, a.lockedUntil());
    }

    public void failed(String key) {
        Instant now = clock.instant();
        if (byKey.size() > MAX_TRACKED) {
            byKey.entrySet().removeIf(e -> e.getValue().firstFailure().plus(WINDOW).plus(LOCK).isBefore(now));
        }
        byKey.compute(key, (k, a) -> {
            if (a == null || a.firstFailure().plus(WINDOW).isBefore(now)) {
                a = new Attempts(0, now, null);
            }
            int failures = a.failures() + 1;
            return new Attempts(failures, a.firstFailure(), failures >= MAX_FAILURES ? now.plus(LOCK) : a.lockedUntil());
        });
    }

    public void succeeded(String key) {
        byKey.remove(key);
    }
}
