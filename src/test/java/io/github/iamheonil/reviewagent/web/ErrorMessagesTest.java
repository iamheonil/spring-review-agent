package io.github.iamheonil.reviewagent.web;

import java.io.IOException;
import java.net.UnknownHostException;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ErrorMessagesTest {

    @Test
    void Canceled는_시간_초과로_풀어서_알려준다() {
        String m = ErrorMessages.explain(new RuntimeException("Failed to generate content", new IOException("Canceled")));
        assertThat(m).startsWith("응답 없음 (시간 초과)").endsWith("Failed to generate content (Canceled)");
    }

    @Test
    void 주소를_못_찾으면_DNS라고_알려준다() {
        String m = ErrorMessages.explain(new RuntimeException("x", new UnknownHostException("generativelanguage.googleapis.com")));
        assertThat(m).startsWith("서버 주소를 찾지 못함 (DNS)");
    }

    @Test
    void API가_돌려준_오류는_그대로() {
        String m = ErrorMessages.explain(new RuntimeException("Failed to generate content", new RuntimeException("400 . API key not valid")));
        assertThat(m).isEqualTo("Failed to generate content (400 . API key not valid)");
    }
}
