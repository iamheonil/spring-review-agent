package io.github.iamheonil.reviewagent.report;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import io.github.iamheonil.reviewagent.review.Finding;
import io.github.iamheonil.reviewagent.review.StepResults.DiffResult;
import io.github.iamheonil.reviewagent.review.StepResults.JudgeResult;
import io.github.iamheonil.reviewagent.review.StepResults.VerifiedFindings;
import io.github.iamheonil.reviewagent.rules.Rule;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ReportFormatterTest {

    @Test
    void 지적과_근거와_제외_건수를_보여준다() {
        Rule rule = new Rule("team", "SEC-001", "SQL 을 문자열로 이어 붙이지 않는다", Set.of("all"), "b", "팀 표준 4.1절");
        Finding f = new Finding("SEC-001", "a/OrderMapper.java", 7, "입력값을 | 로 이어 붙임", "#{} 로 바인딩");
        String md = ReportFormatter.format("team", "abcdef1234", new DiffResult(List.of(), List.of("x.png")),
                new JudgeResult(List.of(f), List.of()),
                new VerifiedFindings(List.of(f), List.of(new Finding("X", "p", 1, "m", "s"))),
                (rs, id) -> id.equals("SEC-001") ? Optional.of(rule) : Optional.empty());

        assertThat(md).startsWith(ReportFormatter.MARKER)
                .contains("**1건**")
                .contains("`a/OrderMapper.java:7` | SEC-001 SQL 을 문자열로 이어 붙이지 않는다 | 입력값을 \\| 로 이어 붙임")
                .contains("근거: 팀 표준 4.1절")
                .contains("근거를 확인하지 못해 뺀 지적 1건")
                .contains("건너뜀 1개")
                .contains("`abcdef1`");
    }
}
