package io.github.iamheonil.reviewagent.review;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import io.github.iamheonil.reviewagent.ReviewProperties;
import io.github.iamheonil.reviewagent.diff.DiffLine;
import io.github.iamheonil.reviewagent.diff.FileDiff;
import io.github.iamheonil.reviewagent.diff.Layer;
import io.github.iamheonil.reviewagent.diff.UnifiedDiffParser;
import io.github.iamheonil.reviewagent.impact.CallGraphBuilder;
import io.github.iamheonil.reviewagent.impact.ImpactAnalyzer;
import io.github.iamheonil.reviewagent.impact.ImpactResult;
import io.github.iamheonil.reviewagent.ai.AiSettings;
import io.github.iamheonil.reviewagent.ai.AiSettingsService;
import io.github.iamheonil.reviewagent.job.ReviewJob;
import io.github.iamheonil.reviewagent.job.ReviewJobRepository;
import io.github.iamheonil.reviewagent.job.StepStore;
import io.github.iamheonil.reviewagent.notify.SlackNotifier;
import io.github.iamheonil.reviewagent.report.ReportFormatter;
import io.github.iamheonil.reviewagent.review.StepResults.BugsResult;
import io.github.iamheonil.reviewagent.review.StepResults.DiffResult;
import io.github.iamheonil.reviewagent.review.StepResults.ImpactStep;
import io.github.iamheonil.reviewagent.review.StepResults.JudgeResult;
import io.github.iamheonil.reviewagent.review.StepResults.NotifyResult;
import io.github.iamheonil.reviewagent.review.StepResults.PublishResult;
import io.github.iamheonil.reviewagent.review.StepResults.RetrievedRules;
import io.github.iamheonil.reviewagent.review.StepResults.TestStatus;
import io.github.iamheonil.reviewagent.review.StepResults.TestsResult;
import io.github.iamheonil.reviewagent.review.StepResults.VerifiedFindings;
import io.github.iamheonil.reviewagent.routing.ModelRouter;
import io.github.iamheonil.reviewagent.rules.Rule;
import io.github.iamheonil.reviewagent.rules.RuleRepository;
import io.github.iamheonil.reviewagent.rules.RuleRetriever;
import io.github.iamheonil.reviewagent.scm.ScmClient;
import io.github.iamheonil.reviewagent.testing.RelatedTestFinder;
import io.github.iamheonil.reviewagent.testing.TestRunResult;
import io.github.iamheonil.reviewagent.testing.TestRunner;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * PR 하나를 점검하는 순서.
 * <pre>
 * FETCH_DIFF → IMPACT → RETRIEVE_RULES → JUDGE → VERIFY → RECHECK → BUGS → TESTS ─(실패)→ FAILURE_ANALYSIS → PUBLISH → NOTIFY
 *                                                                 └─ 실패한 테스트만 다시 실행 (최대 maxReruns 회)
 * </pre>
 * 각 단계 결과는 {@link StepStore} 에 저장되어, 실패 후 다시 돌 때 끝난 단계는 건너뛴다.
 */
@Component
public class ReviewPipeline {

    private static final Logger log = LoggerFactory.getLogger(ReviewPipeline.class);

    private final ScmClient scm;
    private final RuleRetriever retriever;
    private final RuleRepository rules;
    private final StandardsJudge judge;
    private final FailureAnalyzer failureAnalyzer;
    private final FindingChecker checker;
    private final BugReviewer bugReviewer;
    private final TestRunner testRunner;
    private final ModelRouter router;
    private final SlackNotifier slack;
    private final StepStore steps;
    private final ReviewProperties properties;
    private final ReviewJobRepository jobs;
    private final AiSettingsService aiSettings;

