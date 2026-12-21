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

    # 아래 상태 바꾸기는 지금 이 작업을 잡고 있는 워커만 한다 (RUNNING 이고 attempts 가 꺼낼 때 값 그대로).
    # 오래 걸린 작업을 다른 워커가 다시 꺼냈으면 attempts 가 올라가 있어서 늦게 끝난 쪽의 결과는 반영되지 않는다.
    _MINE = "id = %s AND status = 'RUNNING' AND attempts = %s"

    def touch(self, job: Job) -> bool:
        """아직 일하는 중이라고 알린다 (1분마다). 이게 끊기고 10분이 지나야 다른 워커가 다시 꺼낸다."""
        with self.pool.connection() as conn:
            cur = conn.execute(f"UPDATE review_job SET locked_at = now() WHERE {self._MINE}", (job.id, job.attempts))
            return cur.rowcount == 1

    def mark_done(self, job: Job) -> None:
        with self.pool.connection() as conn:
            conn.execute(
                "UPDATE review_job SET status = 'DONE', locked_at = NULL, last_error = NULL,"
                f" updated_at = now(), finished_at = now() WHERE {self._MINE}",
                (job.id, job.attempts),
            )

    def mark_superseded(self, job: Job, reason: str) -> None:
        """리뷰하는 사이 PR 에 새 커밋이 올라와서 그만둔다. 다시 시도하지 않는다."""
        with self.pool.connection() as conn:
            conn.execute(
                "UPDATE review_job SET status = 'SUPERSEDED', locked_at = NULL, last_error = %s,"
                f" updated_at = now(), finished_at = now() WHERE {self._MINE}",
                (reason[:4000], job.id, job.attempts),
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
                 WHERE id = %s AND status = 'RUNNING' AND attempts = %s
                """,
                (status, error[:4000], status, backoff, job.id, job.attempts),
            )
