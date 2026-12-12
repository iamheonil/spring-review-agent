package io.github.iamheonil.reviewagent.slack;

import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Slack 명령 글자에서 PR 을 읽는다. 받는 모양:
 * {@code owner/repo#12}, {@code owner/repo 12}, {@code https://github.com/owner/repo/pull/12}
 * (Slack 이 링크를 {@code <https://...>} 나 {@code <https://...|글자>} 로 감싸서 보내도 읽는다)
 */
public record PrReference(String repository, int number) {

    private static final Pattern URL = Pattern.compile("https?://[^/\\s]+/([\\w.-]+/[\\w.-]+)/pulls?/(\\d+)");
    private static final Pattern SHORT = Pattern.compile("^([\\w.-]+/[\\w.-]+)\\s*(?:#|\\s)\\s*(\\d+)$");

    public static Optional<PrReference> parse(String text) {
        if (text == null) {
            return Optional.empty();
        }
        String t = text.trim().replaceAll("^<|>$", "").replaceAll("\\|.*$", "").trim();
        Matcher m = URL.matcher(t);
        if (!m.find()) {
            m = SHORT.matcher(t);
            if (!m.find()) {
                return Optional.empty();
            }
        }
        try {
            int n = Integer.parseInt(m.group(2));
            return n > 0 ? Optional.of(new PrReference(m.group(1), n)) : Optional.empty();
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
    }

    @Override
    public String toString() {
        return repository + "#" + number;
    }
}