    public ReviewPipeline(ScmClient scm, RuleRetriever retriever, RuleRepository rules, StandardsJudge judge,
                          FailureAnalyzer failureAnalyzer, FindingChecker checker, BugReviewer bugReviewer, TestRunner testRunner, ModelRouter router,
                          SlackNotifier slack, StepStore steps, ReviewProperties properties,
                          ReviewJobRepository jobs, AiSettingsService aiSettings) {
        this.jobs = jobs;
        this.aiSettings = aiSettings;
        this.scm = scm;
        this.retriever = retriever;
        this.rules = rules;
        this.judge = judge;
        this.failureAnalyzer = failureAnalyzer;
        this.checker = checker;
        this.bugReviewer = bugReviewer;
        this.testRunner = testRunner;
        this.router = router;
        this.slack = slack;
        this.steps = steps;
        this.properties = properties;
    }

    public PublishResult run(ReviewJob job) {
        return run(job, scm);
    }

    /** scm 을 바꿔 끼워 돌린다. 측정은 샘플 앱을 쓰는 LocalScmClient 로 돌린다. */
    public PublishResult run(ReviewJob job, ScmClient scm) {
        DiffResult diff = diff(job, scm);
        ImpactStep impact = impact(job, scm);
        rules(job, scm);
        judge(job, scm);
        verify(job, scm);
        bugs(job, scm);
        TestsResult tests = tests(job, scm);
        if (tests.status() == TestStatus.FAILED) {
            analyzeFailure(job, scm, 1);
        }
        log.debug("작업 {} 파일 {}개, 영향 경로 {}개", job.id(), diff.files().size(), impact.result().paths().size());
        return publish(job, scm, tests.status() == TestStatus.FAILED ? 1 : 0);
    }

    /*
     * 아래 단계 메서드는 하나씩 불러도 된다. LangGraph 워커(agent/)가 Spring 을 "도구"로 쓸 때
     * 이 메서드들을 /internal/tools API 로 부른다. 결과는 StepStore 에 저장되므로 같은 단계를 다시 부르면 저장된 값을 돌려준다.
     */

    /** FETCH_DIFF: 바뀐 파일을 받아 줄 번호·계층을 붙인다. 어떤 모델로 돌렸는지도 이때 남긴다. */
    public DiffResult diff(ReviewJob job, ScmClient scm) {
        ensureLatest(job, scm);
        AiSettings ai = aiSettings.current();
        jobs.recordModel(job.id(), ai.provider().name(), ai.routingEnabled() ? ai.lightModel() + " / " + ai.heavyModel() : ai.activeModel());
        return loadDiff(job, scm);
    }

    private DiffResult loadDiff(ReviewJob job, ScmClient scm) {
        return steps.run(job.id(), "FETCH_DIFF", DiffResult.class, () -> fetchDiff(scm, job));
    }

    /** IMPACT: 호출 그래프로 바뀐 메서드의 영향 경로를 찾는다. 코드를 못 받으면 이 단계만 건너뛴다. */
    public ImpactStep impact(ReviewJob job, ScmClient scm) {
        DiffResult diff = loadDiff(job, scm);
        Path workspace = workspace(job);
        return steps.run(job.id(), "IMPACT", ImpactStep.class, () -> {
            try {
                ensureWorkspace(scm, job, workspace);
                return new ImpactStep(ImpactAnalyzer.analyze(CallGraphBuilder.build(workspace), diff.files()), null);
            } catch (RuntimeException e) {
                log.warn("작업 {} 영향도 분석 생략: {}", job.id(), e.toString());
                return new ImpactStep(ImpactResult.empty(), e.getMessage());
            }
        });
    }

