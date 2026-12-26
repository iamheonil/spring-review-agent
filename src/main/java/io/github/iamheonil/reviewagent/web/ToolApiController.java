package io.github.iamheonil.reviewagent.web;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;

import io.github.iamheonil.reviewagent.ReviewProperties;
import io.github.iamheonil.reviewagent.job.ReviewJob;
import io.github.iamheonil.reviewagent.job.ReviewJobRepository;
import io.github.iamheonil.reviewagent.review.FailureAnalysis;
import io.github.iamheonil.reviewagent.review.ReviewPipeline;
import io.github.iamheonil.reviewagent.review.StepResults.DiffResult;
import io.github.iamheonil.reviewagent.review.StepResults.ImpactStep;
import io.github.iamheonil.reviewagent.review.StepResults.JudgeResult;
import io.github.iamheonil.reviewagent.review.StepResults.PublishResult;
import io.github.iamheonil.reviewagent.review.StepResults.RetrievedRules;
import io.github.iamheonil.reviewagent.review.StepResults.TestsResult;
import io.github.iamheonil.reviewagent.review.StepResults.VerifiedFindings;
import io.github.iamheonil.reviewagent.rules.Rule;
import io.github.iamheonil.reviewagent.scm.ScmClient;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * LangGraph 워커(agent/)가 부르는 "도구" API.
 * <p>
 * 흐름(어떤 단계를 어떤 순서로, 실패하면 어디로 되돌아갈지)은 LangGraph 가 정하고,
 * 자바 코드를 뜯어보는 일(Diff 파싱, JavaParser 영향도, pgvector 검색, Gradle 테스트, LLM 판정)은 Spring 이 한다.
 * 결과는 StepStore 에 저장되므로 워커가 같은 단계를 다시 불러도 저장된 값을 돌려준다.
 * 응답은 워커가 다음 길을 고르는 데 필요한 요약만 준다. 전체 결과는 화면(리뷰 상세)에서 본다.
 */
@RestController
@RequestMapping("/internal/tools/jobs/{jobId}")
public class ToolApiController {

    private final ReviewPipeline pipeline;
    private final ReviewJobRepository jobs;
    private final ScmClient scm;
    private final byte[] token;

    public ToolApiController(ReviewPipeline pipeline, ReviewJobRepository jobs, ScmClient scm, ReviewProperties properties) {
        this.pipeline = pipeline;
        this.jobs = jobs;
        this.scm = scm;
        this.token = properties.agent().token().getBytes(StandardCharsets.UTF_8);
    }

    @PostMapping("/diff")
    public ResponseEntity<?> diff(@PathVariable long jobId, @RequestHeader(value = "X-Agent-Token", required = false) String auth) {
        return call(jobId, auth, (p, job) -> {
            DiffResult d = p.diff(job, scm);
            List<Map<String, Object>> files = d.files().stream().map(f -> Map.<String, Object>of(
                    "path", f.path(), "layer", f.layer().key(), "addedLines", f.addedLineNumbers().size())).toList();
            return Map.of("files", files, "skipped", d.skippedFiles());
        });
    }

    @PostMapping("/impact")
    public ResponseEntity<?> impact(@PathVariable long jobId, @RequestHeader(value = "X-Agent-Token", required = false) String auth) {
        return call(jobId, auth, (p, job) -> {
            ImpactStep i = p.impact(job, scm);
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("paths", i.result().paths());
            out.put("affectedTypes", i.result().affectedTypes());
            out.put("error", i.error());
            return out;
        });
    }

    @PostMapping("/rules")
    public ResponseEntity<?> rules(@PathVariable long jobId, @RequestHeader(value = "X-Agent-Token", required = false) String auth) {
        return call(jobId, auth, (p, job) -> {
            RetrievedRules r = p.rules(job, scm);
            Map<String, List<String>> byPath = new LinkedHashMap<>();
            r.byPath().forEach((path, list) -> byPath.put(path, list.stream().map(Rule::id).toList()));
            return Map.of("byPath", byPath);
        });
    }

    @PostMapping("/judge")
    public ResponseEntity<?> judge(@PathVariable long jobId, @RequestHeader(value = "X-Agent-Token", required = false) String auth) {
        return call(jobId, auth, (p, job) -> {
            JudgeResult j = p.judge(job, scm);
            return Map.of("findings", j.findings().size(), "failedFiles", j.failedFiles(), "routes", j.routes());
        });
    }

    @PostMapping("/verify")
    public ResponseEntity<?> verify(@PathVariable long jobId, @RequestHeader(value = "X-Agent-Token", required = false) String auth) {
        return call(jobId, auth, (p, job) -> {
            VerifiedFindings v = p.verify(job, scm);
            return Map.of("kept", v.kept().size(), "dropped", v.dropped().size(), "bugs", p.bugs(job, scm).kept().size());
        });
    }

    @PostMapping("/tests")
    public ResponseEntity<?> tests(@PathVariable long jobId, @RequestHeader(value = "X-Agent-Token", required = false) String auth) {
        return call(jobId, auth, (p, job) -> {
            TestsResult t = p.tests(job, scm);
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("status", t.status().name());
            out.put("failures", t.lastRun() == null ? List.of() : t.lastRun().failures());
            out.put("flaky", t.flaky());
            out.put("note", t.note());
            return out;
        });
    }

    @PostMapping("/failure-analysis")
    public ResponseEntity<?> failureAnalysis(@PathVariable long jobId, @RequestParam int attempt,
                                             @RequestHeader(value = "X-Agent-Token", required = false) String auth) {
        return call(jobId, auth, (p, job) -> {
            FailureAnalysis f = p.analyzeFailure(job, scm, attempt);
            return Map.of("attempt", attempt, "summary", f.summary(), "suspects", f.suspects(),
                    "maxAttempts", ReviewPipeline.MAX_FAILURE_ATTEMPTS);
        });
    }

    @PostMapping("/publish")
    public ResponseEntity<?> publish(@PathVariable long jobId, @RequestParam(defaultValue = "0") int failureAttempt,
                                     @RequestHeader(value = "X-Agent-Token", required = false) String auth) {
        return call(jobId, auth, (p, job) -> {
            PublishResult r = p.publish(job, scm, failureAttempt);
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("commentUrl", r.commentUrl());
            out.put("findings", r.findings());
            return out;
        });
    }

    private ResponseEntity<?> call(long jobId, String auth, BiFunction<ReviewPipeline, ReviewJob, Object> action) {
        if (token.length == 0) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("error", "AGENT_TOKEN not configured"));
        }
        if (auth == null || !MessageDigest.isEqual(token, auth.getBytes(StandardCharsets.UTF_8))) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("error", "invalid agent token"));
        }
        ReviewJob job = jobs.find(jobId).orElse(null);
        if (job == null) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("error", "no job " + jobId));
        }
        try {
            return ResponseEntity.ok(action.apply(pipeline, job));
        } catch (io.github.iamheonil.reviewagent.review.SupersededException e) {
            // 새 커밋이 올라와서 이 작업은 그만둔다. 워커는 실패가 아니라 "대체됨"으로 끝낸다
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", e.getMessage(), "superseded", true));
        } catch (IllegalArgumentException | IllegalStateException e) {
            // 순서가 틀린 호출(테스트가 통과했는데 원인 분석 요청 등)이나 모든 파일 판정 실패. 워커는 작업 실패로 보고 나중에 다시 한다
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", String.valueOf(e.getMessage())));
        }
    }
}
