package io.github.iamheonil.reviewagent.web;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import io.github.iamheonil.reviewagent.ReviewProperties;
import io.github.iamheonil.reviewagent.ai.AiProvider;
import io.github.iamheonil.reviewagent.ai.AiSettings;
import io.github.iamheonil.reviewagent.ai.AiSettingsService;
import io.github.iamheonil.reviewagent.ai.ChatModelRegistry;
import io.github.iamheonil.reviewagent.ai.SecretCipher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 설정 화면. API 키는 절대 원문으로 내보내지 않는다 (가린 값 + 저장 여부만). */
@RestController
@RequestMapping("/api/settings")
public class SettingsApiController {

    private static final Logger log = LoggerFactory.getLogger(SettingsApiController.class);

    private final AiSettingsService settings;
    private final ChatModelRegistry registry;
    private final ReviewProperties properties;
    private final String embeddingModel;

    public SettingsApiController(AiSettingsService settings, ChatModelRegistry registry, ReviewProperties properties,
                                 @Value("${spring.ai.ollama.embedding.options.model:bge-m3}") String embeddingModel) {
        this.settings = settings;
        this.registry = registry;
        this.properties = properties;
        this.embeddingModel = embeddingModel;
    }

    /** 화면에 보내는 형태. 키는 masked 만. */
    public record AiView(String provider, String ollamaUrl, String ollamaModel,
                         boolean anthropicKeySet, String anthropicKeyMasked, String anthropicBaseUrl, String anthropicModel,
                         boolean openaiKeySet, String openaiKeyMasked, String openaiBaseUrl, String openaiModel,
                         boolean geminiKeySet, String geminiKeyMasked, String geminiBaseUrl, String geminiModel,
                         String lightModel, String heavyModel, boolean envOverrides) {

        static AiView of(AiSettings s, boolean envOverrides) {
            return new AiView(s.provider().name(), s.ollamaUrl(), s.ollamaModel(),
                    !blank(s.anthropicApiKey()), SecretCipher.mask(s.anthropicApiKey()), s.anthropicBaseUrl(), s.anthropicModel(),
                    !blank(s.openaiApiKey()), SecretCipher.mask(s.openaiApiKey()), s.openaiBaseUrl(), s.openaiModel(),
                    !blank(s.geminiApiKey()), SecretCipher.mask(s.geminiApiKey()), s.geminiBaseUrl(), s.geminiModel(),
                    s.lightModel(), s.heavyModel(), envOverrides);
        }
    }

    /**
     * 화면에서 받는 형태. 키가 null 이면 "그대로", 빈 문자열이면 "지우기".
     */
    public record AiUpdate(String provider, String ollamaUrl, String ollamaModel,
                           String anthropicApiKey, String anthropicBaseUrl, String anthropicModel,
                           String openaiApiKey, String openaiBaseUrl, String openaiModel,
                           String geminiApiKey, String geminiBaseUrl, String geminiModel,
                           String lightModel, String heavyModel) {

        AiSettings toSettings() {
            return new AiSettings(AiProvider.parse(provider), ollamaUrl, ollamaModel, anthropicApiKey, anthropicBaseUrl,
                    anthropicModel, openaiApiKey, openaiBaseUrl, openaiModel, geminiApiKey, geminiBaseUrl, geminiModel,
                    lightModel, heavyModel);
        }
    }

    @GetMapping
    public Map<String, Object> get() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ai", AiView.of(settings.current(), settings.preferEnv()));
        Map<String, Object> env = new LinkedHashMap<>();
        env.put("embeddingModel", embeddingModel + " (Ollama, 로컬)");
        env.put("defaultRuleset", properties.defaultRuleset());
        env.put("githubApiUrl", properties.github().apiUrl());
        env.put("githubTokenSet", !properties.github().token().isBlank());
        env.put("webhookSecretSet", !properties.github().webhookSecret().isBlank());
        env.put("testsMode", properties.tests().mode());
        env.put("slackEnabled", !properties.slack().webhookUrl().isBlank());
        env.put("topK", properties.topK());
        env.put("maxFiles", properties.maxFiles());
        out.put("env", env);
        return out;
    }

    @PutMapping("/ai")
    public AiView save(@RequestBody AiUpdate body) {
        return AiView.of(settings.save(body.toSettings()), settings.preferEnv());
    }

    /** 저장 전에 지금 입력값으로 짧은 질문을 보내 본다. */
    @PostMapping("/ai/test")
    public ResponseEntity<Map<String, Object>> test(@RequestBody AiUpdate body) {
        AiSettings s = settings.merge(body.toSettings());
        long started = System.nanoTime();
        try {
            String answer = registry.ping(s);
            long ms = (System.nanoTime() - started) / 1_000_000;
            return ResponseEntity.ok(Map.of("ok", true, "model", s.activeModel(), "answer", abbreviate(answer), "ms", ms));
        } catch (RuntimeException e) {
            log.info("연결 테스트 실패 {}: {}", s.provider(), rootMessage(e));
            return ResponseEntity.ok(Map.of("ok", false, "model", String.valueOf(s.activeModel()), "error", abbreviate(rootMessage(e))));
        }
    }

    @GetMapping("/ollama-models")
    public ResponseEntity<Map<String, Object>> ollamaModels(@RequestParam(required = false) String url) {
        String base = url == null || url.isBlank() ? settings.current().ollamaUrl() : url;
        try {
            List<String> models = registry.ollamaModels(base);
            return ResponseEntity.ok(Map.of("ok", true, "models", models));
        } catch (RuntimeException e) {
            return ResponseEntity.ok(Map.of("ok", false, "models", List.of(), "error", abbreviate(rootMessage(e))));
        }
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

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }
}
