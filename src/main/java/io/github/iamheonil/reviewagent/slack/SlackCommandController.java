package io.github.iamheonil.reviewagent.slack;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import io.github.iamheonil.reviewagent.ReviewProperties;
import io.github.iamheonil.reviewagent.job.ReviewRequester;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * Slack 슬래시 명령 {@code /review owner/repo#12} 로 리뷰를 건다 (그림의 "Slack 으로 요청" 입구).
 * 서명을 확인하고 큐에 넣은 뒤 바로 답한다. 결과는 끝나면 PR 코멘트와 Slack 알림으로 간다.
 * 승인·머지 버튼은 두지 않는다: 지적을 보고 고치거나 머지하는 건 사람이 PR 에서 한다.
 */
@RestController
public class SlackCommandController {

    private static final Logger log = LoggerFactory.getLogger(SlackCommandController.class);
    static final String USAGE = "사용법: `/review owner/repo#12` 또는 `/review https://github.com/owner/repo/pull/12`";

    private final SlackSignatureVerifier verifier;
    private final Set<String> allowed;
    private final ReviewRequester requester;

    public SlackCommandController(ReviewProperties properties, ReviewRequester requester, Optional<Clock> clock) {
        String secret = properties.slack().signingSecret();
        this.verifier = secret.isBlank() ? null : new SlackSignatureVerifier(secret, clock.orElse(Clock.systemUTC()));
        this.allowed = Arrays.stream(properties.slack().allowedRepositories().split(","))
                .map(String::trim).filter(s -> !s.isEmpty()).map(String::toLowerCase).collect(Collectors.toSet());
        this.requester = requester;
    }

    @PostMapping(value = "/slack/commands", consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> command(
            @RequestHeader(value = "X-Slack-Request-Timestamp", required = false) String timestamp,
            @RequestHeader(value = "X-Slack-Signature", required = false) String signature,
            @RequestBody byte[] body) {
        if (verifier == null) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(Map.of("error", "SLACK_SIGNING_SECRET not configured"));
        }
        if (!verifier.isValid(timestamp, body, signature)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("error", "invalid signature"));
        }
        Map<String, String> form = parseForm(new String(body, StandardCharsets.UTF_8));
        String user = form.getOrDefault("user_name", "?");
        Optional<PrReference> ref = PrReference.parse(form.get("text"));
        if (ref.isEmpty()) {
            return reply(USAGE);
        }
        PrReference pr = ref.get();
        if (!allowed.isEmpty() && !allowed.contains(pr.repository().toLowerCase())) {
            return reply("`" + pr.repository() + "` 는 Slack 에서 리뷰를 걸 수 없는 저장소예요. (SLACK_ALLOWED_REPOS)");
        }
        try {
            ReviewRequester.Requested r = requester.request(pr.repository(), pr.number());
            log.info("Slack 리뷰 요청 {} by {} → 작업 {}{}", pr, user, r.jobId(), r.requeued() ? " (다시 돌림)" : "");
            return reply((r.requeued() ? "같은 커밋을 다시 리뷰할게요: " : "리뷰를 접수했어요: ") + pr
                    + " (커밋 `" + r.headSha().substring(0, Math.min(7, r.headSha().length())) + "`)\n"
                    + "끝나면 PR 코멘트로 남기고 여기에 알려 드려요. 머지는 리뷰어가 판단해 주세요.");
        } catch (IllegalArgumentException e) {
            return reply(e.getMessage() + "\n" + USAGE);
        } catch (ReviewRequester.ScmUnavailable e) {
            return reply("PR 을 가져오지 못했어요. 저장소 이름과 PR 번호, 서버의 GITHUB_TOKEN 권한을 확인해 주세요.");
        }
    }

    /** Slack 은 3초 안에 200 을 받아야 하고, 에러도 200 + 글로 알려야 사용자에게 보인다. 본인에게만 보이게(ephemeral) 답한다. */
    private static ResponseEntity<Map<String, Object>> reply(String text) {
        return ResponseEntity.ok(Map.of("response_type", "ephemeral", "text", text));
    }

    static Map<String, String> parseForm(String body) {
        Map<String, String> out = new LinkedHashMap<>();
        for (String pair : body.split("&")) {
            if (pair.isEmpty()) {
                continue;
            }
            int eq = pair.indexOf('=');
            String k = URLDecoder.decode(eq < 0 ? pair : pair.substring(0, eq), StandardCharsets.UTF_8);
            String v = eq < 0 ? "" : URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8);
            out.put(k, v);
        }
        return out;
    }
}
