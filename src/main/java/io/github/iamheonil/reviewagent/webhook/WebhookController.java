package io.github.iamheonil.reviewagent.webhook;

import java.util.Map;
import java.util.Set;

import io.github.iamheonil.reviewagent.ReviewProperties;
import io.github.iamheonil.reviewagent.job.NewReviewJob;
import io.github.iamheonil.reviewagent.job.ReviewJobRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * PR 웹훅을 받아 작업 큐에 넣고 바로 202 를 돌려준다.
 * 실제 리뷰는 {@link io.github.iamheonil.reviewagent.job.ReviewJobWorker} 가 따로 처리한다.
 * GitHub 와 Gitea 는 pull_request 이벤트 형식이 같아서 같은 엔드포인트로 받는다.
 */
@RestController
public class WebhookController {

    private static final Logger log = LoggerFactory.getLogger(WebhookController.class);
    /** n8n 워크플로(LangGraph 모드 입구)와 같은 기준. 초안 PR 은 "리뷰 준비 완료"로 바뀔 때(ready_for_review) 리뷰한다. */
    private static final Set<String> REVIEW_ACTIONS = Set.of("opened", "synchronize", "synchronized", "reopened", "ready_for_review");

    private final WebhookSignatureVerifier verifier;
    private final ReviewJobRepository jobs;
    private final JsonMapper jsonMapper;

    public WebhookController(ReviewProperties properties, ReviewJobRepository jobs, JsonMapper jsonMapper) {
        // 비밀값이 없으면 웹훅만 끈다 (화면에서 PR 번호로 직접 리뷰하는 건 그대로 쓸 수 있게)
        String secret = properties.github().webhookSecret();
        this.verifier = secret.isBlank() ? null : new WebhookSignatureVerifier(secret);
        if (verifier == null) {
            log.warn("WEBHOOK_SECRET 이 없어 GitHub 웹훅을 받지 않습니다 (화면에서 PR 번호로 직접 리뷰는 가능)");
        }
        this.jobs = jobs;
        this.jsonMapper = jsonMapper;
    }

    @PostMapping("/webhooks/github")
    public ResponseEntity<Map<String, Object>> receive(
            @RequestHeader(value = "X-GitHub-Event", required = false) String githubEvent,
            @RequestHeader(value = "X-Gitea-Event", required = false) String giteaEvent,
            @RequestHeader(value = "X-Hub-Signature-256", required = false) String signature,
            @RequestBody byte[] payload) {

        if (verifier == null) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(Map.of("error", "WEBHOOK_SECRET not configured"));
        }
        if (!verifier.isValid(payload, signature)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("error", "invalid signature"));
        }
        String event = githubEvent != null ? githubEvent : giteaEvent;
        if (!"pull_request".equals(event)) {
            return ResponseEntity.accepted().body(Map.of("ignored", "event " + event));
        }

        JsonNode root = jsonMapper.readTree(payload);
        String action = root.path("action").asString();
        if (!REVIEW_ACTIONS.contains(action)) {
            return ResponseEntity.accepted().body(Map.of("ignored", "action " + action));
        }

        if (root.path("pull_request").path("draft").asBoolean(false)) {
            return ResponseEntity.accepted().body(Map.of("ignored", "draft"));
        }

        NewReviewJob job = new NewReviewJob(
                root.path("repository").path("full_name").asString(),
                root.path("pull_request").path("number").asInt(),
                root.path("pull_request").path("head").path("sha").asString());

        boolean created = jobs.enqueue(job);
        log.info("PR 웹훅 수신 {}#{} ({}) → {}", job.repository(), job.prNumber(), job.headSha(),
                created ? "큐 등록" : "이미 등록됨");
        return ResponseEntity.accepted().body(Map.of("queued", created));
    }
}
