package io.github.iamheonil.reviewagent.eval;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledExecutorService;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import io.github.iamheonil.reviewagent.ReviewProperties;
import io.github.iamheonil.reviewagent.ai.AiSettings;
import io.github.iamheonil.reviewagent.ai.AiSettingsService;
import io.github.iamheonil.reviewagent.ai.KeyPool;
import io.github.iamheonil.reviewagent.job.NewReviewJob;
import io.github.iamheonil.reviewagent.job.ReviewJob;
import io.github.iamheonil.reviewagent.job.ReviewJobRepository;
import io.github.iamheonil.reviewagent.job.StepStore;
import io.github.iamheonil.reviewagent.review.BugReviewer;
import io.github.iamheonil.reviewagent.review.FailureAnalysis;
import io.github.iamheonil.reviewagent.review.Finding;
import io.github.iamheonil.reviewagent.review.ReviewPipeline;
import io.github.iamheonil.reviewagent.review.StepResults.BugsResult;
import io.github.iamheonil.reviewagent.review.StepResults.DiffResult;
import io.github.iamheonil.reviewagent.review.StepResults.JudgeResult;
import io.github.iamheonil.reviewagent.review.StepResults.TestStatus;
import io.github.iamheonil.reviewagent.review.StepResults.TestsResult;
import io.github.iamheonil.reviewagent.review.StepResults.VerifiedFindings;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * samples/cases 의 케이스를 실제 파이프라인(실제 모델)으로 돌려
 * 맞힌 지적 / 놓친 지적 / 잘못된 지적, 테스트 실패 감지, 처리 시간을 표로 남긴다.
 * 명령줄({@link EvalRunner})과 화면(측정 탭) 모두 여기를 쓴다. 결과는 eval_run 테이블과 eval-results/*.md 에 남는다.
 */
@Component
public class EvalService {

    private static final Logger log = LoggerFactory.getLogger(EvalService.class);
    static final String REPOSITORY = "eval/demo-app";

