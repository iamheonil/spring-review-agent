package io.github.iamheonil.reviewagent.slack;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.util.HexFormat;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Slack 요청 서명(X-Slack-Signature) 확인.
 * "v0:{타임스탬프}:{원문}" 을 Signing Secret 으로 HMAC-SHA256 한 값이 "v0=" 뒤와 같아야 하고,
 * 다시 보내기 공격을 막으려고 5분보다 오래된 타임스탬프는 받지 않는다.
 */
public class SlackSignatureVerifier {

    static final Duration MAX_AGE = Duration.ofMinutes(5);

    private final byte[] secret;
    private final Clock clock;

    public SlackSignatureVerifier(String secret, Clock clock) {
        if (secret == null || secret.isBlank()) {
            throw new IllegalArgumentException("review.slack.signing-secret 이 비어 있습니다");
        }
        this.secret = secret.getBytes(StandardCharsets.UTF_8);
        this.clock = clock;
    }

    public boolean isValid(String timestamp, byte[] body, String signature) {
        if (timestamp == null || signature == null || !signature.startsWith("v0=")) {
            return false;
        }
        long ts;
        try {
            ts = Long.parseLong(timestamp.trim());
        } catch (NumberFormatException e) {
            return false;
        }
        if (Math.abs(clock.instant().getEpochSecond() - ts) > MAX_AGE.toSeconds()) {
            return false;
        }
        byte[] actual;
        try {
            actual = HexFormat.of().parseHex(signature.substring(3));
        } catch (IllegalArgumentException e) {
            return false;
        }
        return MessageDigest.isEqual(sign(timestamp.trim(), body), actual);
    }

    public String signatureOf(String timestamp, byte[] body) {
        return "v0=" + HexFormat.of().formatHex(sign(timestamp, body));
    }

    private byte[] sign(String timestamp, byte[] body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            mac.update(("v0:" + timestamp + ":").getBytes(StandardCharsets.UTF_8));
            return mac.doFinal(body);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
