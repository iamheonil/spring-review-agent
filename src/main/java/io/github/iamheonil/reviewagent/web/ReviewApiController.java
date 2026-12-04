package io.github.iamheonil.reviewagent.web;

import java.util.List;
import java.util.Map;

import io.github.iamheonil.reviewagent.ReviewProperties;
import io.github.iamheonil.reviewagent.ai.AiSettingsService;
import io.github.iamheonil.reviewagent.job.NewReviewJob;
import io.github.iamheonil.reviewagent.job.ReviewJobRepository;
import io.github.iamheonil.reviewagent.rules.Rule;
import io.github.iamheonil.reviewagent.rules.RuleIndexer;
import io.github.iamheonil.reviewagent.rules.RuleRepository;
import io.github.iamheonil.reviewagent.scm.ScmClient;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;

@RestController
@RequestMapping("/api")
public class ReviewApiController {

    private final ReviewQueries queries;
    private final ReviewJobRepository jobs;
    private final ScmClient scm;
    private final RuleRepository rules;
    private final RuleIndexer indexer;
    private final ReviewProperties properties;
    private final AiSettingsService aiSettings;
    private final JdbcClient jdbc;

    public ReviewApiController(ReviewQueries queries, ReviewJobRepository jobs, ScmClient scm, RuleRepository rules,
                               RuleIndexer indexer, ReviewProperties properties, AiSettingsService aiSettings, JdbcClient jdbc) {
        this.queries = queries;
        this.jobs = jobs;
        this.scm = scm;
        this.rules = rules;
        this.indexer = indexer;
        this.properties = properties;
        this.aiSettings = aiSettings;
        this.jdbc = jdbc;
    }

    public record Dashboard(ReviewQueries.Summary summary, List<ReviewQueries.Daily> daily,
                            List<ReviewQueries.JobRow> recent, List<Map<String, Object>> topRules,
                            String ai, String ruleset, int indexedRules, Map<String, Object> latestEval) {
    }

    @GetMapping("/dashboard")
    public Dashboard dashboard() {
        String ruleset = properties.defaultRuleset();
        List<Map<String, Object>> top = queries.topRules(5).stream().map(rc -> Map.<String, Object>of(
                "ruleId", rc.ruleId(), "count", rc.count(),
                "title", rules.find(ruleset, rc.ruleId()).map(Rule::title).orElse(""))).toList();
        Map<String, Object> latestEval = jdbc.sql("""
                        SELECT id, status, ai_model, tp, fn, fp, duration_ms, finished_at
                          FROM eval_run WHERE status = 'DONE' ORDER BY id DESC LIMIT 1
                        """).query().listOfRows().stream().findFirst().orElse(null);
        return new Dashboard(queries.summary(), queries.daily(), queries.list(null, null, 0, 8).items(), top,
                aiSettings.current().describe(), ruleset, indexer.indexedCount(ruleset), latestEval);
    }

    @GetMapping("/reviews")
    public ReviewQueries.Page reviews(@RequestParam(required = false) String status,
                                      @RequestParam(required = false) String q,
                                      @RequestParam(defaultValue = "0") int page,
                                      @RequestParam(defaultValue = "20") int size) {
        return queries.list(status, q, Math.max(page, 0), Math.min(Math.max(size, 1), 100));
    }

    public record ReviewDetail(ReviewQueries.JobRow job, Map<String, JsonNode> steps, List<ReviewQueries.StepTime> stepTimes,
                               Map<String, String> ruleTitles) {
    }

    @GetMapping("/reviews/{id}")
    public ReviewDetail review(@PathVariable long id) {
        ReviewQueries.JobRow job = queries.find(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        String ruleset = properties.rulesetFor(job.repository());
        Map<String, String> titles = new java.util.TreeMap<>();
        rules.rules(ruleset).forEach(r -> titles.put(r.id(), r.title()));
        return new ReviewDetail(job, queries.steps(id), queries.stepTimes(id), titles);
    }

    @PostMapping("/reviews/{id}/rerun")
    public ResponseEntity<Map<String, Object>> rerun(@PathVariable long id) {
        if (!jobs.requeue(id)) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", "실행 중이거나 없는 작업입니다"));
        }
        return ResponseEntity.ok(Map.of("id", id));
    }

    public record ManualReview(String repository, int prNumber) {
    }

    /** 웹훅 없이 PR 번호로 직접 리뷰를 건다. 같은 커밋이 이미 있으면 그 작업을 다시 돌린다. */
    @PostMapping("/reviews")
    public ResponseEntity<Map<String, Object>> create(@RequestBody ManualReview body) {
        if (body.repository() == null || body.repository().startsWith("eval/") || body.prNumber() <= 0) {
            return ResponseEntity.badRequest().body(Map.of("error", "저장소(owner/name)와 PR 번호를 확인하세요"));
        }
        String sha;
        try {
            sha = scm.headSha(body.repository().trim(), body.prNumber());
        } catch (RuntimeException e) {
            return ResponseEntity.status(HttpStatus.BAD_GATEWAY).body(Map.of("error", "PR 을 가져오지 못했습니다: " + e.getMessage()));
        }
        String repo = body.repository().trim();
        if (!jobs.enqueue(new NewReviewJob(repo, body.prNumber(), sha))) {
            Long existing = jdbc.sql("SELECT id FROM review_job WHERE repository = :r AND pr_number = :n AND head_sha = :s")
                    .param("r", repo).param("n", body.prNumber()).param("s", sha).query(Long.class).single();
            jobs.requeue(existing);
            return ResponseEntity.ok(Map.of("id", existing, "requeued", true));
        }
        Long id = jdbc.sql("SELECT id FROM review_job WHERE repository = :r AND pr_number = :n AND head_sha = :s")
                .param("r", repo).param("n", body.prNumber()).param("s", sha).query(Long.class).single();
        return ResponseEntity.status(HttpStatus.CREATED).body(Map.of("id", id, "requeued", false));
    }

    public record RulesetView(String name, int indexed, boolean isDefault, List<Rule> rules) {
    }

    @GetMapping("/rules")
    public List<RulesetView> rules() {
        return rules.rulesetNames().stream()
                .map(name -> new RulesetView(name, indexer.indexedCount(name), name.equals(properties.defaultRuleset()), rules.rules(name)))
                .toList();
    }
}
