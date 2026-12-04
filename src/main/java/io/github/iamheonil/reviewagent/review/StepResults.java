package io.github.iamheonil.reviewagent.review;

import java.util.List;
import java.util.Map;

import io.github.iamheonil.reviewagent.diff.FileDiff;
import io.github.iamheonil.reviewagent.rules.Rule;

/** 단계별 결과. review_step 테이블에 JSON 으로 저장된다. */
public final class StepResults {

    private StepResults() {
    }

    public record DiffResult(List<FileDiff> files, List<String> skippedFiles) {
    }

    public record RetrievedRules(Map<String, List<Rule>> byPath) {
    }

    public record JudgeResult(List<Finding> findings, List<String> failedFiles) {
    }

    /** dropped: 근거 규칙이 검색 결과에 없거나, 바뀌지 않은 줄을 짚은 지적. 리포트에 개수만 보여 준다. */
    public record VerifiedFindings(List<Finding> kept, List<Finding> dropped) {
    }

    public record PublishResult(String commentUrl, int findings) {
    }
}