    /** RETRIEVE_RULES: 파일마다 비슷한 표준 규칙을 벡터 검색으로 찾는다 (RAG 의 R). */
    public RetrievedRules rules(ReviewJob job, ScmClient scm) {
        DiffResult diff = loadDiff(job, scm);
        String ruleset = properties.rulesetFor(job.repository());
        return steps.run(job.id(), "RETRIEVE_RULES", RetrievedRules.class, () -> {
            Map<String, List<Rule>> byPath = new LinkedHashMap<>();
            for (FileDiff file : diff.files()) {
                if (file.layer() == Layer.TEST) {
                    byPath.put(file.path(), List.of());   // 테스트 코드는 표준 점검 대상이 아니다 (관례가 다름)
                    continue;
                }
                List<Rule> found = retriever.retrieve(ruleset, file, properties.topK());
                log.info("작업 {} {}: 검색된 규칙 {}개 {}", job.id(), file.path(), found.size(), found.stream().map(Rule::id).toList());
                byPath.put(file.path(), found);
            }
            return new RetrievedRules(byPath);
        });
    }

    /** JUDGE: 파일마다 모델을 골라(라우팅) 바뀐 코드 + 검색된 규칙으로 위반을 판정한다. */
    public JudgeResult judge(ReviewJob job, ScmClient scm) {
        DiffResult diff = loadDiff(job, scm);
        RetrievedRules retrieved = rules(job, scm);
        return steps.run(job.id(), "JUDGE", JudgeResult.class, () -> judgeAll(job, diff, retrieved));
    }

    /** VERIFY + RECHECK: 근거 없는 지적을 코드로 거르고, 단서 없는 규칙의 지적은 LLM 에 한 번 더 묻는다. */
    public VerifiedFindings verify(ReviewJob job, ScmClient scm) {
        DiffResult diff = loadDiff(job, scm);
        RetrievedRules retrieved = rules(job, scm);
        JudgeResult judged = judge(job, scm);
        String ruleset = properties.rulesetFor(job.repository());
        VerifiedFindings cited = steps.run(job.id(), "VERIFY", VerifiedFindings.class,
                () -> CitationVerifier.verify(judged.findings(), diff.files(), retrieved.byPath()));
        return steps.run(job.id(), "RECHECK", VerifiedFindings.class, () -> recheck(job, ruleset, diff, cited));
    }

    /** BUGS: 바뀐 메서드 전체를 보여 주고 실제로 잘못 동작하는 곳을 찾는다. 찾은 것은 하나씩 다시 확인한다. */
    public BugsResult bugs(ReviewJob job, ScmClient scm) {
        if (!properties.bugs()) {
            return BugsResult.empty();
        }
        DiffResult diff = loadDiff(job, scm);
        return steps.run(job.id(), "BUGS", BugsResult.class, () -> findBugs(job, scm, diff));
    }

    private BugsResult findBugs(ReviewJob job, ScmClient scm, DiffResult diff) {
        Path workspace = workspace(job);
        try {
            ensureWorkspace(scm, job, workspace);
        } catch (RuntimeException e) {
            log.warn("작업 {} 코드를 받지 못해 Diff 만으로 버그 점검: {}", job.id(), e.toString());
        }
        Map<String, List<DiffLine>> removed = UnifiedDiffParser.removedLines(
                scm.fetchDiff(job.repository(), job.prNumber(), job.headSha()));
        RelatedCode related = new RelatedCode(workspace);
        String model = router.forFailureAnalysis().model();   // 버그 찾기는 어려운 일이라 라우팅을 켰으면 늘 고성능 모델
        List<Finding> kept = new ArrayList<>();
        List<Finding> dropped = new ArrayList<>();
        List<String> failed = new ArrayList<>();
        for (FileDiff file : diff.files()) {
            if (file.layer() == Layer.TEST) {
                continue;
            }
            String source = readSource(workspace, file.path());
            CodeView view = CodeView.of(file, source, removed.getOrDefault(file.path(), List.of()),
                    related.of(source, file.addedLineNumbers()));
            Set<Integer> keptLines = new HashSet<>();
            for (FileDiff part : view.parts()) {
                List<Finding> found;
                try {
                    found = bugReviewer.find(view, part, model);
                } catch (RuntimeException e) {
                    log.warn("작업 {} 파일 {} 버그 점검 실패: {}", job.id(), file.path(), e.toString());
                    failed.add(file.path());
                    continue;
                }
                for (Finding f : found) {
                    boolean ok = file.addedLineNumbers().contains(f.line()) && !keptLines.contains(f.line())
                            && confirmed(view, f, model);
                    if (ok) {
                        keptLines.add(f.line());
                    }
                    (ok ? kept : dropped).add(f);
                }
            }
        }
        return new BugsResult(kept, dropped, failed.stream().distinct().toList());
    }

