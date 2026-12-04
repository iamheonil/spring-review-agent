package io.github.iamheonil.reviewagent.ai;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 판정 모델 설정을 읽고 저장한다.
 * 기본값은 환경 변수(AI_PROVIDER, ANTHROPIC_API_KEY ...)에서 오고, 화면에서 저장하면 DB 값이 우선한다.
 * 측정(eval) 프로필은 명령줄에서 바꾸기 쉽게 환경 변수가 우선한다 (review.ai.prefer-env=true).
 */
@Service
public class AiSettingsService {

    private static final Logger log = LoggerFactory.getLogger(AiSettingsService.class);

    static final String PROVIDER = "ai.provider";
    static final String OLLAMA_URL = "ai.ollama.url";
    static final String OLLAMA_MODEL = "ai.ollama.model";
    static final String ANTHROPIC_KEY = "ai.anthropic.api-key";
    static final String ANTHROPIC_URL = "ai.anthropic.base-url";
    static final String ANTHROPIC_MODEL = "ai.anthropic.model";
    static final String OPENAI_KEY = "ai.openai.api-key";
    static final String OPENAI_URL = "ai.openai.base-url";
    static final String OPENAI_MODEL = "ai.openai.model";
    static final String GEMINI_KEY = "ai.gemini.api-key";
    static final String GEMINI_URL = "ai.gemini.base-url";
    static final String GEMINI_MODEL = "ai.gemini.model";
    static final String LIGHT = "ai.light-model";
    static final String HEAVY = "ai.heavy-model";

    private final JdbcClient jdbc;
    private final SecretCipher cipher;
    private final AiSettings defaults;
    private final boolean preferEnv;
    private volatile AiSettings cached;

    public AiSettingsService(JdbcClient jdbc, SecretCipher cipher,
                             @Value("${review.ai.provider:ollama}") String provider,
                             @Value("${spring.ai.ollama.base-url:http://localhost:11434}") String ollamaUrl,
                             @Value("${review.ai.ollama-model:qwen2.5-coder:7b}") String ollamaModel,
                             @Value("${review.ai.anthropic.api-key:}") String anthropicKey,
                             @Value("${review.ai.anthropic.base-url:}") String anthropicUrl,
                             @Value("${review.ai.anthropic.model:claude-opus-5-5}") String anthropicModel,
                             @Value("${review.ai.openai.api-key:}") String openaiKey,
                             @Value("${review.ai.openai.base-url:}") String openaiUrl,
                             @Value("${review.ai.openai.model:gpt-6.2-sol}") String openaiModel,
                             @Value("${review.ai.gemini.api-key:}") String geminiKey,
                             @Value("${review.ai.gemini.base-url:}") String geminiUrl,
                             @Value("${review.ai.gemini.model:gemini-3.8-flash}") String geminiModel,
                             @Value("${review.models.light:}") String light,
                             @Value("${review.models.heavy:}") String heavy,
                             @Value("${review.ai.prefer-env:false}") boolean preferEnv) {
        this.jdbc = jdbc;
        this.cipher = cipher;
        this.defaults = new AiSettings(AiProvider.parse(provider), ollamaUrl, ollamaModel, anthropicKey, anthropicUrl,
                anthropicModel, openaiKey, openaiUrl, openaiModel, geminiKey, geminiUrl, geminiModel, light, heavy);
        this.preferEnv = preferEnv;
    }

    public AiSettings current() {
        AiSettings s = cached;
        if (s == null) {
            s = load();
            cached = s;
        }
        return s;
    }

    /** DB 를 직접 바꿨을 때 다시 읽게 한다. */
    public void reload() {
        cached = null;
    }

    public AiSettings defaults() {
        return defaults;
    }

    public boolean preferEnv() {
        return preferEnv;
    }

