package io.github.iamheonil.reviewagent.review;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import io.github.iamheonil.reviewagent.diff.FileDiff;
import io.github.iamheonil.reviewagent.review.StepResults.VerifiedFindings;
import io.github.iamheonil.reviewagent.rules.Rule;

/**
 * LLM 지적을 코드로 다시 확인한다.
 * 1) 근거 규칙이 그 파일에 대해 검색된 규칙 안에 있어야 하고
 * 2) 짚은 줄이 이번 PR에서 실제로 바뀐 줄이어야 하며
 * 3) 같은 줄·같은 규칙 지적은 하나만 남긴다.
 */
public final class CitationVerifier {

    private CitationVerifier() {
    }

    public static VerifiedFindings verify(List<Finding> findings, List<FileDiff> files, Map<String, List<Rule>> rulesByPath) {
        Map<String, Set<Integer>> addedLines = files.stream()
                .collect(Collectors.toMap(FileDiff::path, FileDiff::addedLineNumbers, (a, b) -> a));

        List<Finding> kept = new ArrayList<>();
        List<Finding> dropped = new ArrayList<>();
        Set<String> seen = new java.util.HashSet<>();

        for (Finding f : findings) {
            Set<String> allowedRules = rulesByPath.getOrDefault(f.path(), List.of()).stream()
                    .map(Rule::id)
                    .collect(Collectors.toSet());
            boolean ruleOk = f.ruleId() != null && allowedRules.contains(f.ruleId().trim());
            boolean lineOk = addedLines.getOrDefault(f.path(), Set.of()).contains(f.line());
            boolean firstTime = seen.add(f.path() + ":" + f.line() + ":" + f.ruleId());
            if (ruleOk && lineOk && firstTime) {
                kept.add(new Finding(f.ruleId().trim(), f.path(), f.line(), f.message(), f.suggestion()));
            } else if (firstTime) {
                dropped.add(f);
            }
        }
        return new VerifiedFindings(List.copyOf(kept), List.copyOf(dropped));
    }
}
