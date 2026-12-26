package io.github.iamheonil.reviewagent.report;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import io.github.iamheonil.reviewagent.impact.ImpactResult;
import io.github.iamheonil.reviewagent.review.FailureAnalysis;
import io.github.iamheonil.reviewagent.review.Finding;
import io.github.iamheonil.reviewagent.review.StepResults.BugsResult;
import io.github.iamheonil.reviewagent.review.StepResults.DiffResult;
import io.github.iamheonil.reviewagent.review.StepResults.ImpactStep;
import io.github.iamheonil.reviewagent.review.StepResults.JudgeResult;
import io.github.iamheonil.reviewagent.review.StepResults.TestStatus;
import io.github.iamheonil.reviewagent.review.StepResults.TestsResult;
import io.github.iamheonil.reviewagent.review.StepResults.VerifiedFindings;
import io.github.iamheonil.reviewagent.rules.Rule;
import io.github.iamheonil.reviewagent.testing.TestRunResult;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ReportFormatterTest {

    static final Rule RULE = new Rule("team", "SEC-001", "SQL 을 문자열로 이어 붙이지 않는다", Set.of("all"), "b", "팀 표준 4.1절");
    static final Finding FINDING = new Finding("SEC-001", "a/OrderMapper.java", 7, "입력값을 | 로 이어 붙임", "#{} 로 바인딩");

    @Test
    void 지적_영향범위_테스트실패_원인분석을_보여준다() {
        TestRunResult failedRun = new TestRunResult(false, List.of("a.PriceCalculatorTest"),
                List.of("a.PriceCalculatorTest#vip: expected 18000 but was 17000"), "", 3400);
        String md = ReportFormatter.format(new ReportFormatter.Report("team", "abcdef1234",
                        new DiffResult(List.of(), List.of("x.png")),
                        new ImpactStep(new ImpactResult(List.of("PriceCalculator#discount"),
                                List.of("POST /orders → OrderController#create → OrderServiceImpl#create → PriceCalculator#total → PriceCalculator#discount"),
                                Set.of("PriceCalculator")), null),
                        new JudgeResult(List.of(FINDING), List.of(), Map.of("a", "LIGHT", "b", "HEAVY")),
                        new VerifiedFindings(List.of(FINDING), List.of(new Finding("X", "p", 1, "m", "s"))), BugsResult.empty(),
                        new TestsResult(TestStatus.FAILED, List.of("a.PriceCalculatorTest"), List.of(failedRun, failedRun, failedRun), List.of(), null),
                        new FailureAnalysis("VIP 할인율이 15% 로 바뀜", List.of(new FailureAnalysis.Suspect("a/PriceCalculator.java", 12, "할인율 변경")))),
                (rs, id) -> id.equals("SEC-001") ? Optional.of(RULE) : Optional.empty());

        assertThat(md).startsWith(ReportFormatter.MARKER)
                .contains("표준 위반 **1건** · 관련 테스트 **실패**")
                .contains("`a/OrderMapper.java:7` | SEC-001 SQL 을 문자열로 이어 붙이지 않는다 | 입력값을 \\| 로 이어 붙임")
                .contains("근거: 팀 표준 4.1절")
                .contains("바뀐 메서드 1개 → 호출 경로 1개")
                .contains("`POST /orders → OrderController#create")
                .contains("실패한 테스트 다시 실행 2회")
                .contains("expected 18000 but was 17000")
                .contains("**원인 분석**: VIP 할인율이 15% 로 바뀜")
                .contains("`a/PriceCalculator.java:12` 할인율 변경")
                .contains("근거 확인·재확인에서 뺀 지적 1건")
                .contains("가벼운 모델 1개 / 고성능 모델 1개")
                .contains("`abcdef1`");
    }

    @Test
    void 테스트를_안_돌렸고_코드를_못_받았을_때() {
        String md = ReportFormatter.format(new ReportFormatter.Report("team", "abc1234",
                        new DiffResult(List.of(), List.of()),
                        new ImpactStep(ImpactResult.empty(), "git fetch 실패"),
                        new JudgeResult(List.of(), List.of(), Map.of()),
                        new VerifiedFindings(List.of(), List.of()), BugsResult.empty(),
                        new TestsResult(TestStatus.SKIPPED, List.of(), List.of(), List.of(), "테스트 실행 꺼짐"), null),
                (rs, id) -> Optional.empty());
        assertThat(md).contains("표준 위반 없음 · 테스트 실행 안 함")
                .contains("코드를 받지 못해 분석하지 못했어요. (git fetch 실패)")
                .contains("테스트 실행 꺼짐")
                .doesNotContain("가벼운 모델");
    }

    @Test
    void 버그_의심은_상황과_결과를_보여주고_제목에도_센다() {
        String md = ReportFormatter.format(new ReportFormatter.Report("team", "abc1234",
                        new DiffResult(List.of(), List.of()),
                        new ImpactStep(ImpactResult.empty(), null),
                        new JudgeResult(List.of(), List.of(), Map.of()),
                        new VerifiedFindings(List.of(), List.of()),
                        new BugsResult(List.of(new Finding("BUG", "a/Page.java", 8, "size 가 null → NPE", "size 를 검사")), List.of(), List.of("b/Fail.java")),
                        new TestsResult(TestStatus.SKIPPED, List.of(), List.of(), List.of(), "꺼짐"), null),
                (rs, id) -> Optional.empty());
        assertThat(md).contains("버그 의심 **1건** · 표준 위반 없음")
                .contains("| `a/Page.java:8` | size 가 null → NPE | size 를 검사 |")
                .contains("버그 점검 실패 1개");
    }

    @Test
    void 너무_길어서_끝까지_못_본_곳은_사람이_보라고_적는다() {
        String md = ReportFormatter.format(new ReportFormatter.Report("team", "abc1234",
                        new DiffResult(List.of(), List.of()),
                        new ImpactStep(ImpactResult.empty(), null),
                        new JudgeResult(List.of(), List.of(), Map.of(), List.of("a/BigService.java L2000~3000")),
                        new VerifiedFindings(List.of(), List.of()), BugsResult.empty(),
                        new TestsResult(TestStatus.SKIPPED, List.of(), List.of(), List.of(), "꺼짐"), null),
                (rs, id) -> Optional.empty());
        assertThat(md).contains("끝까지 점검하지 못한 곳이 있어요").contains("`a/BigService.java L2000~3000`");
    }
}