    private final ReviewJobRepository jobs;
    private final ReviewPipeline pipeline;
    private final StepStore steps;
    private final LocalScmClient scm;
    private final AiSettingsService aiSettings;
    private final AtomicBoolean running = new AtomicBoolean();
    private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "eval-runner");
        t.setDaemon(true);
        return t;
    });
    private final JdbcClient jdbc;
    private final JsonMapper jsonMapper;
    private final ReviewProperties properties;
    private final Path casesDir;
    private final Path outputDir;
    private final io.github.iamheonil.reviewagent.rules.RuleIndexer indexer;
    private volatile Path lastReport;

    public EvalService(ReviewJobRepository jobs, ReviewPipeline pipeline, StepStore steps,
                       JdbcClient jdbc, JsonMapper jsonMapper, ReviewProperties properties,
                       @Value("${eval.cases-dir:samples/cases}") String casesDir,
                       @Value("${eval.output-dir:eval-results}") String outputDir,
                       @Value("${eval.base-app:samples/demo-app}") String baseApp,
                       io.github.iamheonil.reviewagent.rules.RuleIndexer indexer,
                       AiSettingsService aiSettings) {
        this.jobs = jobs;
        this.pipeline = pipeline;
        this.steps = steps;
        this.scm = new LocalScmClient(Path.of(baseApp));
        this.aiSettings = aiSettings;
        this.jdbc = jdbc;
        this.jsonMapper = jsonMapper;
        this.properties = properties;
        this.casesDir = Path.of(casesDir);
        this.outputDir = Path.of(outputDir);
        this.indexer = indexer;
    }

    /** 마지막 측정 결과 파일. */
    public Path lastReport() {
        return lastReport;
    }

    public boolean isRunning() {
        return running.get();
    }

    /** 화면에서 측정 시작. 백그라운드에서 돌리고 측정 번호를 바로 돌려준다. 이미 돌고 있으면 예외. */
    public long startAsync() {
        markStaleRuns();
        if (!running.compareAndSet(false, true)) {
            throw new IllegalStateException("측정이 이미 돌고 있습니다");
        }
        try {
            long runId = createRun();
            executor.submit(() -> {
                try {
                    evaluate(runId);
                } catch (RuntimeException e) {
                    log.warn("측정 {} 실패", runId, e);
                } finally {
                    running.set(false);
                }
            });
            return runId;
        } catch (RuntimeException e) {
            running.set(false);
            throw e;
        }
    }

    /** 명령줄 측정. 끝날 때까지 기다린다. */
    public Path evaluate() {
        if (!running.compareAndSet(false, true)) {
            throw new IllegalStateException("측정이 이미 돌고 있습니다");
        }
        try {
            return evaluate(createRun());
        } finally {
            running.set(false);
        }
    }

    private long createRun() {
        AiSettings ai = aiSettings.current();
        return jdbc.sql("INSERT INTO eval_run (ai_provider, ai_model) VALUES (:p, :m) RETURNING id")
                .param("p", ai.provider().name()).param("m", ai.describe())
                .query(Long.class).single();
    }

    Path evaluate(long runId) {
        try {
            return doEvaluate(runId);
        } catch (RuntimeException e) {
            jdbc.sql("UPDATE eval_run SET status = 'FAILED', error = :e, finished_at = now() WHERE id = :id")
                    .param("e", e.toString()).param("id", runId).update();
            throw e;
        }
    }

    private Path doEvaluate(long runId) {
        KeyPool.startTracking();
        ScheduledFuture<?> heartbeat = HEARTBEAT.scheduleAtFixedRate(() -> beat(runId), HEARTBEAT_EVERY.toSeconds(),
                HEARTBEAT_EVERY.toSeconds(), TimeUnit.SECONDS);
        try {
            return doEvaluateTracked(runId);
        } finally {
            heartbeat.cancel(false);
            KeyPool.stopTracking();   // 실패로 끝났을 때 스레드에 남기지 않는다
        }
    }

    /** 돌고 있는 측정은 이 간격으로 heartbeat_at 을 고친다. */
    static final Duration HEARTBEAT_EVERY = Duration.ofSeconds(30);
    /** 이만큼 소식이 없는 RUNNING 측정은 중간에 끊긴 것으로 본다 (명령줄 Ctrl+C, 컨테이너 종료 등). */
    static final Duration STALE_AFTER = Duration.ofMinutes(3);

    private static final ScheduledExecutorService HEARTBEAT = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "eval-heartbeat");
        t.setDaemon(true);
        return t;
    });

    private void beat(long runId) {
        try {
            jdbc.sql("UPDATE eval_run SET heartbeat_at = now() WHERE id = :id AND status = 'RUNNING'").param("id", runId).update();
        } catch (RuntimeException e) {
            log.debug("측정 {} heartbeat 실패", runId, e);
        }
    }

    /** 중간에 끊겨 RUNNING 으로 남은 측정을 FAILED 로 정리한다. 정리한 수를 돌려준다. */
    public int markStaleRuns() {
        return jdbc.sql("""
                        UPDATE eval_run SET status = 'FAILED', finished_at = now(),
                               error = '중간에 끊김 (' || :minutes || '분 넘게 소식 없음)'
                         WHERE status = 'RUNNING' AND heartbeat_at < now() - make_interval(mins => :minutes)
                        """).param("minutes", (int) STALE_AFTER.toMinutes()).update();
    }

    /** 예비 키로 넘어간 호출이 있으면 리포트에 남긴다 (모델 칸만 보면 오해하니까). */
    private volatile String answeredBy = "";

    private Path doEvaluateTracked(long runId) {
        String ruleset = properties.defaultRuleset();
        int indexed = indexer.indexedCount(ruleset);
        if (indexed == 0) {
            // 규칙이 색인되지 않았으면 검색 결과가 0개라 LLM 을 부르지도 않고 "지적 0건"이 나온다. 조용히 넘어가지 않는다
            throw new IllegalStateException("규칙 세트 " + ruleset + " 가 색인되지 않았습니다. rulesets 폴더와 임베딩 모델을 확인하세요");
        }
        log.info("규칙 세트 {}: 색인된 규칙 {}건으로 측정 시작", ruleset, indexed);
        List<EvalCase> cases = loadCases();
        jdbc.sql("UPDATE eval_run SET total_cases = :n WHERE id = :id").param("n", cases.size()).param("id", runId).update();
        // 같은 케이스를 다시 측정할 수 있게 이전 측정 작업을 지운다
        jdbc.sql("DELETE FROM review_job WHERE repository = :repo").param("repo", REPOSITORY).update();

        List<CaseResult> results = new ArrayList<>();
        for (int i = 0; i < cases.size(); i++) {
            EvalCase c = cases.get(i);
            int pr = i + 1;
            scm.register(pr, c);
            jobs.enqueue(new NewReviewJob(REPOSITORY, pr, LocalScmClient.headShaFor(pr)));
            ReviewJob job = jobs.claim(REPOSITORY, pr, LocalScmClient.headShaFor(pr)).orElseThrow();
            long started = System.nanoTime();
            String error = null;
            try {
                pipeline.run(job, scm);
                jobs.markDone(job);
            } catch (RuntimeException e) {
                error = e.toString();
                jobs.markFailed(job, error, 1);
            }
            long ms = (System.nanoTime() - started) / 1_000_000;
            CaseResult r = score(c, job.id(), ms, error);
            log.info("[{}] {} → 맞힘 {} / 놓침 {} / 잘못 {} ({} ms)", c.id(), c.title(), r.tp(), r.fn(), r.fp(), ms);
            results.add(r);
            jdbc.sql("UPDATE eval_run SET done_cases = :n WHERE id = :id").param("n", results.size()).param("id", runId).update();
        }
        answeredBy = KeyPool.stopTracking();
        lastReport = write(results);
        saveRun(runId, results, lastReport);
        return lastReport;
    }

    CaseResult score(EvalCase c, long jobId, long ms, String error) {
        DiffResult diff = steps.load(jobId, "FETCH_DIFF", DiffResult.class).orElse(new DiffResult(List.of(), List.of()));
        VerifiedFindings verified = steps.load(jobId, "RECHECK", VerifiedFindings.class)
                .or(() -> steps.load(jobId, "VERIFY", VerifiedFindings.class))
                .orElse(new VerifiedFindings(List.of(), List.of()));
        BugsResult bugs = steps.load(jobId, "BUGS", BugsResult.class).orElse(BugsResult.empty());
        JudgeResult judged = steps.load(jobId, "JUDGE", JudgeResult.class).orElse(new JudgeResult(List.of(), List.of(), Map.of()));
        TestsResult tests = steps.load(jobId, "TESTS", TestsResult.class).orElse(null);
        Map<String, List<io.github.iamheonil.reviewagent.rules.Rule>> retrieved = steps.load(jobId, "RETRIEVE_RULES",
                        io.github.iamheonil.reviewagent.review.StepResults.RetrievedRules.class)
                .map(io.github.iamheonil.reviewagent.review.StepResults.RetrievedRules::byPath).orElse(Map.of());
        int retrievedRules = retrieved.values().stream().mapToInt(List::size).sum();
        FailureAnalysis failure = steps.load(jobId, "FAILURE_ANALYSIS", FailureAnalysis.class).orElse(null);

        List<Finding> kept = new ArrayList<>(verified.kept());
        List<Finding> droppedFindings = new ArrayList<>(verified.dropped());
        if (c.realRepository()) {
            // 규칙 위반을 재는 샘플 케이스는 버그 정답이 없어서, 버그 의심은 실제 저장소 케이스에서만 채점한다
            kept.addAll(bugs.kept());
            droppedFindings.addAll(bugs.dropped());
        }
        List<Finding> unmatched = new ArrayList<>(kept);
        List<String> missed = new ArrayList<>();
        int tp = 0;
        int duplicates = 0;
        for (EvalCase.Expected e : c.findings()) {
            Set<Integer> lines = e.matches().stream()
                    .flatMap(m -> linesMatching(diff, e.path(), m).stream())
                    .collect(Collectors.toSet());
            List<Finding> hits = unmatched.stream()
                    .filter(f -> matches(e, lines, f))
                    .toList();
            if (!hits.isEmpty()) {
                tp++;
                // 같은 위반을 정답 줄 여러 곳에서 짚은 것(예: create() 를 두 번 부른 두 줄)은 잘못이 아니라 중복으로 센다
                duplicates += hits.size() - 1;
                unmatched.removeAll(hits);
            } else {
                missed.add(e.ruleId() + "(" + missReason(e, judged, retrieved) + ")");
            }
        }
        List<String> wrong = unmatched.stream().map(f -> f.ruleId() + "@" + shortPath(f.path()) + ":" + f.line()).toList();

        String testCheck = "-";
        if (tests != null && tests.status() != TestStatus.SKIPPED) {
            boolean failed = tests.status() == TestStatus.FAILED;
            testCheck = (failed == c.testsFail() ? "O" : "X") + " (" + tests.status() + ")";
            if (c.testsFail() && failure != null && c.suspect() != null) {
                Set<Integer> suspectLines = diff.files().stream()
                        .flatMap(f -> linesMatching(diff, f.path(), c.suspect()).stream())
                        .collect(Collectors.toSet());
                boolean found = failure.suspects().stream().anyMatch(s -> suspectLines.contains(s.line()));
                testCheck += found ? ", 원인 줄 O" : ", 원인 줄 X";
            }
        }
        Map<String, Long> tiers = judged.routes().values().stream().collect(Collectors.groupingBy(t -> t, Collectors.counting()));
        return new CaseResult(c, tp, missed.size(), wrong.size(), missed, wrong, droppedFindings.size(),
                testCheck, ms, tiers, error, retrievedRules, judged.failedFiles().size() + bugs.failedFiles().size(), judged.findings().size(),
                diff.files().size(), duplicates, kept, droppedFindings);
    }

    /** 버그는 여러 줄에 걸쳐 있어 옆줄을 짚기도 한다. 이만큼 떨어진 줄까지 맞힌 것으로 본다 */
    static final int BUG_LINE_TOLERANCE = 3;

    static boolean matches(EvalCase.Expected e, Set<Integer> lines, Finding f) {
        if (!f.path().equals(e.path())) {
            return false;
        }
        return BugReviewer.BUG.equals(e.ruleId())
                ? lines.stream().anyMatch(l -> Math.abs(l - f.line()) <= BUG_LINE_TOLERANCE)
                : f.ruleId().equals(e.ruleId()) && lines.contains(f.line());
    }

    /** 놓친 이유: 그 파일 판정이 실패했나, 정답 규칙이 검색 후보에 없었나(RAG 쪽), 후보에 있었는데 AI 가 안 짚었나(판정 쪽) */
    static String missReason(EvalCase.Expected e, JudgeResult judged,
                             Map<String, List<io.github.iamheonil.reviewagent.rules.Rule>> retrieved) {
        if (judged.failedFiles().contains(e.path())) {
            return MISS_JUDGE_FAILED;
        }
        if (BugReviewer.BUG.equals(e.ruleId())) {
            return MISS_NOT_FLAGGED;   // 버그는 규칙 검색과 상관없다
        }
        boolean found = retrieved.getOrDefault(e.path(), List.of()).stream().anyMatch(r -> r.id().equals(e.ruleId()));
        return found ? MISS_NOT_FLAGGED : MISS_NOT_RETRIEVED;
    }

    static final String MISS_JUDGE_FAILED = "판정 실패";
    static final String MISS_NOT_RETRIEVED = "검색 안 됨";
    static final String MISS_NOT_FLAGGED = "AI 안 짚음";

    static Set<Integer> linesMatching(DiffResult diff, String path, String match) {
        return diff.files().stream()
                .filter(f -> f.path().equals(path))
                .flatMap(f -> f.lines().stream())
                .filter(l -> l.added() && l.content().contains(match))
                .map(l -> l.lineNumber())
                .collect(Collectors.toSet());
    }

    private Path write(List<CaseResult> results) {
        int tp = results.stream().mapToInt(CaseResult::tp).sum();
        int fn = results.stream().mapToInt(CaseResult::fn).sum();
        int fp = results.stream().mapToInt(CaseResult::fp).sum();
        long totalMs = results.stream().mapToLong(CaseResult::ms).sum();

        StringBuilder md = new StringBuilder();
        md.append("# 측정 결과 ").append(LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))).append("\n\n");
        md.append("- 모델: ").append(modelDescription()).append('\n');
        md.append("- 테스트 실행: ").append(properties.tests().mode()).append('\n');
        md.append("- 규칙 세트: ").append(properties.defaultRuleset()).append(" (색인 ").append(indexer.indexedCount(properties.defaultRuleset())).append("건)\n");
        int totalFiles = results.stream().mapToInt(CaseResult::files).sum();
        md.append("- 케이스 묶음: ").append(casesDir.getFileName()).append('\n');
        md.append("- 케이스 ").append(results.size()).append("개, 점검한 파일 ").append(totalFiles).append("개, 총 ")
                .append(totalMs / 1000).append("초")
                .append(totalFiles == 0 ? "" : " (파일당 평균 " + Math.round(totalMs / 1000.0 / totalFiles) + "초)").append("\n\n");
        md.append("| 지표 | 값 |\n|---|---|\n");
        md.append("| 맞힌 지적 (정답 ").append(tp + fn).append("건 중) | ").append(tp).append(" |\n");
        md.append("| 놓친 지적 | ").append(fn).append(" |\n");
        md.append("| 잘못된 지적 | ").append(fp).append(" |\n");
        md.append("| 재현율 (맞힘 / 정답) | ").append(percent(tp, tp + fn)).append(" |\n");
        md.append("| 정밀도 (맞힘 / 남긴 지적) | ").append(percent(tp, tp + fp)).append(" |\n");
        md.append("| 근거 확인·재확인에서 뺀 지적 | ").append(results.stream().mapToInt(CaseResult::dropped).sum()).append(" |\n");
        md.append("| 같은 위반을 다른 정답 줄에서 또 짚음 (잘못으로 안 셈) | ").append(results.stream().mapToInt(CaseResult::duplicates).sum()).append(" |\n");
        md.append("| 놓친 이유: 검색 안 됨 / AI 안 짚음 / 판정 실패 | ")
                .append(countMiss(results, MISS_NOT_RETRIEVED)).append(" / ")
                .append(countMiss(results, MISS_NOT_FLAGGED)).append(" / ")
                .append(countMiss(results, MISS_JUDGE_FAILED)).append(" |\n\n");

        md.append("| 케이스 | 파일 | 맞힘 | 놓침 | 잘못 | 중복 | 근거 확인·재확인에서 뺌 | 검색된 규칙 | LLM 지적 | 판정 실패 | 테스트 감지 | 모델 | 시간 |\n|---|---|---|---|---|---|---|---|---|---|---|---|---|\n");
        for (CaseResult r : results) {
            md.append("| ").append(r.evalCase().id()).append(" ").append(r.evalCase().title())
                    .append(" | ").append(r.files())
                    .append(" | ").append(r.tp())
                    .append(" | ").append(r.fn()).append(r.missed().isEmpty() ? "" : " " + r.missed())
                    .append(" | ").append(r.fp()).append(r.wrong().isEmpty() ? "" : " " + r.wrong())
                    .append(" | ").append(r.duplicates())
                    .append(" | ").append(r.dropped())
                    .append(" | ").append(r.retrievedRules())
                    .append(" | ").append(r.rawFindings())
                    .append(" | ").append(r.judgeFailures())
                    .append(" | ").append(r.testCheck())
                    .append(" | ").append(r.tiers().isEmpty() ? "-" : r.tiers())
                    .append(" | ").append(r.ms() / 1000.0).append("초")
                    .append(r.error() == null ? "" : " (오류: " + r.error().replace("|", "/") + ")")
                    .append(" |\n");
        }
        try {
            Files.createDirectories(outputDir);
            Path file = outputDir.resolve("eval-" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")) + ".md");
            Files.writeString(file, md.toString(), StandardCharsets.UTF_8);
            writeFindings(results, Path.of(file.toString().replace(".md", ".jsonl")));
            return file;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** 표에는 개수만 있어서, 지적 내용까지 케이스마다 한 줄 JSON 으로 남긴다. 맞힌 지적의 설명이 맞는지 사람이 읽어 볼 때 쓴다. */
    private void writeFindings(List<CaseResult> results, Path file) throws IOException {
        List<String> lines = results.stream().map(r -> {
            Map<String, Object> m = new java.util.LinkedHashMap<>();
            m.put("id", r.evalCase().id());
            m.put("tp", r.tp());
            m.put("missed", r.missed());
            m.put("judgeFailures", r.judgeFailures());
            m.put("files", r.files());
            m.put("ms", r.ms());
            m.put("error", r.error());
            m.put("kept", r.kept());
            m.put("dropped", r.droppedFindings());
            return jsonMapper.writeValueAsString(m);
        }).toList();
        Files.write(file, lines, StandardCharsets.UTF_8);
    }

    private static String abbreviate200(String s) {
        return s.length() > 200 ? s.substring(0, 199) + "…" : s;
    }

    private String modelDescription() {
        String base = aiSettings.current().describe();
        return answeredBy.isEmpty() ? base : base + " · 예비 키로 넘어감, 실제로 답한 키: " + answeredBy;
    }

    private void saveRun(long runId, List<CaseResult> results, Path report) {
        List<Map<String, Object>> cases = results.stream().map(r -> {
            Map<String, Object> m = new java.util.LinkedHashMap<>();
            m.put("id", r.evalCase().id());
            m.put("title", r.evalCase().title());
            m.put("tp", r.tp());
            m.put("fn", r.fn());
            m.put("fp", r.fp());
            m.put("missed", r.missed());
            m.put("wrong", r.wrong());
            m.put("duplicates", r.duplicates());
            m.put("dropped", r.dropped());
            m.put("testCheck", r.testCheck());
            m.put("ms", r.ms());
            m.put("error", r.error());
            return m;
        }).toList();
        try {
            jdbc.sql("""
                            UPDATE eval_run SET status = 'DONE', ai_model = :model, tp = :tp, fn = :fn, fp = :fp, duration_ms = :ms,
                                   report_md = :md, cases = CAST(:cases AS jsonb), finished_at = now()
                             WHERE id = :id
                            """)
                    .param("model", abbreviate200(modelDescription()))
                    .param("tp", results.stream().mapToInt(CaseResult::tp).sum())
                    .param("fn", results.stream().mapToInt(CaseResult::fn).sum())
                    .param("fp", results.stream().mapToInt(CaseResult::fp).sum())
                    .param("ms", results.stream().mapToLong(CaseResult::ms).sum())
                    .param("md", Files.readString(report, StandardCharsets.UTF_8))
                    .param("cases", jsonMapper.writeValueAsString(cases))
                    .param("id", runId)
                    .update();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    List<EvalCase> loadCases() {
        return loadCases(casesDir, jsonMapper);
    }

    /** 케이스 묶음 폴더(samples/cases, samples/cases-holdout, samples/cases-large …)를 읽는다. */
    static List<EvalCase> loadCases(Path casesDir, JsonMapper jsonMapper) {
        try (Stream<Path> dirs = Files.list(casesDir)) {
            List<EvalCase> cases = new ArrayList<>();
            for (Path dir : dirs.filter(Files::isDirectory).sorted().toList()) {
                JsonNode json = jsonMapper.readTree(Files.readString(dir.resolve("expected.json"), StandardCharsets.UTF_8));
                List<EvalCase.Expected> expected = new ArrayList<>();
                for (JsonNode f : json.path("findings")) {
                    List<String> matches = new ArrayList<>();
                    JsonNode match = f.path("match");
                    if (match.isArray()) {
                        match.forEach(m -> matches.add(m.asString()));
                    } else {
                        matches.add(match.asString());
                    }
                    expected.add(new EvalCase.Expected(f.path("ruleId").asString(), f.path("path").asString(), matches));
                }
                cases.add(new EvalCase(dir.getFileName().toString(), dir, json.path("title").asString(), expected,
                        json.path("testsFail").asBoolean(false), json.path("suspect").isMissingNode() ? null : json.path("suspect").asString()));
            }
            return cases;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static String percent(int a, int b) {
        return b == 0 ? "-" : Math.round(a * 1000.0 / b) / 10.0 + "%";
    }

    private static long countMiss(List<CaseResult> results, String reason) {
        return results.stream().flatMap(r -> r.missed().stream()).filter(m -> m.endsWith("(" + reason + ")")).count();
    }

    private static String shortPath(String path) {
        return path.substring(path.lastIndexOf('/') + 1);
    }

    /**
     * @param retrievedRules 파일별로 검색된 규칙 수의 합. 0 이면 LLM 을 부르지 않은 것
     * @param judgeFailures  판정 실패(모델 응답을 못 읽음 등) 파일 수
     * @param rawFindings    근거 검증 전 LLM 이 낸 지적 수
     * @param duplicates     같은 위반을 다른 정답 줄에서 또 짚은 수 (맞힘·잘못 어느 쪽에도 안 셈)
     */
    record CaseResult(EvalCase evalCase, int tp, int fn, int fp, List<String> missed, List<String> wrong, int dropped,
                      String testCheck, long ms, Map<String, Long> tiers, String error,
                      int retrievedRules, int judgeFailures, int rawFindings, int files, int duplicates,
                      List<Finding> kept, List<Finding> droppedFindings) {
    }

}
