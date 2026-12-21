package io.github.iamheonil.reviewagent.job;

import java.time.Duration;
import java.util.Optional;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class ReviewJobRepository {

    /** 이 시간 넘게 RUNNING 인 작업은 워커가 죽은 것으로 보고 다시 꺼낸다. */
    static final Duration STALE_LOCK = Duration.ofMinutes(10);

    private final JdbcClient jdbc;

    public ReviewJobRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** 같은 커밋은 한 번만 등록한다. 새로 등록했으면 true. */
    public boolean enqueue(NewReviewJob job) {
        int inserted = jdbc.sql("""
                        INSERT INTO review_job (repository, pr_number, head_sha)
                        VALUES (:repository, :prNumber, :headSha)
                        ON CONFLICT (repository, pr_number, head_sha) DO NOTHING
                        """)
                .paramSource(job)
                .update();
        return inserted == 1;
    }

    /**
     * 실행할 작업 하나를 잡는다. 다른 워커가 잡고 있는 행은 SKIP LOCKED 로 건너뛰므로
     * 워커를 여러 대 띄워도 같은 작업을 두 번 처리하지 않는다.
     */
    @Transactional
    public Optional<ReviewJob> claimNext() {
        return jdbc.sql("""
                        UPDATE review_job
                           SET status = 'RUNNING', attempts = attempts + 1,
                               locked_at = now(), updated_at = now(), started_at = COALESCE(started_at, now())
                         WHERE id = (
                               SELECT id FROM review_job
                                WHERE ((status = 'QUEUED' AND next_run_at <= now())
                                   OR (status = 'RUNNING' AND locked_at < now() - make_interval(secs => :staleSeconds)))
                                  AND repository NOT LIKE 'eval/%'
                                ORDER BY id
                                LIMIT 1
                                FOR UPDATE SKIP LOCKED)
                        RETURNING id, repository, pr_number, head_sha, attempts
                        """)
                .param("staleSeconds", STALE_LOCK.toSeconds())
                .query((rs, n) -> new ReviewJob(
                        rs.getLong("id"), rs.getString("repository"), rs.getInt("pr_number"),
                        rs.getString("head_sha"), rs.getInt("attempts")))
                .optional();
    }

    /**
     * 측정용 작업을 바로 잡는다. 측정 작업(eval/...)은 워커가 꺼내 가지 않으므로 측정 쪽에서 직접 잡는다.
     */
    @Transactional
    public Optional<ReviewJob> claim(String repository, int prNumber, String headSha) {
        return jdbc.sql("""
                        UPDATE review_job
                           SET status = 'RUNNING', attempts = attempts + 1, locked_at = now(), updated_at = now(),
                               started_at = COALESCE(started_at, now())
                         WHERE repository = :repository AND pr_number = :prNumber AND head_sha = :headSha
                        RETURNING id, repository, pr_number, head_sha, attempts
                        """)
                .param("repository", repository).param("prNumber", prNumber).param("headSha", headSha)
                .query((rs, n) -> new ReviewJob(
                        rs.getLong("id"), rs.getString("repository"), rs.getInt("pr_number"),
                        rs.getString("head_sha"), rs.getInt("attempts")))
                .optional();
    }

    /** 어떤 AI 로 돌렸는지 남긴다 (대시보드·상세 화면용). */
    public void recordModel(long id, String provider, String model) {
        jdbc.sql("UPDATE review_job SET ai_provider = :provider, ai_model = :model WHERE id = :id")
                .param("provider", provider).param("model", model).param("id", id)
                .update();
    }

    /** 처음부터 다시 돌린다. 저장된 단계 결과를 지우고 큐에 다시 넣는다. 작업이 없거나 실행 중이면 false. */
    @Transactional
    public boolean requeue(long id) {
        int updated = jdbc.sql("""
                        UPDATE review_job SET status = 'QUEUED', attempts = 0, next_run_at = now(), locked_at = NULL,
                               last_error = NULL, started_at = NULL, finished_at = NULL, updated_at = now()
                         WHERE id = :id AND status <> 'RUNNING'
                        """).param("id", id).update();
        if (updated == 1) {
            jdbc.sql("DELETE FROM review_step WHERE job_id = :id").param("id", id).update();
        }
        return updated == 1;
    }

    /*
     * 아래 상태 바꾸기는 "지금 이 작업을 잡고 있는 워커"만 할 수 있다 (status = RUNNING, attempts 가 꺼낼 때 값 그대로).
     * 오래 걸린 작업을 다른 워커가 다시 꺼냈으면 attempts 가 하나 올라가 있어서, 원래 워커의 늦은 결과는 반영되지 않는다.
     */

    /** 아직 일하는 중이라고 알린다. 워커가 1분마다 부른다. 이게 끊기고 10분이 지나야 다른 워커가 다시 꺼낸다. 잡고 있으면 true. */
    public boolean touch(ReviewJob job) {
        return jdbc.sql("UPDATE review_job SET locked_at = now() WHERE id = :id AND status = 'RUNNING' AND attempts = :attempts")
                .param("id", job.id()).param("attempts", job.attempts())
                .update() == 1;
    }

    public void markDone(ReviewJob job) {
        jdbc.sql("""
                        UPDATE review_job SET status = 'DONE', locked_at = NULL, last_error = NULL, updated_at = now(), finished_at = now()
                         WHERE id = :id AND status = 'RUNNING' AND attempts = :attempts
                        """)
                .param("id", job.id()).param("attempts", job.attempts())
                .update();
    }

    /** 리뷰하는 사이 PR 에 새 커밋이 올라와서 그만둔다. 다시 시도하지 않는다. */
    public void markSuperseded(ReviewJob job, String reason) {
        jdbc.sql("""
                        UPDATE review_job SET status = 'SUPERSEDED', locked_at = NULL, last_error = :reason,
                               updated_at = now(), finished_at = now()
                         WHERE id = :id AND status = 'RUNNING' AND attempts = :attempts
                        """)
                .param("reason", reason).param("id", job.id()).param("attempts", job.attempts())
                .update();
    }

    /** 다시 시도할 수 있으면 backoff 뒤로 미루고, 횟수를 다 썼으면 FAILED. */
    public void markFailed(ReviewJob job, String error, int maxAttempts) {
        boolean retry = job.attempts() < maxAttempts;
        long backoffSeconds = 30L * (1L << Math.min(job.attempts() - 1, 6));
        jdbc.sql("""
                        UPDATE review_job
                           SET status = :status, locked_at = NULL, last_error = :error,
                               finished_at = CASE WHEN :status = 'FAILED' THEN now() END,
                               next_run_at = now() + make_interval(secs => :backoff), updated_at = now()
                         WHERE id = :id AND status = 'RUNNING' AND attempts = :attempts
                        """)
                .param("status", retry ? "QUEUED" : "FAILED")
                .param("error", error)
                .param("backoff", backoffSeconds)
                .param("id", job.id())
                .param("attempts", job.attempts())
                .update();
    }

    public Optional<ReviewJob> find(long id) {
        return jdbc.sql("SELECT id, repository, pr_number, head_sha, attempts FROM review_job WHERE id = :id")
                .param("id", id)
                .query((rs, n) -> new ReviewJob(
                        rs.getLong("id"), rs.getString("repository"), rs.getInt("pr_number"),
                        rs.getString("head_sha"), rs.getInt("attempts")))
                .optional();
    }

    public Optional<String> statusOf(long id) {
        return jdbc.sql("SELECT status FROM review_job WHERE id = :id").param("id", id).query(String.class).optional();
    }
}
