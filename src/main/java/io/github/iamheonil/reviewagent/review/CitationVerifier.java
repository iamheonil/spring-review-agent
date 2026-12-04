package io.github.iamheonil.reviewagent.review;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import io.github.iamheonil.reviewagent.diff.FileDiff;
import io.github.iamheonil.reviewagent.review.StepResults.VerifiedFindings;
import io.github.iamheonil.reviewagent.rules.Rule;

/**
 * LLM 지적을 코드로 다시 확인한다.
 * 1) 근거 규칙이 그 파일에 대해 검색된 규칙 안에 있어야 하고
 * 2) 짚은 줄이 이번 PR에서 실제로 바뀐 줄이어야 하며
 * 3) 규칙에 단서(정규식)가 있으면 그 줄이나 앞뒤 한 줄에 단서가 보여야 하고
 * 4) 같은 줄·같은 규칙 지적은 하나만 남긴다.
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

        Map<String, Map<Integer, String>> contents = files.stream()
                .collect(Collectors.toMap(FileDiff::path,
                        f -> f.lines().stream().collect(Collectors.toMap(l -> l.lineNumber(), l -> l.content(), (a, b) -> a)),
                        (a, b) -> a));

        for (Finding f : findings) {
            Map<String, Rule> allowedRules = rulesByPath.getOrDefault(f.path(), List.of()).stream()
                    .collect(Collectors.toMap(Rule::id, r -> r, (a, b) -> a));
            Rule rule = f.ruleId() == null ? null : allowedRules.get(f.ruleId().trim());
            boolean ruleOk = rule != null;
            boolean lineOk = addedLines.getOrDefault(f.path(), Set.of()).contains(f.line());
            boolean cueOk = ruleOk && cueVisible(rule, contents.getOrDefault(f.path(), Map.of()), f.line());
            boolean firstTime = seen.add(f.path() + ":" + f.line() + ":" + f.ruleId());
            if (ruleOk && lineOk && cueOk && firstTime) {
                kept.add(new Finding(f.ruleId().trim(), f.path(), f.line(), f.message(), f.suggestion()));
            } else if (firstTime) {
                dropped.add(f);
            }
        }
        return new VerifiedFindings(List.copyOf(kept), List.copyOf(dropped));
    }

    static boolean cueVisible(Rule rule, Map<Integer, String> content, int line) {
        if (!rule.hasCue()) {
            return true;
        }
        Pattern cue = Pattern.compile(rule.cue());
        for (int l = line - 1; l <= line + 1; l++) {
            String text = content.get(l);
            if (text != null && cue.matcher(text).find()) {
                return true;
            }
        }
        return false;
    }
}
