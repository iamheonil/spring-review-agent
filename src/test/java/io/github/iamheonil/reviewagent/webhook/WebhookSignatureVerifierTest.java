package io.github.iamheonil.reviewagent.webhook;

import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WebhookSignatureVerifierTest {

    // GitHub 문서의 예시 값
    static final String SECRET = "It's a Secret to Everybody";
    static final byte[] PAYLOAD = "Hello, World!".getBytes(StandardCharsets.UTF_8);
    static final String SIGNATURE = "sha256=757107ea0eb2509fc211221cce984b8a37570b6d7586c22c46f4379c8b043e17";

    @Test
    void GitHub_예시_서명을_통과시킨다() {
        WebhookSignatureVerifier verifier = new WebhookSignatureVerifier(SECRET);
        assertThat(verifier.isValid(PAYLOAD, SIGNATURE)).isTrue();
        assertThat(verifier.signatureOf(PAYLOAD)).isEqualTo(SIGNATURE);
    }

    @Test
    void 틀리거나_없는_서명은_막는다() {
        WebhookSignatureVerifier verifier = new WebhookSignatureVerifier(SECRET);
        assertThat(verifier.isValid(PAYLOAD, SIGNATURE.replace('7', '8'))).isFalse();
        assertThat(verifier.isValid(PAYLOAD, null)).isFalse();
        assertThat(verifier.isValid(PAYLOAD, "sha1=abc")).isFalse();
        assertThat(verifier.isValid(PAYLOAD, "sha256=zz")).isFalse();
    }

    @Test
    void 비밀값이_없으면_시작하지_않는다() {
        assertThatThrownBy(() -> new WebhookSignatureVerifier(" ")).isInstanceOf(IllegalArgumentException.class);
    }
}
