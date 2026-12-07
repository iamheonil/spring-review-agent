"""작업 큐. Spring 과 같은 PostgreSQL 테이블 review_job 을 쓴다 (테이블은 Spring 의 Flyway 가 만든다).

- FastAPI 가 enqueue 로 넣고, LangGraph 워커가 claim_next 로 꺼낸다.
- FOR UPDATE SKIP LOCKED: 워커를 여러 개 띄워도 같은 작업을 두 번 잡지 않는다.
- 실패하면 30초부터 두 배씩 미뤄 다시 하고, 횟수를 다 쓰면 FAILED.
- 화면의 "PR 번호로 리뷰"·"다시 돌리기"도 같은 테이블에 넣으므로 이 워커가 그대로 처리한다.
  (그래서 이 워커를 쓸 때는 Spring 워커를 꺼 둔다: REVIEW_WORKER_ENABLED=false)
"""
from dataclasses import dataclass
from typing import Optional

from psycopg_pool import ConnectionPool

# 10분 넘게 RUNNING 인 작업은 워커가 죽은 것으로 보고 다시 꺼낸다
STALE_LOCK_SECONDS = 600


@dataclass(frozen=True)
class Job:
    id: int
    repository: str
    pr_number: int
    head_sha: str
    attempts: int


class JobQueue:
    def __init__(self, pool: ConnectionPool):
        self.pool = pool

    def enqueue(self, repository: str, pr_number: int, head_sha: str) -> bool:
        """같은 커밋은 한 번만 넣는다. 새로 넣었으면 True."""
        with self.pool.connection() as conn:
            cur = conn.execute(
                """
                INSERT INTO review_job (repository, pr_number, head_sha)
                VALUES (%s, %s, %s)
                ON CONFLICT (repository, pr_number, head_sha) DO NOTHING
                """,
                (repository, pr_number, head_sha),
            )
            return cur.rowcount == 1

    def claim_next(self) -> Optional[Job]:
        with self.pool.connection() as conn:
            row = conn.execute(
                """
                UPDATE review_job
                   SET status = 'RUNNING', attempts = attempts + 1,
                       locked_at = now(), updated_at = now(), started_at = COALESCE(started_at, now())
                 WHERE id = (
                       SELECT id FROM review_job
                        WHERE ((status = 'QUEUED' AND next_run_at <= now())
                           OR (status = 'RUNNING' AND locked_at < now() - make_interval(secs => %s)))
                          AND repository NOT LIKE 'eval/%%'
                        ORDER BY id
                        LIMIT 1
                        FOR UPDATE SKIP LOCKED)
                RETURNING id, repository, pr_number, head_sha, attempts
                """,
                (STALE_LOCK_SECONDS,),
            ).fetchone()
            return Job(*row) if row else None

    def mark_done(self, job_id: int) -> None:
        with self.pool.connection() as conn:
            conn.execute(
                "UPDATE review_job SET status = 'DONE', locked_at = NULL, last_error = NULL,"
                " updated_at = now(), finished_at = now() WHERE id = %s",
                (job_id,),
            )

    def mark_failed(self, job: Job, error: str, max_attempts: int) -> None:
        retry = job.attempts < max_attempts
        backoff = 30 * (1 << min(job.attempts - 1, 6))
        status = "QUEUED" if retry else "FAILED"
        with self.pool.connection() as conn:
            conn.execute(
                """
                UPDATE review_job
                   SET status = %s, locked_at = NULL, last_error = %s,
                       finished_at = CASE WHEN %s = 'FAILED' THEN now() END,
                       next_run_at = now() + make_interval(secs => %s), updated_at = now()
                 WHERE id = %s
                """,
                (status, error[:4000], status, backoff, job.id),
            )