    /** 다시 묻다가 실패해도 그 지적만 뺀다. 같은 파일에서 찾은 나머지까지 버리지 않는다. */
    private boolean confirmed(CodeView view, Finding f, String model) {
        try {
            return bugReviewer.confirm(view, f, model);
        } catch (RuntimeException e) {
            log.warn("버그 재확인 실패로 제외 {}:{}: {}", f.path(), f.line(), e.toString());
            return false;
        }
    }

    private static String readSource(Path workspace, String path) {
        Path file = workspace.resolve(path).normalize();
        if (!file.startsWith(workspace) || !Files.isRegularFile(file)) {
            return null;
        }
        return String.join("\n", readLines(file));
    }

    /** TESTS: 관련 테스트만 돌리고, 실패하면 실패한 것만 다시 돌려 불안정 테스트를 가린다. */
    public TestsResult tests(ReviewJob job, ScmClient scm) {
        ImpactStep impact = impact(job, scm);
        return steps.run(job.id(), "TESTS", TestsResult.class, () -> runTests(scm, job, workspace(job), impact));
    }

    /** 실패 원인 분석은 최대 이 횟수까지 범위를 넓혀 다시 할 수 있다. */
    public static final int MAX_FAILURE_ATTEMPTS = 3;

    /**
     * FAILURE_ANALYSIS: 테스트가 끝까지 실패했을 때 원인이 된 바뀐 줄을 찾는다.
     * attempt 가 올라갈수록 Diff 를 더 넓게 다시 본다.
     * 1번째: 바뀐 부분(hunk)만, 2번째: 바뀐 파일 전체, 3번째: 파일 전체 + 실패한 테스트 코드.
     * 다시 할지는 부르는 쪽(LangGraph 워커)이 결과의 suspects 가 비었는지 보고 정한다.
     */
    public FailureAnalysis analyzeFailure(ReviewJob job, ScmClient scm, int attempt) {
        if (attempt < 1 || attempt > MAX_FAILURE_ATTEMPTS) {
            throw new IllegalArgumentException("attempt 는 1~" + MAX_FAILURE_ATTEMPTS + " 이어야 합니다: " + attempt);
        }
        DiffResult diff = loadDiff(job, scm);
        ImpactStep impact = impact(job, scm);
        TestsResult tests = tests(job, scm);
        if (tests.status() != TestStatus.FAILED) {
            throw new IllegalStateException("테스트가 실패하지 않아 원인 분석을 하지 않습니다 (" + tests.status() + ")");
        }
        return steps.run(job.id(), failureStep(attempt), FailureAnalysis.class, () -> {
            try {
                String extra = attempt == 1 ? null : widerContext(scm, job, diff, tests, attempt);
                FailureAnalysis out = failureAnalyzer.analyze(diff.files(), impact.result(), tests.lastRun(),
                        router.forFailureAnalysis().model(), extra);
                return attempt == 1 ? out
                        : new FailureAnalysis("(범위를 넓혀 " + attempt + "번째 분석) " + out.summary(), out.suspects());
            } catch (RuntimeException e) {
                log.warn("작업 {} 실패 원인 분석 실패 ({}번째): {}", job.id(), attempt, e.toString());
                return new FailureAnalysis("원인 분석을 하지 못했습니다 (" + e.getClass().getSimpleName() + ")", List.of());
            }
        });
    }

    static String failureStep(int attempt) {
        return attempt == 1 ? "FAILURE_ANALYSIS" : "FAILURE_ANALYSIS_" + attempt;
    }

