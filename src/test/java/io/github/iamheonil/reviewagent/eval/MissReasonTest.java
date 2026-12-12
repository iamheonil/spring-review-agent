package io.github.iamheonil.reviewagent.eval;

import java.util.List;
import java.util.Map;
import java.util.Set;

import io.github.iamheonil.reviewagent.review.StepResults.JudgeResult;
import io.github.iamheonil.reviewagent.rules.Rule;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** 놓친 지적을 "검색 안 됨(RAG) / AI 안 짚음(판정) / 판정 실패"로 나눠야 어디를 고칠지 보인다. */
class MissReasonTest {

    static final EvalCase.Expected EXPECTED = new EvalCase.Expected("PERF-001", "a/CartItemServiceImpl.java", List.of("findById"));
    static final Rule PERF = new Rule("spring-common", "PERF-001", "N+1", Set.of("service"), "본문", "출처");
    static final Rule TX = new Rule("spring-common", "TX-001", "readOnly", Set.of("service"), "본문", "출처");

    @Test
    void 판정이_실패한_파일이면_판정_실패() {
        JudgeResult judged = new JudgeResult(List.of(), List.of("a/CartItemServiceImpl.java"), Map.of());
        assertThat(EvalService.missReason(EXPECTED, judged, Map.of("a/CartItemServiceImpl.java", List.of(PERF))))
                .isEqualTo(EvalService.MISS_JUDGE_FAILED);
    }

    @Test
    void 정답_규칙이_검색_후보에_없으면_검색_안_됨_있으면_AI_안_짚음() {
        JudgeResult judged = new JudgeResult(List.of(), List.of(), Map.of());
        assertThat(EvalService.missReason(EXPECTED, judged, Map.of("a/CartItemServiceImpl.java", List.of(TX))))
                .isEqualTo(EvalService.MISS_NOT_RETRIEVED);
        assertThat(EvalService.missReason(EXPECTED, judged, Map.of("a/CartItemServiceImpl.java", List.of(TX, PERF))))
                .isEqualTo(EvalService.MISS_NOT_FLAGGED);
    }
}
