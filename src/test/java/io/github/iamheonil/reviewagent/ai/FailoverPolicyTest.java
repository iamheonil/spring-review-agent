package io.github.iamheonil.reviewagent.ai;

import java.time.Duration;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class FailoverPolicyTest {

    /** SDK 예외처럼 statusCode() 를 가진 예외 */
    static class StatusException extends RuntimeException {
        private final int status;

        StatusException(int status, String message) {
            super(message);
            this.status = status;
        }

        public int statusCode() {
            return status;
        }
    }

    @Test
    void 분당_한도는_잠깐_쉬고_retry_after가_있으면_그만큼_쉰다() {
        var v = FailoverPolicy.classify(new StatusException(429, "rate_limit_error: Please retry after 12 seconds"));
        assertThat(v.kind()).isEqualTo(FailoverPolicy.Kind.RATE_LIMIT);
        assertThat(v.cooldown()).isEqualTo(Duration.ofSeconds(12));
    }

    @Test
    void 크레딧이나_하루_한도_소진은_오래_쉰다() {
        var openai = FailoverPolicy.classify(new StatusException(429, "You exceeded your current quota, please check your plan and billing details"));
        assertThat(openai.kind()).isEqualTo(FailoverPolicy.Kind.QUOTA);
        assertThat(openai.cooldown()).isEqualTo(Duration.ofHours(1));

        var anthropic = FailoverPolicy.classify(new StatusException(400, "Your credit balance is too low to access the Anthropic API"));
        assertThat(anthropic.kind()).isEqualTo(FailoverPolicy.Kind.QUOTA);
    }

    @Test
    void Gemini의_RESOURCE_EXHAUSTED도_한도로_본다() {
        var v = FailoverPolicy.classify(new RuntimeException("wrapped", new RuntimeException("429 . RESOURCE_EXHAUSTED")));
        assertThat(v.kind()).isEqualTo(FailoverPolicy.Kind.RATE_LIMIT);
    }

    @Test
    void Gemini가_겉_문구로_감싼_서버_오류는_안쪽_이유를_보여준다() {
        var v = FailoverPolicy.classify(new RuntimeException("Failed to generate content",
                new StatusException(503, "503 . This model is currently experiencing high demand.")));
        assertThat(v.kind()).isEqualTo(FailoverPolicy.Kind.UNAVAILABLE);
        assertThat(v.reason()).isEqualTo("503 . This model is currently experiencing high demand.");
    }

    @Test
    void 인증_실패와_서버_장애는_넘어가고_잘못된_요청은_넘어가지_않는다() {
        assertThat(FailoverPolicy.classify(new StatusException(401, "invalid x-api-key")).kind()).isEqualTo(FailoverPolicy.Kind.AUTH);
        assertThat(FailoverPolicy.classify(new StatusException(529, "Overloaded")).kind()).isEqualTo(FailoverPolicy.Kind.UNAVAILABLE);
        assertThat(FailoverPolicy.classify(new RuntimeException(new java.net.ConnectException("Connection refused"))).kind())
                .isEqualTo(FailoverPolicy.Kind.UNAVAILABLE);
        assertThat(FailoverPolicy.classify(new StatusException(400, "prompt is too long")).kind()).isEqualTo(FailoverPolicy.Kind.FATAL);
        assertThat(FailoverPolicy.classify(new IllegalStateException("모델 응답을 JSON 으로 읽지 못함")).kind())
                .isEqualTo(FailoverPolicy.Kind.FATAL);
    }
}