    /**
     * PUBLISH + NOTIFY: 리포트를 PR 코멘트로 올리고 Slack 에 요약을 보낸다.
     *
     * @param failureAttempt 리포트에 넣을 원인 분석 회차. 0 이면 넣지 않는다
     */
    public PublishResult publish(ReviewJob job, ScmClient scm, int failureAttempt) {
        String ruleset = properties.rulesetFor(job.repository());
        DiffResult diff = loadDiff(job, scm);
        ImpactStep impact = impact(job, scm);
        JudgeResult judged = judge(job, scm);
        VerifiedFindings verified = verify(job, scm);
        BugsResult bugs = bugs(job, scm);
        TestsResult tests = tests(job, scm);
        FailureAnalysis failure = failureAttempt > 0 && tests.status() == TestStatus.FAILED
                ? analyzeFailure(job, scm, failureAttempt) : null;

        PublishResult published = steps.run(job.id(), "PUBLISH", PublishResult.class, () -> {
            ensureLatest(job, scm);   // 리뷰하는 데 수십 분 걸릴 수 있어서, 올리기 직전에 한 번 더 본다
            String body = ReportFormatter.format(new ReportFormatter.Report(ruleset, job.headSha(), diff, impact, judged,
                    verified, bugs, tests, failure), rules::find);
            String url = scm.upsertComment(job.repository(), job.prNumber(), ReportFormatter.MARKER, body);
            log.info("작업 {} 리포트 등록: {} (지적 {}건, 버그 의심 {}건, 제외 {}건, 테스트 {})", job.id(), url,
                    verified.kept().size(), bugs.kept().size(), verified.dropped().size(), tests.status());
            return new PublishResult(url, verified.kept().size() + bugs.kept().size(), body);
        });

        if (slack.enabled()) {
            steps.run(job.id(), "NOTIFY", NotifyResult.class, () -> {
                slack.send(ReportFormatter.slackSummary(job.repository(), job.prNumber(),
                        scm.pullRequestUrl(job.repository(), job.prNumber()), verified, bugs, tests));
                return new NotifyResult(true);
            });
        }

        deleteQuietly(workspace(job));
        return published;
    }

    /**
     * 리뷰하는 사이 PR 에 새 커밋이 올라왔으면 멈춘다. 그대로 두면 옛 커밋의 결과가 새 커밋의 리뷰 코멘트를 덮어쓴다.
     * 새 커밋은 웹훅으로 따로 들어온 작업이 리뷰한다.
     */
    private void ensureLatest(ReviewJob job, ScmClient scm) {
        scm.latestHeadSha(job.repository(), job.prNumber())
                .filter(latest -> !latest.equalsIgnoreCase(job.headSha()))
                .ifPresent(latest -> {
                    throw new SupersededException(job.headSha(), latest);
                });
    }

    private Path workspace(ReviewJob job) {
        return Path.of(properties.workspaceDir()).resolve("job-" + job.id());
    }

    /** 다시 분석할 때 줄 더 넓은 코드. 바뀐 파일 전체(바뀐 줄은 "+"), 3번째부터는 실패한 테스트 코드도. */
    private String widerContext(ScmClient scm, ReviewJob job, DiffResult diff, TestsResult tests, int attempt) {
        Path workspace = workspace(job);
        ensureWorkspace(scm, job, workspace);
        StringBuilder out = new StringBuilder();
        for (FileDiff file : diff.files()) {
            Path source = workspace.resolve(file.path());
            if (!Files.isRegularFile(source)) {
                continue;
            }
            List<String> lines = readLines(source);
            out.append("### ").append(file.path()).append(" (파일 전체)\n");
            for (int i = 0; i < Math.min(lines.size(), MAX_CONTEXT_LINES); i++) {
                int no = i + 1;
                out.append("L").append(no).append(file.addedLineNumbers().contains(no) ? " + " : "   ")
                        .append(lines.get(i)).append("\n");
            }
            out.append("\n");
        }
        if (attempt >= 3 && tests.lastRun() != null) {
            for (String testClass : tests.lastRun().failedClasses()) {
                findSource(workspace, testClass).ifPresent(path -> {
                    out.append("### ").append(workspace.relativize(path)).append(" (실패한 테스트)\n");
                    readLines(path).stream().limit(MAX_CONTEXT_LINES).forEach(l -> out.append(l).append("\n"));
                    out.append("\n");
                });
            }
        }
        return out.toString();
    }

