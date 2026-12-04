package io.github.iamheonil.reviewagent.web;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import io.github.iamheonil.reviewagent.ai.AiKey;
import io.github.iamheonil.reviewagent.ai.AiKeyRepository;
import io.github.iamheonil.reviewagent.ai.AiProvider;
import io.github.iamheonil.reviewagent.ai.AiSettings;
import io.github.iamheonil.reviewagent.ai.AiSettingsService;
import io.github.iamheonil.reviewagent.ai.ChatModelRegistry;
import io.github.iamheonil.reviewagent.ai.KeyPool;
import io.github.iamheonil.reviewagent.ai.SecretCipher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 예비 키 목록·상태. 키 원문은 내보내지 않는다 (가린 값만).
 * 설정 화면(추가·수정·삭제)과 대시보드(키별 상태·사용량)가 같이 쓴다.
 */
@RestController
@RequestMapping("/api/settings/keys")
public class KeyPoolApiController {

    private static final Logger log = LoggerFactory.getLogger(KeyPoolApiController.class);

    private final ChatModelRegistry registry;
    private final AiKeyRepository repo;
    private final AiSettingsService settings;

    public KeyPoolApiController(ChatModelRegistry registry, AiKeyRepository repo, AiSettingsService settings) {
        this.registry = registry;
        this.repo = repo;
        this.settings = settings;
    }

    public record KeyUpdate(String label, String provider, String apiKey, String baseUrl, String model, Integer priority,
                            Boolean enabled) {
    }

    public record UsageView(long todayCalls, long todayFailures, long todayRateLimited, long todayInputTokens,
                            long todayOutputTokens, long totalCalls, long totalInputTokens, long totalOutputTokens,
                            OffsetDateTime lastUsedAt) {
    }

    /**
     * @param status READY(쓸 수 있음), COOLDOWN(한도에 걸려 쉬는 중), NO_KEY(키 없음), DISABLED(꺼 둠)
     */
    public record KeyView(String ref, Long id, String label, String provider, String model, String customModel, String baseUrl,
                          boolean keySet, String keyMasked, Integer priority, boolean enabled, boolean primary,
                          int order, String status, long cooldownSeconds, String lastError, String lastKind,
                          Instant lastErrorAt, UsageView usage) {
    }

