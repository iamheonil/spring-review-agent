package io.github.iamheonil.reviewagent.ai;

import java.lang.reflect.Method;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 호출 실패를 보고 다음 키로 넘어갈지 정한다.
 * 한도(429)·크레딧 소진·인증 실패·서버 장애는 다른 키로 넘어가면 될 수 있다.
 * 요청 자체가 잘못된 경우(400, 응답 JSON 깨짐)는 어느 키로 보내도 같으니 넘어가지 않는다.
 * SDK 마다 예외 클래스가 달라서 상태 코드·메시지로 판단한다.
 */
final class FailoverPolicy {

    enum Kind {
        /** 분당 요청·토큰 한도. 잠깐 쉬면 풀린다 */
        RATE_LIMIT(Duration.ofSeconds(60)),
        /** 크레딧·하루 한도 소진. 오래 쉰다 */
        QUOTA(Duration.ofHours(1)),
        /** 키가 틀렸거나 막혔다. 고칠 때까지 쓰지 않는다 */
        AUTH(Duration.ofHours(6)),
        /** 서버 장애·연결 실패 */
        UNAVAILABLE(Duration.ofSeconds(30)),
        /** 다른 키로 보내도 같은 결과. 넘어가지 않는다 */
        FATAL(Duration.ZERO);

        final Duration cooldown;

        Kind(Duration cooldown) {
            this.cooldown = cooldown;
        }

        boolean failover() {
            return this != FATAL;
        }
    }

    record Verdict(Kind kind, Duration cooldown, String reason) {
    }

    private static final Pattern RETRY_AFTER = Pattern.compile("(?i)(?:retry[ -]?after|retry in|try again in)\\D{0,5}(\\d+(?:\\.\\d+)?)\\s*(ms|s|sec|seconds?)?");

    private FailoverPolicy() {
    }

    static Verdict classify(Throwable error) {
        int status = -1;
        Duration retryAfter = null;
        StringBuilder text = new StringBuilder();
        boolean connection = false;
        for (Throwable t = error; t != null; t = t.getCause() == t ? null : t.getCause()) {
            if (status < 0) {
                status = statusOf(t);
            }
            if (retryAfter == null) {
                retryAfter = retryAfterHeader(t);
            }
            String name = t.getClass().getName();
            text.append(name).append(": ").append(t.getMessage()).append('\n');
            if (t instanceof java.net.ConnectException || t instanceof java.net.UnknownHostException
                    || t instanceof java.net.http.HttpConnectTimeoutException || t instanceof java.net.SocketTimeoutException
                    || name.endsWith("ResourceAccessException") || name.endsWith("AnthropicIoException")
                    || name.endsWith("OpenAIIoException")) {
                connection = true;
            }
        }
        String all = text.toString().toLowerCase(Locale.ROOT);
        if (retryAfter == null) {
            retryAfter = retryAfterText(all);
        }
        String reason = firstLine(error);

        boolean quotaWords = all.contains("quota") || all.contains("insufficient") || all.contains("credit balance")
                || all.contains("billing") || all.contains("exceeded your current") || all.contains("per day")
                || all.contains("perday");
        if (status == 429 || all.contains("ratelimit") || all.contains("rate limit") || all.contains("rate_limit")
                || all.contains("too many requests") || all.contains("resource_exhausted") || all.contains("toomanyrequests")) {
            Kind kind = quotaWords ? Kind.QUOTA : Kind.RATE_LIMIT;
            return new Verdict(kind, retryAfter != null ? retryAfter : kind.cooldown, reason);
        }
        if (status == 402 || (status == 400 || status == 403) && quotaWords) {
            return new Verdict(Kind.QUOTA, Kind.QUOTA.cooldown, reason);
        }
        if (status == 401 || status == 403 || all.contains("invalid x-api-key") || all.contains("invalid api key")
                || all.contains("incorrect api key") || all.contains("api key not valid") || all.contains("api 키가 없습니다")) {
            return new Verdict(Kind.AUTH, Kind.AUTH.cooldown, reason);
        }
        if (status == 408 || status == 409 || status >= 500 || connection || all.contains("overloaded")) {
            return new Verdict(Kind.UNAVAILABLE, retryAfter != null ? retryAfter : Kind.UNAVAILABLE.cooldown, reason);
        }
        return new Verdict(Kind.FATAL, Duration.ZERO, reason);
    }

    /** anthropic/openai SDK: statusCode(), google-genai: code(), Spring: getStatusCode().value() */
    private static int statusOf(Throwable t) {
        for (String name : List.of("statusCode", "code", "getStatusCode", "getRawStatusCode")) {
            Object v = invoke(t, name);
            if (v instanceof Integer i && i >= 100 && i < 600) {
                return i;
            }
            if (v != null && !(v instanceof Integer)) {
                Object inner = invoke(v, "value");
                if (inner instanceof Integer i && i >= 100 && i < 600) {
                    return i;
                }
            }
        }
        return -1;
    }

    private static Duration retryAfterHeader(Throwable t) {
        Object headers = invoke(t, "headers");
        if (headers == null) {
            return null;
        }
        try {
            Method values = headers.getClass().getMethod("values", String.class);
            values.setAccessible(true);
            Object list = values.invoke(headers, "retry-after");
            if (list instanceof List<?> l && !l.isEmpty()) {
                return seconds(String.valueOf(l.getFirst()), "s");
            }
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            // 헤더를 못 읽으면 기본 대기 시간을 쓴다
        }
        return null;
    }

    private static Duration retryAfterText(String text) {
        Matcher m = RETRY_AFTER.matcher(text);
        return m.find() ? seconds(m.group(1), m.group(2)) : null;
    }

    private static Duration seconds(String number, String unit) {
        try {
            double v = Double.parseDouble(number.trim());
            long ms = unit != null && unit.equals("ms") ? (long) v : (long) (v * 1000);
            // 너무 짧거나 길면 자른다 (1초 ~ 하루)
            return Duration.ofMillis(Math.max(1000, Math.min(ms, Duration.ofDays(1).toMillis())));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Object invoke(Object target, String method) {
        try {
            Method m = target.getClass().getMethod(method);
            if (m.getParameterCount() != 0) {
                return null;
            }
            m.setAccessible(true);
            return m.invoke(target);
        } catch (ReflectiveOperationException | RuntimeException e) {
            return null;
        }
    }

    private static String firstLine(Throwable e) {
        // Spring AI 의 Gemini 연결은 진짜 이유(503 등)를 안쪽 예외에 두고 겉에는 "Failed to generate content" 만 남긴다
        Throwable t = e;
        String m = t.getMessage();
        while ((m == null || m.isBlank() || m.equals("Failed to generate content"))
                && t.getCause() != null && t.getCause() != t) {
            t = t.getCause();
            m = t.getMessage();
        }
        if (m == null) {
            m = t.getClass().getSimpleName();
        }
        m = m.strip();
        int nl = m.indexOf('\n');
        if (nl > 0) {
            m = m.substring(0, nl);
        }
        return m.length() > 300 ? m.substring(0, 300) + "…" : m;
    }
}
