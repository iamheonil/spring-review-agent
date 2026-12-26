package io.github.iamheonil.reviewagent.report;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.stream.Collectors;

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

/** PR 코멘트(Markdown)와 Slack 요약을 만든다. */
public final class ReportFormatter {

    public static final String MARKER = "<!-- spring-review-agent -->";
    static final int MAX_PATHS = 10;
    static final int MAX_FAILURES = 10;

    /** failure 는 테스트가 실패했을 때만 있다. */
    public record Report(String ruleset, String headSha, DiffResult diff, ImpactStep impact, JudgeResult judged,
                         VerifiedFindings verified, BugsResult bugs, TestsResult tests, FailureAnalysis failure) {
    }

    private ReportFormatter() {
    }

    public static String format(Report r, BiFunction<String, String, Optional<Rule>> ruleLookup) {
        StringBuilder md = new StringBuilder(MARKER).append('\n');
        md.append("## 리뷰 에이전트 점검 결과\n\n");
        md.append(headline(r.verified(), r.bugs(), r.tests())).append("\n\n");
        bugs(md, r.bugs());
        standards(md, r, ruleLookup);
        impact(md, r.impact());
        tests(md, r.tests(), r.failure());
        footer(md, r);
        return md.toString();
    }

    private static String headline(VerifiedFindings verified, BugsResult bugs, TestsResult tests) {
        String standards = verified.kept().isEmpty() ? "표준 위반 없음" : "표준 위반 **" + verified.kept().size() + "건**";
        String test = switch (tests.status()) {
            case PASSED -> "관련 테스트 통과";
            case FAILED -> "관련 테스트 **실패**";
            case FLAKY -> "관련 테스트 통과 (불안정 테스트 있음)";
            case NO_TESTS -> "관련 테스트 없음";
            case ERROR -> "테스트 실행 오류";
            case SKIPPED -> "테스트 실행 안 함";
        };
        String bug = bugs.kept().isEmpty() ? "" : "버그 의심 **" + bugs.kept().size() + "건** · ";
        return bug + standards + " · " + test;
    }

    /** 버그 의심은 규칙처럼 근거 문서가 없어서, 어떤 상황에 무엇이 잘못되는지를 그대로 보여 주고 사람이 판단하게 한다. */
    private static void bugs(StringBuilder md, BugsResult bugs) {
        if (bugs.kept().isEmpty()) {
            return;
        }
        md.append("### 버그 의심\n\n| 위치 | 어떤 상황에 무엇이 잘못되나 | 고치는 방법 |\n|---|---|---|\n");
        bugs.kept().forEach(f -> md.append("| `").append(f.path()).append(":").append(f.line()).append("` | ")
                .append(escape(f.message())).append(" | ").append(escape(f.suggestion())).append(" |\n"));
        md.append("\n");
    }

    private static void standards(StringBuilder md, Report r, BiFunction<String, String, Optional<Rule>> ruleLookup) {
        List<Finding> kept = r.verified().kept().stream()
                .sorted(Comparator.comparing(Finding::path).thenComparingInt(Finding::line))
                .toList();
        md.append("### 표준 점검 (`").append(r.ruleset()).append("`)\n\n");
        if (kept.isEmpty()) {
            md.append("바뀐 코드에서 위반을 찾지 못했어요.\n\n");
            return;
        }
        md.append("| 위치 | 규칙 | 내용 |\n|---|---|---|\n");
        for (Finding f : kept) {
            String title = ruleLookup.apply(r.ruleset(), f.ruleId()).map(Rule::title).orElse("");
            md.append("| `").append(f.path()).append(":").append(f.line()).append("` | ")
                    .append(f.ruleId()).append(" ").append(escape(title)).append(" | ")
                    .append(escape(f.message())).append(" |\n");
        }
        md.append("\n<details><summary>고치는 방법과 근거</summary>\n\n");
        for (Finding f : kept) {
            md.append("- `").append(f.path()).append(":").append(f.line()).append("` ")
                    .append(f.ruleId()).append(": ").append(oneLine(f.suggestion()));
            ruleLookup.apply(r.ruleset(), f.ruleId()).ifPresent(rule -> md.append(" (근거: ").append(rule.source()).append(")"));
            md.append('\n');
        }
        md.append("\n</details>\n\n");
    }

