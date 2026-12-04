package io.github.iamheonil.reviewagent.webhook;

import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * GitHub/Gitea 웹훅의 X-Hub-Signature-256 (HMAC-SHA256) 서명을 검증한다.
 * 비교는 시간 차로 정보가 새지 않도록 MessageDigest.isEqual 로 한다.
 */
public class WebhookSignatureVerifier {

    private static final String PREFIX = "sha256=";

    private final byte[] secret;

    public WebhookSignatureVerifier(String secret) {
        if (secret == null || secret.isBlank()) {
            throw new IllegalArgumentException("review.github.webhook-secret 이 비어 있습니다");
        }
        this.secret = secret.getBytes(StandardCharsets.UTF_8);
    }

    public boolean isValid(byte[] payload, String signatureHeader) {
        if (signatureHeader == null || !signatureHeader.startsWith(PREFIX)) {
            return false;
        }
        byte[] expected = sign(payload);
        byte[] actual;
        try {
            actual = HexFormat.of().parseHex(signatureHeader.substring(PREFIX.length()));
        } catch (IllegalArgumentException e) {
            return false;
        }
        return MessageDigest.isEqual(expected, actual);
    }

    public String signatureOf(byte[] payload) {
        return PREFIX + HexFormat.of().formatHex(sign(payload));
    }

    private byte[] sign(byte[] payload) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            return mac.doFinal(payload);
        } catch (NoSuchAlgorithmException | InvalidKeyException e) {
            throw new IllegalStateException(e);
        }
    }
}