    private AiSettings load() {
        if (preferEnv) {
            return defaults;
        }
        Map<String, String> saved = new HashMap<>();
        jdbc.sql("SELECT key, value, secret FROM app_setting WHERE key LIKE 'ai.%'")
                .query(rs -> {
                    String value = rs.getString("value");
                    if (rs.getBoolean("secret")) {
                        try {
                            value = cipher.decrypt(value);
                        } catch (RuntimeException e) {
                            log.warn("저장된 {} 를 풀 수 없어 무시합니다: {}", rs.getString("key"), e.getMessage());
                            return;
                        }
                    }
                    saved.put(rs.getString("key"), value);
                });
        AiSettings d = defaults;
        return new AiSettings(
                AiProvider.parse(saved.getOrDefault(PROVIDER, d.provider().name())),
                saved.getOrDefault(OLLAMA_URL, d.ollamaUrl()),
                saved.getOrDefault(OLLAMA_MODEL, d.ollamaModel()),
                saved.getOrDefault(ANTHROPIC_KEY, d.anthropicApiKey()),
                saved.getOrDefault(ANTHROPIC_URL, d.anthropicBaseUrl()),
                saved.getOrDefault(ANTHROPIC_MODEL, d.anthropicModel()),
                saved.getOrDefault(OPENAI_KEY, d.openaiApiKey()),
                saved.getOrDefault(OPENAI_URL, d.openaiBaseUrl()),
                saved.getOrDefault(OPENAI_MODEL, d.openaiModel()),
                saved.getOrDefault(GEMINI_KEY, d.geminiApiKey()),
                saved.getOrDefault(GEMINI_URL, d.geminiBaseUrl()),
                saved.getOrDefault(GEMINI_MODEL, d.geminiModel()),
                saved.getOrDefault(LIGHT, d.lightModel()),
                saved.getOrDefault(HEAVY, d.heavyModel()));
    }

    /**
     * 저장한다. API 키가 null 이면 기존 값을 그대로 두고(화면은 가린 값만 알고 있으므로), 빈 문자열이면 지운다.
     */
    @Transactional
    public AiSettings save(AiSettings update) {
        Map<String, String> plain = new LinkedHashMap<>();
        plain.put(PROVIDER, update.provider().name());
        plain.put(OLLAMA_URL, nz(update.ollamaUrl()));
        plain.put(OLLAMA_MODEL, nz(update.ollamaModel()));
        plain.put(ANTHROPIC_URL, nz(update.anthropicBaseUrl()));
        plain.put(ANTHROPIC_MODEL, nz(update.anthropicModel()));
        plain.put(OPENAI_URL, nz(update.openaiBaseUrl()));
        plain.put(OPENAI_MODEL, nz(update.openaiModel()));
        plain.put(GEMINI_URL, nz(update.geminiBaseUrl()));
        plain.put(GEMINI_MODEL, nz(update.geminiModel()));
        plain.put(LIGHT, nz(update.lightModel()));
        plain.put(HEAVY, nz(update.heavyModel()));
        plain.forEach((k, v) -> upsert(k, v, false));
        saveSecret(ANTHROPIC_KEY, update.anthropicApiKey());
        saveSecret(OPENAI_KEY, update.openaiApiKey());
        saveSecret(GEMINI_KEY, update.geminiApiKey());
        cached = null;
        AiSettings now = current();
        log.info("AI 설정 저장: {}", now.describe());
        return now;
    }

    /** 화면 값(키는 null = 그대로)을 지금 설정과 합친다. 연결 테스트처럼 저장 전에 써 볼 때. */
    public AiSettings merge(AiSettings update) {
        AiSettings c = current();
        return new AiSettings(update.provider(), update.ollamaUrl(), update.ollamaModel(),
                update.anthropicApiKey() == null ? c.anthropicApiKey() : update.anthropicApiKey(),
                update.anthropicBaseUrl(), update.anthropicModel(),
                update.openaiApiKey() == null ? c.openaiApiKey() : update.openaiApiKey(),
                update.openaiBaseUrl(), update.openaiModel(),
                update.geminiApiKey() == null ? c.geminiApiKey() : update.geminiApiKey(),
                update.geminiBaseUrl(), update.geminiModel(), update.lightModel(), update.heavyModel());
    }

    private void saveSecret(String key, String value) {
        if (value == null) {
            return;
        }
        if (value.isBlank()) {
            jdbc.sql("DELETE FROM app_setting WHERE key = :key").param("key", key).update();
            // 지웠으면 환경 변수 기본값으로도 돌아가지 않게 빈 값을 남긴다
            upsert(key, cipher.encrypt(""), true);
            return;
        }
        upsert(key, cipher.encrypt(value.trim()), true);
    }

    private void upsert(String key, String value, boolean secret) {
        jdbc.sql("""
                        INSERT INTO app_setting (key, value, secret, updated_at) VALUES (:key, :value, :secret, now())
                        ON CONFLICT (key) DO UPDATE SET value = EXCLUDED.value, secret = EXCLUDED.secret, updated_at = now()
                        """)
                .param("key", key).param("value", value).param("secret", secret)
                .update();
    }

    private static String nz(String s) {
        return s == null ? "" : s.trim();
    }
}
