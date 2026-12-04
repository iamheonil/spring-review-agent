package io.github.iamheonil.reviewagent.ai;

import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

/** 예비 키와 키별 사용량. 키 원문은 암호화해서 넣고, 읽을 때 푼다. */
@Repository
public class AiKeyRepository {

    private static final Logger log = LoggerFactory.getLogger(AiKeyRepository.class);

    private final JdbcClient jdbc;
    private final SecretCipher cipher;

    public AiKeyRepository(JdbcClient jdbc, SecretCipher cipher) {
        this.jdbc = jdbc;
        this.cipher = cipher;
    }

    /** 우선순위 순서. 풀 수 없는 키(암호화 키가 바뀐 경우)는 빈 키로 읽는다. */
    public List<AiKey> findAll() {
        return jdbc.sql("SELECT * FROM ai_key ORDER BY priority, id")
                .query((rs, n) -> new AiKey(rs.getLong("id"), rs.getString("label"), AiProvider.parse(rs.getString("provider")),
                        decrypt(rs.getLong("id"), rs.getString("api_key")), rs.getString("base_url"), rs.getString("model"),
                        rs.getInt("priority"), rs.getBoolean("enabled")))
                .list();
    }

    public Optional<AiKey> find(long id) {
        return findAll().stream().filter(k -> k.id() == id).findFirst();
    }

    public long insert(AiKey k) {
        var holder = new GeneratedKeyHolder();
        jdbc.sql("""
                        INSERT INTO ai_key (label, provider, api_key, base_url, model, priority, enabled)
                        VALUES (:label, :provider, :key, :url, :model, :priority, :enabled)
                        """)
                .param("label", k.label()).param("provider", k.provider().name())
                .param("key", AiSettings.blank(k.apiKey()) ? "" : cipher.encrypt(k.apiKey().trim()))
                .param("url", nz(k.baseUrl())).param("model", nz(k.model()))
                .param("priority", k.priority()).param("enabled", k.enabled())
                .update(holder, "id");
        return holder.getKey().longValue();
    }

    /** apiKey 가 null 이면 원래 키를 그대로 둔다 (화면은 가린 값만 안다). */
    public boolean update(AiKey k) {
        String sql = k.apiKey() == null
                ? "UPDATE ai_key SET label=:label, provider=:provider, base_url=:url, model=:model, priority=:priority, enabled=:enabled WHERE id=:id"
                : "UPDATE ai_key SET label=:label, provider=:provider, api_key=:key, base_url=:url, model=:model, priority=:priority, enabled=:enabled WHERE id=:id";
        var spec = jdbc.sql(sql).param("id", k.id()).param("label", k.label()).param("provider", k.provider().name())
                .param("url", nz(k.baseUrl())).param("model", nz(k.model()))
                .param("priority", k.priority()).param("enabled", k.enabled());
        if (k.apiKey() != null) {
            spec = spec.param("key", k.apiKey().isBlank() ? "" : cipher.encrypt(k.apiKey().trim()));
        }
        return spec.update() > 0;
    }

    public boolean delete(long id) {
        jdbc.sql("DELETE FROM ai_key_usage WHERE ref = :ref").param("ref", "key:" + id).update();
        return jdbc.sql("DELETE FROM ai_key WHERE id = :id").param("id", id).update() > 0;
    }

    /** 호출 한 번의 결과를 오늘 사용량에 더한다. */
    public void record(String ref, boolean ok, boolean rateLimited, long inputTokens, long outputTokens) {
        jdbc.sql("""
                        INSERT INTO ai_key_usage (ref, day, calls, failures, rate_limited, input_tokens, output_tokens, last_used_at)
                        VALUES (:ref, CURRENT_DATE, 1, :f, :r, :in, :out, now())
                        ON CONFLICT (ref, day) DO UPDATE SET
                            calls = ai_key_usage.calls + 1,
                            failures = ai_key_usage.failures + EXCLUDED.failures,
                            rate_limited = ai_key_usage.rate_limited + EXCLUDED.rate_limited,
                            input_tokens = ai_key_usage.input_tokens + EXCLUDED.input_tokens,
                            output_tokens = ai_key_usage.output_tokens + EXCLUDED.output_tokens,
                            last_used_at = now()
                        """)
                .param("ref", ref).param("f", ok ? 0 : 1).param("r", rateLimited ? 1 : 0)
                .param("in", inputTokens).param("out", outputTokens)
                .update();
    }

    public record Usage(long todayCalls, long todayFailures, long todayRateLimited, long todayInputTokens,
                        long todayOutputTokens, long totalCalls, long totalInputTokens, long totalOutputTokens,
                        OffsetDateTime lastUsedAt) {

        static final Usage EMPTY = new Usage(0, 0, 0, 0, 0, 0, 0, 0, null);
    }

    public Map<String, Usage> usage() {
        Map<String, Usage> out = new HashMap<>();
        jdbc.sql("""
                        SELECT ref,
                               COALESCE(SUM(calls) FILTER (WHERE day = CURRENT_DATE), 0)         AS t_calls,
                               COALESCE(SUM(failures) FILTER (WHERE day = CURRENT_DATE), 0)      AS t_fail,
                               COALESCE(SUM(rate_limited) FILTER (WHERE day = CURRENT_DATE), 0)  AS t_rl,
                               COALESCE(SUM(input_tokens) FILTER (WHERE day = CURRENT_DATE), 0)  AS t_in,
                               COALESCE(SUM(output_tokens) FILTER (WHERE day = CURRENT_DATE), 0) AS t_out,
                               SUM(calls) AS calls, SUM(input_tokens) AS tin, SUM(output_tokens) AS tout,
                               MAX(last_used_at) AS last_used
                        FROM ai_key_usage GROUP BY ref
                        """)
                .query(rs -> {
                    out.put(rs.getString("ref"), new Usage(rs.getLong("t_calls"), rs.getLong("t_fail"), rs.getLong("t_rl"),
                            rs.getLong("t_in"), rs.getLong("t_out"), rs.getLong("calls"), rs.getLong("tin"), rs.getLong("tout"),
                            rs.getObject("last_used", OffsetDateTime.class)));
                });
        return out;
    }

    private String decrypt(long id, String value) {
        if (value == null || value.isEmpty()) {
            return "";
        }
        try {
            return cipher.decrypt(value);
        } catch (RuntimeException e) {
            log.warn("예비 키 {} 를 풀 수 없어 빈 키로 둡니다: {}", id, e.getMessage());
            return "";
        }
    }

    private static String nz(String s) {
        return s == null ? "" : s.trim();
    }
}