    private static final int MAX_CONTEXT_LINES = 400;

    private static List<String> readLines(Path path) {
        try {
            return Files.readAllLines(path);
        } catch (IOException e) {
            return List.of();
        }
    }

    /** "com.example.OrderServiceTest" 또는 "OrderServiceTest" → 그 이름의 .java 파일 */
    private static java.util.Optional<Path> findSource(Path workspace, String className) {
        String simple = className.substring(className.lastIndexOf('.') + 1);
        try (Stream<Path> walk = Files.walk(workspace)) {
            return walk.filter(p -> p.getFileName().toString().equals(simple + ".java"))
                    .filter(p -> !p.toString().contains("/.git/"))
                    .findFirst();
        } catch (IOException e) {
            return java.util.Optional.empty();
        }
    }

    private JudgeResult judgeAll(ReviewJob job, DiffResult diff, RetrievedRules retrieved) {
        List<Finding> findings = new ArrayList<>();
        List<String> failed = new ArrayList<>();
        List<String> partial = new ArrayList<>();
        Map<String, String> routes = new LinkedHashMap<>();
        for (FileDiff file : diff.files()) {
            if (file.layer() == Layer.TEST) {
                continue;
            }
            ModelRouter.Route route = router.routeFor(file);
            routes.put(file.path(), route.tier().name());
            var unseen = LlmStandardsJudge.unreviewedAddedLines(file);
            if (!unseen.isEmpty()) {
                partial.add(file.path() + " L" + unseen.first() + "~" + unseen.last());
            }
            try {
                findings.addAll(judge.judge(file, retrieved.byPath().getOrDefault(file.path(), List.of()), route.model()));
            } catch (RuntimeException e) {
                // 모델이 형식에 안 맞는 답을 주는 등 파일 하나 실패로 PR 전체를 막지 않는다
                log.warn("작업 {} 파일 {} 판정 실패: {}", job.id(), file.path(), e.toString());
                failed.add(file.path());
            }
        }
        if (!routes.isEmpty() && failed.size() == routes.size()) {
            throw new IllegalStateException("모든 파일 판정 실패 (모델 연결 확인 필요)");
        }
        return new JudgeResult(findings, failed, routes, partial);
    }

    /**
     * 단서(정규식)가 없는 규칙의 지적은 LLM 에 "이 줄이 이 규칙을 어겼나?"만 따로 물어 한 번 더 거른다.
     * 단서가 있는 규칙은 이미 코드로 확인했으므로 건너뛴다.
     */
    private VerifiedFindings recheck(ReviewJob job, String ruleset, DiffResult diff, VerifiedFindings cited) {
        if (!properties.recheck()) {
            return cited;
        }
        Map<String, FileDiff> files = new LinkedHashMap<>();
        diff.files().forEach(f -> files.put(f.path(), f));
        List<Finding> kept = new ArrayList<>();
        List<Finding> dropped = new ArrayList<>(cited.dropped());
        for (Finding f : cited.kept()) {
            Rule rule = rules.find(ruleset, f.ruleId()).orElse(null);
            if (rule == null || rule.hasCue()) {
                kept.add(f);
                continue;
            }
            boolean ok;
            try {
                ok = checker.confirm(files.get(f.path()), rule, f, router.routeFor(files.get(f.path())).model());
            } catch (RuntimeException e) {
                log.warn("작업 {} 재확인 실패, 지적 유지 {}:{} {}: {}", job.id(), f.path(), f.line(), f.ruleId(), e.toString());
                ok = true;
            }
            log.info("작업 {} 재확인 {}:{} {} → {}", job.id(), f.path(), f.line(), f.ruleId(), ok ? "유지" : "제외");
            (ok ? kept : dropped).add(f);
        }
        return new VerifiedFindings(kept, dropped);
    }

