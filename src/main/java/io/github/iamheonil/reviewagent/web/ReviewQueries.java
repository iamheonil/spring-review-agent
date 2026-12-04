package io.github.iamheonil.reviewagent.web;

import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 화면용 조회. 측정 작업(eval/...)은 리뷰 목록에서 뺀다. */
@Repository
public class ReviewQueries {

    private final JdbcClient jdbc;
    private final JsonMapper json;

    public ReviewQueries(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    public record JobRow(long id, String repository, int prNumber, String headSha, String status, int attempts,
                         Integer findings, String commentUrl, String aiProvider, String aiModel, String lastError,
                         OffsetDateTime createdAt, OffsetDateTime startedAt, OffsetDateTime finishedAt, Long durationMs) {
    }

    private static final String SELECT = """
            SELECT j.id, j.repository, j.pr_number, j.head_sha, j.status, j.attempts, j.ai_provider, j.ai_model,
                   j.last_error, j.created_at, j.started_at, j.finished_at,
                   (p.output ->> 'findings')::int AS findings, p.output ->> 'commentUrl' AS comment_url,
                   (EXTRACT(EPOCH FROM (j.finished_at - j.started_at)) * 1000)::bigint AS duration_ms
              FROM review_job j
              LEFT JOIN review_step p ON p.job_id = j.id AND p.step = 'PUBLISH'
            """;

    public record Page(List<JobRow> items, long total) {
    }

    public Page list(String status, String query, int page, int size) {
        String where = " WHERE j.repository NOT LIKE 'eval/%'"
                + (status == null || status.isBlank() ? "" : " AND j.status = :status")
                + (query == null || query.isBlank() ? "" : " AND j.repository ILIKE :q");
        var countSpec = jdbc.sql("SELECT count(*) FROM review_job j" + where);
        var listSpec = jdbc.sql(SELECT + where + " ORDER BY j.id DESC LIMIT :size OFFSET :offset")
                .param("size", size).param("offset", page * size);
        if (status != null && !status.isBlank()) {
            countSpec = countSpec.param("status", status);
            listSpec = listSpec.param("status", status);
        }
        if (query != null && !query.isBlank()) {
            countSpec = countSpec.param("q", "%" + query + "%");
            listSpec = listSpec.param("q", "%" + query + "%");
        }
        return new Page(listSpec.query(this::row).list(), countSpec.query(Long.class).single());
    }

    public Optional<JobRow> find(long id) {
        return jdbc.sql(SELECT + " WHERE j.id = :id").param("id", id).query(this::row).optional();
    }

    /** 단계 이름 → 저장된 결과(JSON), 끝난 시각 순. */
    public Map<String, JsonNode> steps(long id) {
        Map<String, JsonNode> out = new LinkedHashMap<>();
        jdbc.sql("SELECT step, output::text AS output FROM review_step WHERE job_id = :id ORDER BY completed_at")
                .param("id", id)
                .query(rs -> {
                    out.put(rs.getString("step"), json.readTree(rs.getString("output")));
                });
        return out;
    }

    public record StepTime(String step, OffsetDateTime completedAt) {
    }

    public List<StepTime> stepTimes(long id) {
        return jdbc.sql("SELECT step, completed_at FROM review_step WHERE job_id = :id ORDER BY completed_at")
                .param("id", id)
                .query((rs, n) -> new StepTime(rs.getString("step"), rs.getObject("completed_at", OffsetDateTime.class)))
                .list();
    }

    public record Summary(long total, long queued, long running, long done, long failed, long findings,
                          Long avgDurationMs, long last7Days) {
    }

    public Summary summary() {
        return jdbc.sql("""
                        SELECT count(*) AS total,
                               count(*) FILTER (WHERE status = 'QUEUED') AS queued,
                               count(*) FILTER (WHERE status = 'RUNNING') AS running,
                               count(*) FILTER (WHERE status = 'DONE') AS done,
                               count(*) FILTER (WHERE status = 'FAILED') AS failed,
                               COALESCE(sum((p.output ->> 'findings')::int), 0) AS findings,
                               (avg(EXTRACT(EPOCH FROM (j.finished_at - j.started_at))) FILTER (WHERE j.status = 'DONE') * 1000)::bigint AS avg_ms,
                               count(*) FILTER (WHERE j.created_at > now() - interval '7 days') AS last7
                          FROM review_job j
                          LEFT JOIN review_step p ON p.job_id = j.id AND p.step = 'PUBLISH'
                         WHERE j.repository NOT LIKE 'eval/%'
                        """)
                .query((rs, n) -> new Summary(rs.getLong("total"), rs.getLong("queued"), rs.getLong("running"),
                        rs.getLong("done"), rs.getLong("failed"), rs.getLong("findings"),
                        (Long) rs.getObject("avg_ms"), rs.getLong("last7")))
                .single();
    }

    public record Daily(String day, long reviews, long findings) {
    }

    /** 최근 14일 하루별 리뷰 수와 지적 수. 비어 있는 날도 0 으로 채운다. */
    public List<Daily> daily() {
        return jdbc.sql("""
                        SELECT to_char(d.day, 'YYYY-MM-DD') AS day,
                               count(j.id) AS reviews,
                               COALESCE(sum((p.output ->> 'findings')::int), 0) AS findings
                          FROM generate_series(current_date - 13, current_date, interval '1 day') AS d(day)
                          LEFT JOIN review_job j ON j.created_at::date = d.day::date AND j.repository NOT LIKE 'eval/%'
                          LEFT JOIN review_step p ON p.job_id = j.id AND p.step = 'PUBLISH'
                         GROUP BY d.day ORDER BY d.day
                        """)
                .query((rs, n) -> new Daily(rs.getString("day"), rs.getLong("reviews"), rs.getLong("findings")))
                .list();
    }

    public record RuleCount(String ruleId, long count) {
    }

    /** 가장 많이 지적된 규칙. RECHECK(없으면 VERIFY) 의 kept 를 센다. */
    public List<RuleCount> topRules(int limit) {
        return jdbc.sql("""
                        SELECT f ->> 'ruleId' AS rule_id, count(*) AS cnt
                          FROM review_job j
                          JOIN review_step s ON s.job_id = j.id AND s.step = 'RECHECK'
                          CROSS JOIN LATERAL jsonb_array_elements(s.output -> 'kept') AS f
                         WHERE j.repository NOT LIKE 'eval/%'
                         GROUP BY 1 ORDER BY 2 DESC, 1 LIMIT :limit
                        """)
                .param("limit", limit)
                .query((rs, n) -> new RuleCount(rs.getString("rule_id"), rs.getLong("cnt")))
                .list();
    }

    private JobRow row(java.sql.ResultSet rs, int n) throws java.sql.SQLException {
        return new JobRow(rs.getLong("id"), rs.getString("repository"), rs.getInt("pr_number"), rs.getString("head_sha"),
                rs.getString("status"), rs.getInt("attempts"), (Integer) rs.getObject("findings"), rs.getString("comment_url"),
                rs.getString("ai_provider"), rs.getString("ai_model"), rs.getString("last_error"),
                rs.getObject("created_at", OffsetDateTime.class), rs.getObject("started_at", OffsetDateTime.class),
                rs.getObject("finished_at", OffsetDateTime.class), (Long) rs.getObject("duration_ms"));
    }
}
