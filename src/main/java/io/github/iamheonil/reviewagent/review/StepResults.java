package io.github.iamheonil.reviewagent.review;

import java.util.List;
import java.util.Map;

import io.github.iamheonil.reviewagent.diff.FileDiff;
import io.github.iamheonil.reviewagent.impact.ImpactResult;
import io.github.iamheonil.reviewagent.rules.Rule;
import io.github.iamheonil.reviewagent.testing.TestRunResult;

/** 단계별 결과. review_step 테이블에 JSON 으로 저장된다. */
public final class StepResults {

    private StepResults() {
    }

    public record DiffResult(List<FileDiff> files, List<String> skippedFiles) {
    }

    /** error 가 있으면 영향도 분석을 못 한 것 (코드 받기 실패 등). 리뷰는 계속한다. */
    public record ImpactStep(ImpactResult result, String error) {
    }

    public record RetrievedRules(Map<String, List<Rule>> byPath) {
    }

    /** routes: 파일 경로 → 판정에 쓴 모델 등급 (DEFAULT, LIGHT, HEAVY) */
    /**
     * @param partialFiles 너무 길어서 끝까지 못 본 파일과 못 본 줄 ("a/Big.java L2001~2400"). 예전에 저장된 결과에는 없을 수 있다(null)
     */
    public record JudgeResult(List<Finding> findings, List<String> failedFiles, Map<String, String> routes, List<String> partialFiles) {
        public JudgeResult(List<Finding> findings, List<String> failedFiles, Map<String, String> routes) {
            this(findings, failedFiles, routes, List.of());
        }

        public List<String> partialFiles() {
            return partialFiles == null ? List.of() : partialFiles;
        }
    }

    /** dropped: 근거 규칙이 검색 결과에 없거나, 바뀌지 않은 줄을 짚은 지적. 리포트에 개수만 보여 준다. */
    public record VerifiedFindings(List<Finding> kept, List<Finding> dropped) {
    }

    /** 버그 점검 결과. dropped 는 다시 확인했더니 아니었던 것, failedFiles 는 모델 답을 못 받아 못 본 파일. */
    public record BugsResult(List<Finding> kept, List<Finding> dropped, List<String> failedFiles) {
        public static BugsResult empty() {
            return new BugsResult(List.of(), List.of(), List.of());
        }
    }

    public enum TestStatus { SKIPPED, NO_TESTS, PASSED, FLAKY, FAILED, ERROR }

    /**
     * @param runs  실행 기록. 첫 번째가 전체 관련 테스트, 그 뒤는 실패한 테스트만 다시 돌린 것
     * @param flaky 다시 돌렸더니 통과한 테스트 클래스
     */
    public record TestsResult(TestStatus status, List<String> testClasses, List<TestRunResult> runs, List<String> flaky,
                              String note) {

        public TestRunResult lastRun() {
            return runs.isEmpty() ? null : runs.getLast();
        }
    }

    /** report: PR 에 단 리포트 원문 (화면에서 다시 보여 줌) */
    public record PublishResult(String commentUrl, int findings, String report) {
    }

    public record NotifyResult(boolean sent) {
    }
}