    @GetMapping
    public Map<String, Object> list() {
        KeyPool pool = registry.pool();
        Map<String, AiKeyRepository.Usage> usage = repo.usage();
        Map<String, KeyPool.State> states = pool.states();
        List<KeyView> rows = new ArrayList<>();
        int order = 0;
        for (KeyPool.Entry e : pool.chain()) {
            order++;
            String key = keyOf(e.settings());
            rows.add(view(e.ref(), e.key() == null ? null : e.key().id(), e.label(), e.provider(), e.model(),
                    e.key() == null ? baseUrlOf(e.settings()) : e.key().baseUrl(), key,
                    e.key() == null ? null : e.key().priority(), true, e.primary(), order, pool, states, usage));
        }
        for (AiKey k : pool.keys()) {
            if (!k.enabled()) {
                AiSettings applied = k.applyTo(settings.current());
                rows.add(view(k.ref(), k.id(), k.label(), k.provider(), applied.activeModel(), k.baseUrl(), k.apiKey(),
                        k.priority(), false, false, 0, pool, states, usage));
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("strategy", pool.strategy().name());
        out.put("envOverrides", settings.preferEnv());
        out.put("keys", rows);
        return out;
    }

    @PostMapping
    public ResponseEntity<Map<String, Object>> create(@RequestBody KeyUpdate body) {
        String error = validate(body, true);
        if (error != null) {
            return ResponseEntity.badRequest().body(Map.of("error", error));
        }
        AiProvider provider = AiProvider.parse(body.provider());
        long id = repo.insert(new AiKey(0, body.label().trim(), provider, nz(body.apiKey()), body.baseUrl(), body.model(),
                body.priority() == null ? nextPriority() : body.priority(), body.enabled() == null || body.enabled()));
        registry.pool().reload();
        log.info("예비 키 추가: {} ({})", body.label(), provider);
        return ResponseEntity.ok(Map.of("id", id));
    }

    @PutMapping("/{id}")
    public ResponseEntity<Map<String, Object>> update(@PathVariable long id, @RequestBody KeyUpdate body) {
        AiKey current = repo.find(id).orElse(null);
        if (current == null) {
            return ResponseEntity.notFound().build();
        }
        String error = validate(body, false);
        if (error != null) {
            return ResponseEntity.badRequest().body(Map.of("error", error));
        }
        repo.update(new AiKey(id, body.label().trim(), AiProvider.parse(body.provider()), body.apiKey(), body.baseUrl(),
                body.model(), body.priority() == null ? current.priority() : body.priority(),
                body.enabled() == null ? current.enabled() : body.enabled()));
        registry.pool().reload();
        registry.pool().clearCooldown(current.ref());
        return ResponseEntity.ok(Map.of("id", id));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable long id) {
        boolean deleted = repo.delete(id);
        registry.pool().reload();
        return deleted ? ResponseEntity.noContent().build() : ResponseEntity.notFound().build();
    }

    /** 저장된 예비 키 하나로 짧은 질문을 보내 본다. */
    @PostMapping("/{id}/test")
    public ResponseEntity<Map<String, Object>> test(@PathVariable long id) {
        AiKey key = repo.find(id).orElse(null);
        if (key == null) {
            return ResponseEntity.notFound().build();
        }
        String model = key.applyTo(settings.current()).activeModel();
        long started = System.nanoTime();
        try {
            String answer = registry.ping(key);
            long ms = (System.nanoTime() - started) / 1_000_000;
            return ResponseEntity.ok(Map.of("ok", true, "model", model, "answer", abbreviate(answer), "ms", ms));
        } catch (RuntimeException e) {
            log.info("예비 키 연결 테스트 실패 {}: {}", key.label(), rootMessage(e));
            return ResponseEntity.ok(Map.of("ok", false, "model", String.valueOf(model), "error", abbreviate(rootMessage(e))));
        }
    }

    public record StrategyUpdate(String strategy) {
    }

    @PutMapping("/strategy")
    public Map<String, Object> strategy(@RequestBody StrategyUpdate body) {
        KeyPool.Strategy s = "ROUND_ROBIN".equalsIgnoreCase(body.strategy()) ? KeyPool.Strategy.ROUND_ROBIN : KeyPool.Strategy.PRIORITY;
        registry.pool().saveStrategy(s);
        return Map.of("strategy", s.name());
    }

    public record RefBody(String ref) {
    }

    /** 쉬는 중인 키를 바로 다시 쓰게 한다. */
    @PostMapping("/resume")
    public ResponseEntity<Void> resume(@RequestBody RefBody body) {
        registry.pool().clearCooldown(body.ref());
        return ResponseEntity.noContent().build();
    }

    private KeyView view(String ref, Long id, String label, AiProvider provider, String model, String baseUrl, String key,
                         Integer priority, boolean enabled, boolean primary, int order, KeyPool pool,
                         Map<String, KeyPool.State> states, Map<String, AiKeyRepository.Usage> usage) {
        KeyPool.State st = states.get(ref);
        boolean needsKey = provider != AiProvider.OLLAMA;
        String status;
        if (!enabled) {
            status = "DISABLED";
        } else if (needsKey && (key == null || key.isBlank())) {
            status = "NO_KEY";
        } else if (pool.coolingDown(ref)) {
            status = "COOLDOWN";
        } else {
            status = "READY";
        }
        AiKeyRepository.Usage u = usage.get(ref);
        UsageView uv = u == null ? new UsageView(0, 0, 0, 0, 0, 0, 0, 0, null)
                : new UsageView(u.todayCalls(), u.todayFailures(), u.todayRateLimited(), u.todayInputTokens(),
                u.todayOutputTokens(), u.totalCalls(), u.totalInputTokens(), u.totalOutputTokens(), u.lastUsedAt());
        AiKey k = pool.keys().stream().filter(x -> x.ref().equals(ref)).findFirst().orElse(null);
        return new KeyView(ref, id, label, provider.name(), model, k == null ? "" : nz(k.model()), nz(baseUrl), needsKey && key != null && !key.isBlank(),
                needsKey ? SecretCipher.mask(key) : "", priority, enabled, primary, order, status,
                pool.remaining(ref).toSeconds(), st == null ? null : st.lastError(), st == null ? null : st.lastKind(),
                st == null ? null : st.lastErrorAt(), uv);
    }

    private static String keyOf(AiSettings s) {
        return switch (s.provider()) {
            case OLLAMA -> "";
            case ANTHROPIC -> s.anthropicApiKey();
            case OPENAI -> s.openaiApiKey();
            case GEMINI -> s.geminiApiKey();
        };
    }

    private static String baseUrlOf(AiSettings s) {
        return switch (s.provider()) {
            case OLLAMA -> s.ollamaUrl();
            case ANTHROPIC -> s.anthropicBaseUrl();
            case OPENAI -> s.openaiBaseUrl();
            case GEMINI -> s.geminiBaseUrl();
        };
    }

    private int nextPriority() {
        return registry.pool().keys().stream().mapToInt(AiKey::priority).max().orElse(0) + 10;
    }

    private static String validate(KeyUpdate b, boolean creating) {
        if (b.label() == null || b.label().isBlank()) {
            return "이름을 넣어 주세요";
        }
        if (b.label().length() > 100) {
            return "이름은 100자까지";
        }
        AiProvider p = AiProvider.parse(b.provider());
        if (creating && p != AiProvider.OLLAMA && (b.apiKey() == null || b.apiKey().isBlank())) {
            return "API 키를 넣어 주세요";
        }
        if (b.baseUrl() != null && !b.baseUrl().isBlank() && !b.baseUrl().matches("(?i)https?://.+")) {
            return "주소는 http:// 또는 https:// 로 시작해야 합니다";
        }
        return null;
    }

    private static String rootMessage(Throwable e) {
        Throwable t = e;
        while (t.getCause() != null && t.getCause() != t) {
            t = t.getCause();
        }
        String m = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
        return t == e ? m : e.getMessage() + " (" + m + ")";
    }

    private static String abbreviate(String s) {
        if (s == null) {
            return "";
        }
        return s.length() > 300 ? s.substring(0, 300) + "…" : s;
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }
}
