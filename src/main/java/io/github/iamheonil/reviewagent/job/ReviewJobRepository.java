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
                               locked_at = now(), updated_at = now()
                         WHERE id = (
                               SELECT id FROM review_job
                                WHERE (status = 'QUEUED' AND next_run_at <= now())
                                   OR (status = 'RUNNING' AND locked_at < now() - make_interval(secs => :staleSeconds))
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

    public void markDone(long id) {
        jdbc.sql("UPDATE review_job SET status = 'DONE', locked_at = NULL, last_error = NULL, updated_at = now() WHERE id = :id")
                .param("id", id)
                .update();
    }

    /** 다시 시도할 수 있으면 backoff 뒤로 미루고, 횟수를 다 썼으면 FAILED. */
    public void markFailed(ReviewJob job, String error, int maxAttempts) {
        boolean retry = job.attempts() < maxAttempts;
        long backoffSeconds = 30L * (1L << Math.min(job.attempts() - 1, 6));
        jdbc.sql("""
                        UPDATE review_job
                           SET status = :status, locked_at = NULL, last_error = :error,
                               next_run_at = now() + make_interval(secs => :backoff), updated_at = now()
                         WHERE id = :id
                        """)
                .param("status", retry ? "QUEUED" : "FAILED")
                .param("error", error)
                .param("backoff", backoffSeconds)
                .param("id", job.id())
                .update();
    }

    public Optional<String> statusOf(long id) {
        return jdbc.sql("SELECT status FROM review_job WHERE id = :id").param("id", id).query(String.class).optional();
    }
}
