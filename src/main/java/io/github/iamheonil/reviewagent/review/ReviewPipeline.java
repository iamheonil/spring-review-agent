package io.github.iamheonil.reviewagent.review;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import io.github.iamheonil.reviewagent.ReviewProperties;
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
 * FETCH_DIFF → IMPACT → RETRIEVE_RULES → JUDGE → VERIFY → RECHECK → TESTS ─(실패)→ FAILURE_ANALYSIS → PUBLISH → NOTIFY
 *                                                          └─ 실패한 테스트만 다시 실행 (최대 maxReruns 회)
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
    private final TestRunner testRunner;
    private final ModelRouter router;
    private final SlackNotifier slack;
    private final StepStore steps;
    private final ReviewProperties properties;
    private final ReviewJobRepository jobs;
    private final AiSettingsService aiSettings;

    public ReviewPipeline(ScmClient scm, RuleRetriever retriever, RuleRepository rules, StandardsJudge judge,
                          FailureAnalyzer failureAnalyzer, FindingChecker checker, TestRunner testRunner, ModelRouter router,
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
        AiSettings ai = aiSettings.current();
        jobs.recordModel(job.id(), ai.provider().name(), ai.routingEnabled() ? ai.lightModel() + " / " + ai.heavyModel() : ai.activeModel());
        String ruleset = properties.rulesetFor(job.repository());
        Path workspace = Path.of(properties.workspaceDir()).resolve("job-" + job.id());

        DiffResult diff = steps.run(job.id(), "FETCH_DIFF", DiffResult.class, () -> fetchDiff(scm, job));

        ImpactStep impact = steps.run(job.id(), "IMPACT", ImpactStep.class, () -> {
            try {
                ensureWorkspace(scm, job, workspace);
                return new ImpactStep(ImpactAnalyzer.analyze(CallGraphBuilder.build(workspace), diff.files()), null);
            } catch (RuntimeException e) {
                log.warn("작업 {} 영향도 분석 생략: {}", job.id(), e.toString());
                return new ImpactStep(ImpactResult.empty(), e.getMessage());
            }
        });

        RetrievedRules retrieved = steps.run(job.id(), "RETRIEVE_RULES", RetrievedRules.class, () -> {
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

        JudgeResult judged = steps.run(job.id(), "JUDGE", JudgeResult.class, () -> judgeAll(job, diff, retrieved));

        VerifiedFindings cited = steps.run(job.id(), "VERIFY", VerifiedFindings.class,
                () -> CitationVerifier.verify(judged.findings(), diff.files(), retrieved.byPath()));

        VerifiedFindings verified = steps.run(job.id(), "RECHECK", VerifiedFindings.class,
                () -> recheck(job, ruleset, diff, cited));

        TestsResult tests = steps.run(job.id(), "TESTS", TestsResult.class, () -> runTests(scm, job, workspace, impact));

        FailureAnalysis failure = tests.status() == TestStatus.FAILED
                ? steps.run(job.id(), "FAILURE_ANALYSIS", FailureAnalysis.class, () -> {
                    try {
                        return failureAnalyzer.analyze(diff.files(), impact.result(), tests.lastRun(),
                                router.forFailureAnalysis().model());
                    } catch (RuntimeException e) {
                        log.warn("작업 {} 실패 원인 분석 실패: {}", job.id(), e.toString());
                        return new FailureAnalysis("원인 분석을 하지 못했습니다 (" + e.getClass().getSimpleName() + ")", List.of());
                    }
                })
                : null;

        PublishResult published = steps.run(job.id(), "PUBLISH", PublishResult.class, () -> {
            String body = ReportFormatter.format(new ReportFormatter.Report(ruleset, job.headSha(), diff, impact, judged,
                    verified, tests, failure), rules::find);
            String url = scm.upsertComment(job.repository(), job.prNumber(), ReportFormatter.MARKER, body);
            log.info("작업 {} 리포트 등록: {} (지적 {}건, 제외 {}건, 테스트 {})", job.id(), url,
                    verified.kept().size(), verified.dropped().size(), tests.status());
            return new PublishResult(url, verified.kept().size(), body);
        });

        if (slack.enabled()) {
            steps.run(job.id(), "NOTIFY", NotifyResult.class, () -> {
                slack.send(ReportFormatter.slackSummary(job.repository(), job.prNumber(),
                        scm.pullRequestUrl(job.repository(), job.prNumber()), verified, tests));
                return new NotifyResult(true);
            });
        }

        deleteQuietly(workspace);
        return published;
    }

    private JudgeResult judgeAll(ReviewJob job, DiffResult diff, RetrievedRules retrieved) {
        List<Finding> findings = new ArrayList<>();
        List<String> failed = new ArrayList<>();
        Map<String, String> routes = new LinkedHashMap<>();
        for (FileDiff file : diff.files()) {
            if (file.layer() == Layer.TEST) {
                continue;
            }
            ModelRouter.Route route = router.routeFor(file);
            routes.put(file.path(), route.tier().name());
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
        return new JudgeResult(findings, failed, routes);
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
        List<FileDiff> all = UnifiedDiffParser.parse(scm.fetchDiff(job.repository(), job.prNumber()));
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
