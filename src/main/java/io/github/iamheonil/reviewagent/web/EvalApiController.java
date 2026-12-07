package io.github.iamheonil.reviewagent.web;

import java.util.List;
import java.util.Map;

import io.github.iamheonil.reviewagent.eval.EvalService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

@RestController
@RequestMapping("/api/eval")
public class EvalApiController {

    private final EvalService eval;
    private final JdbcClient jdbc;
    private final JsonMapper json;

    public EvalApiController(EvalService eval, JdbcClient jdbc, JsonMapper json) {
        this.eval = eval;
        this.jdbc = jdbc;
        this.json = json;
    }

    @GetMapping("/runs")
    public List<Map<String, Object>> runs() {
        eval.markStaleRuns();   // 끊긴 측정이 "진행 중"으로 남아 시작 버튼을 막지 않게
        return jdbc.sql("""
                        SELECT id, status, ai_provider, ai_model, total_cases, done_cases, tp, fn, fp, duration_ms,
                               error, started_at, finished_at
                          FROM eval_run ORDER BY id DESC LIMIT 50
                        """).query().listOfRows();
    }

    @GetMapping("/runs/{id}")
    public Map<String, Object> run(@PathVariable long id) {
        Map<String, Object> row = jdbc.sql("""
                        SELECT id, status, ai_provider, ai_model, total_cases, done_cases, tp, fn, fp, duration_ms,
                               report_md, cases::text AS cases, error, started_at, finished_at
                          FROM eval_run WHERE id = :id
                        """).param("id", id).query().listOfRows().stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        Map<String, Object> out = new java.util.LinkedHashMap<>(row);
        Object cases = row.get("cases");
        out.put("cases", cases == null ? List.of() : json.readTree(cases.toString()));
        return out;
    }

    /** 측정 시작. 케이스 10개를 실제 모델로 돌리므로 로컬 CPU 면 수십 분 걸린다. */
    @PostMapping("/runs")
    public ResponseEntity<Map<String, Object>> start() {
        try {
            return ResponseEntity.status(HttpStatus.ACCEPTED).body(Map.of("id", eval.startAsync()));
        } catch (IllegalStateException e) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", e.getMessage()));
        }
    }
}
