package io.github.iamheonil.reviewagent.report;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.function.BiFunction;

import io.github.iamheonil.reviewagent.review.Finding;
import io.github.iamheonil.reviewagent.review.StepResults.DiffResult;
import io.github.iamheonil.reviewagent.review.StepResults.JudgeResult;
import io.github.iamheonil.reviewagent.review.StepResults.VerifiedFindings;
import io.github.iamheonil.reviewagent.rules.Rule;

/** PR 코멘트(Markdown)를 만든다. */
public final class ReportFormatter {

    public static final String MARKER = "<!-- spring-review-agent -->";

    private ReportFormatter() {
    }

    public static String format(String ruleset, String headSha, DiffResult diff, JudgeResult judged,
                                VerifiedFindings verified, BiFunction<String, String, Optional<Rule>> ruleLookup) {
        StringBuilder md = new StringBuilder(MARKER).append('\n');
        List<Finding> kept = verified.kept().stream()
                .sorted(Comparator.comparing(Finding::path).thenComparingInt(Finding::line))
                .toList();

        md.append("## 표준 점검 결과\n\n");
        if (kept.isEmpty()) {
            md.append("규칙 세트 `").append(ruleset).append("` 기준으로 바뀐 코드에서 위반을 찾지 못했어요.\n\n");
        } else {
            md.append("규칙 세트 `").append(ruleset).append("` 기준 **").append(kept.size()).append("건**을 찾았어요.\n\n");
            md.append("| 위치 | 규칙 | 내용 |\n|---|---|---|\n");
            for (Finding f : kept) {
                String title = ruleLookup.apply(ruleset, f.ruleId()).map(Rule::title).orElse("");
                md.append("| `").append(f.path()).append(":").append(f.line()).append("` | ")
                        .append(f.ruleId()).append(" ").append(escape(title)).append(" | ")
                        .append(escape(f.message())).append(" |\n");
            }
            md.append("\n<details><summary>고치는 방법과 근거</summary>\n\n");
            for (Finding f : kept) {
                Optional<Rule> rule = ruleLookup.apply(ruleset, f.ruleId());
                md.append("- `").append(f.path()).append(":").append(f.line()).append("` ")
                        .append(f.ruleId()).append(": ").append(oneLine(f.suggestion()));
                rule.ifPresent(r -> md.append(" (근거: ").append(r.source()).append(")"));
                md.append('\n');
            }
            md.append("\n</details>\n\n");
        }

        md.append("<sub>점검 파일 ").append(diff.files().size()).append("개");
        if (!diff.skippedFiles().isEmpty()) {
            md.append(" · 건너뜀 ").append(diff.skippedFiles().size()).append("개");
        }
        if (!judged.failedFiles().isEmpty()) {
            md.append(" · 판정 실패 ").append(judged.failedFiles().size()).append("개");
        }
        if (!verified.dropped().isEmpty()) {
            md.append(" · 근거를 확인하지 못해 뺀 지적 ").append(verified.dropped().size()).append("건");
        }
        md.append(" · 커밋 `").append(headSha, 0, Math.min(7, headSha.length())).append("`");
        md.append(" · 최종 판단은 리뷰어가 해 주세요</sub>\n");
        return md.toString();
    }

    private static String escape(String s) {
        return oneLine(s).replace("|", "\\|");
    }

    private static String oneLine(String s) {
        return s == null ? "" : s.replace('\n', ' ').trim();
    }
}