    /**
     * 관련 테스트를 돌리고, 실패하면 실패한 테스트만 다시 돌린다.
     * 다시 돌려서 통과하면 코드 문제가 아니라 불안정한 테스트(flaky)로 보고, 끝까지 실패하면 원인 분석으로 넘긴다.
     */
    private TestsResult runTests(ScmClient scm, ReviewJob job, Path workspace, ImpactStep impact) {
        if (!properties.tests().enabled()) {
            return new TestsResult(TestStatus.SKIPPED, List.of(), List.of(), List.of(), "테스트 실행 꺼짐 (review.tests.mode=off)");
        }
        try {
            ensureWorkspace(scm, job, workspace);
            List<String> classes = RelatedTestFinder.find(workspace, impact.result().affectedTypes());
            if (classes.isEmpty()) {
                return new TestsResult(TestStatus.NO_TESTS, List.of(), List.of(), List.of(), "바뀐 코드를 참조하는 테스트가 없습니다");
            }
            List<TestRunResult> runs = new ArrayList<>();
            TestRunResult run = testRunner.run(workspace, classes);
            runs.add(run);
            List<String> failing = run.failedClasses();
            for (int i = 0; i < properties.tests().maxReruns() && !run.passed() && canRerun(failing); i++) {
                log.info("작업 {} 실패한 테스트 다시 실행 ({}/{}): {}", job.id(), i + 1, properties.tests().maxReruns(), failing);
                run = testRunner.run(workspace, failing);
                runs.add(run);
                if (run.passed()) {
                    return new TestsResult(TestStatus.FLAKY, classes, runs, failing, "다시 실행했더니 통과");
                }
                failing = run.failedClasses();
            }
            return new TestsResult(run.passed() ? TestStatus.PASSED : TestStatus.FAILED, classes, runs, List.of(), null);
        } catch (RuntimeException e) {
            log.warn("작업 {} 테스트 실행 실패: {}", job.id(), e.toString());
            return new TestsResult(TestStatus.ERROR, List.of(), List.of(), List.of(), e.getMessage());
        }
    }

    /** 빌드 실패·시간 초과는 다시 돌려도 의미가 없다. */
    private static boolean canRerun(List<String> failingClasses) {
        return !failingClasses.isEmpty() && failingClasses.stream().noneMatch(c -> c.startsWith("("));
    }

    private void ensureWorkspace(ScmClient scm, ReviewJob job, Path workspace) {
        if (Files.isDirectory(workspace.resolve(".git"))) {
            return;
        }
        deleteQuietly(workspace);
        scm.checkout(job.repository(), job.headSha(), workspace);
    }

    private DiffResult fetchDiff(ScmClient scm, ReviewJob job) {
        List<FileDiff> all = UnifiedDiffParser.parse(scm.fetchDiff(job.repository(), job.prNumber(), job.headSha()));
        List<FileDiff> reviewable = new ArrayList<>();
        List<String> skipped = new ArrayList<>();
        for (FileDiff file : all) {
            boolean codeFile = file.path().endsWith(".java") || file.layer() == Layer.MAPPER_XML;
            if (codeFile && reviewable.size() < properties.maxFiles()) {
                reviewable.add(file);
            } else {
                skipped.add(file.path());
            }
        }
        return new DiffResult(reviewable, skipped);
    }

    static void deleteQuietly(Path dir) {
        if (!Files.exists(dir)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(dir)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        } catch (IOException e) {
            log.debug("작업 폴더 삭제 실패 {}", dir, e);
        }
    }
}