    private static void impact(StringBuilder md, ImpactStep impact) {
        md.append("### 영향 범위\n\n");
        if (impact.error() != null) {
            md.append("코드를 받지 못해 분석하지 못했어요. (").append(oneLine(impact.error())).append(")\n\n");
            return;
        }
        var result = impact.result();
        if (result.changedMethods().isEmpty()) {
            md.append("바뀐 메서드가 없어요. (필드·import 등만 바뀜)\n\n");
            return;
        }
        md.append("바뀐 메서드 ").append(result.changedMethods().size()).append("개 → 호출 경로 ")
                .append(result.paths().size()).append("개\n\n");
        if (!result.paths().isEmpty()) {
            md.append("<details><summary>호출 경로 (진입점 → 바뀐 메서드)</summary>\n\n");
            result.paths().stream().limit(MAX_PATHS).forEach(p -> md.append("- `").append(p).append("`\n"));
            if (result.paths().size() > MAX_PATHS) {
                md.append("- 외 ").append(result.paths().size() - MAX_PATHS).append("개\n");
            }
            md.append("\n</details>\n\n");
        }
    }

    private static void tests(StringBuilder md, TestsResult tests, FailureAnalysis failure) {
        md.append("### 관련 테스트\n\n");
        switch (tests.status()) {
            case SKIPPED, NO_TESTS, ERROR -> {
                md.append(oneLine(tests.note())).append("\n\n");
                return;
            }
            default -> {
            }
        }
        TestRunResult first = tests.runs().getFirst();
        md.append("테스트 클래스 ").append(tests.testClasses().size()).append("개 실행 (")
                .append(first.durationMs() / 1000).append("초)");
        if (tests.runs().size() > 1) {
            md.append(", 실패한 테스트 다시 실행 ").append(tests.runs().size() - 1).append("회");
        }
        md.append("\n\n");
        if (tests.status() == TestStatus.FLAKY) {
            md.append("처음엔 실패했지만 다시 돌렸더니 통과했어요. 불안정한 테스트일 수 있어요: `")
                    .append(String.join("`, `", tests.flaky())).append("`\n\n");
        }
        if (tests.status() == TestStatus.FAILED) {
            md.append("**실패**\n\n");
            tests.lastRun().failures().stream().limit(MAX_FAILURES).forEach(f -> md.append("- `").append(oneLine(f)).append("`\n"));
            md.append('\n');
            if (failure != null) {
                md.append("**원인 분석**: ").append(oneLine(failure.summary())).append("\n\n");
                failure.suspects().forEach(s -> md.append("- `").append(s.path()).append(":").append(s.line()).append("` ")
                        .append(oneLine(s.reason())).append('\n'));
                if (!failure.suspects().isEmpty()) {
                    md.append('\n');
                }
            }
        }
    }

    private static void footer(StringBuilder md, Report r) {
        if (!r.judged().partialFiles().isEmpty()) {
            md.append("> 너무 길어서 끝까지 점검하지 못한 곳이 있어요. 이 부분은 직접 봐 주세요: ")
                    .append(r.judged().partialFiles().stream().map(p -> "`" + p + "`").collect(Collectors.joining(", ")))
                    .append("\n\n");
        }
        md.append("<sub>점검 파일 ").append(r.diff().files().size()).append("개");
        if (!r.diff().skippedFiles().isEmpty()) {
            md.append(" · 건너뜀 ").append(r.diff().skippedFiles().size()).append("개");
        }
        if (!r.judged().failedFiles().isEmpty()) {
            md.append(" · 판정 실패 ").append(r.judged().failedFiles().size()).append("개");
        }
        if (!r.bugs().failedFiles().isEmpty()) {
            md.append(" · 버그 점검 실패 ").append(r.bugs().failedFiles().size()).append("개");
        }
        if (!r.verified().dropped().isEmpty()) {
            md.append(" · 근거 확인·재확인에서 뺀 지적 ").append(r.verified().dropped().size()).append("건");
        }
        Map<String, Long> tiers = r.judged().routes().values().stream()
                .collect(Collectors.groupingBy(Function.identity(), Collectors.counting()));
        if (tiers.containsKey("LIGHT") || tiers.containsKey("HEAVY")) {
            md.append(" · 가벼운 모델 ").append(tiers.getOrDefault("LIGHT", 0L)).append("개 / 고성능 모델 ")
                    .append(tiers.getOrDefault("HEAVY", 0L)).append("개");
        }
        md.append(" · 커밋 `").append(r.headSha(), 0, Math.min(7, r.headSha().length())).append("`");
        md.append(" · 머지 판단은 리뷰어가 해 주세요</sub>\n");
    }

    public static String slackSummary(String repository, int prNumber, String prUrl, VerifiedFindings verified, BugsResult bugs, TestsResult tests) {
        return "*" + repository + " #" + prNumber + "* 리뷰 완료: " + headline(verified, bugs, tests).replace("**", "*")
                + "\n" + prUrl;
    }

    private static String escape(String s) {
        return oneLine(s).replace("|", "\\|");
    }

    private static String oneLine(String s) {
        return s == null ? "" : s.replace('\n', ' ').trim();
    }
}
