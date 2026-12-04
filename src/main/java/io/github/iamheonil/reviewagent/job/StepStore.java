package io.github.iamheonil.reviewagent.job;

import java.util.Optional;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * 단계 결과를 DB에 저장한다. 같은 작업을 다시 돌리면 이미 끝난 단계는 저장된 결과를 그대로 쓴다.
 * (LLM 호출처럼 비싼 단계를 실패 뒤에 다시 하지 않기 위해)
 */
@Component
public class StepStore {

    private static final Logger log = LoggerFactory.getLogger(StepStore.class);

    private final JdbcClient jdbc;
    private final JsonMapper jsonMapper;

    public StepStore(JdbcClient jdbc, JsonMapper jsonMapper) {
        this.jdbc = jdbc;
        this.jsonMapper = jsonMapper;
    }

    public <T> Optional<T> load(long jobId, String step, Class<T> type) {
        return jdbc.sql("SELECT output::text FROM review_step WHERE job_id = :jobId AND step = :step")
                .param("jobId", jobId)
                .param("step", step)
                .query(String.class)
                .optional()
                .map(json -> jsonMapper.readValue(json, type));
    }

    public <T> T run(long jobId, String step, Class<T> type, Supplier<T> action) {
        Optional<String> saved = jdbc.sql("SELECT output::text FROM review_step WHERE job_id = :jobId AND step = :step")
                .param("jobId", jobId)
                .param("step", step)
                .query(String.class)
                .optional();
        if (saved.isPresent()) {
            log.info("작업 {} 단계 {}: 저장된 결과 사용", jobId, step);
            return jsonMapper.readValue(saved.get(), type);
        }
        long started = System.nanoTime();
        T result = action.get();
        jdbc.sql("INSERT INTO review_step (job_id, step, output) VALUES (:jobId, :step, CAST(:output AS jsonb))")
                .param("jobId", jobId)
                .param("step", step)
                .param("output", jsonMapper.writeValueAsString(result))
                .update();
        log.info("작업 {} 단계 {}: 완료 ({} ms)", jobId, step, (System.nanoTime() - started) / 1_000_000);
        return result;
    }
}
