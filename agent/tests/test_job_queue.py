"""실제 PostgreSQL 로 큐를 확인한다. TEST_DATABASE_URL 이 있을 때만 돈다.

    docker run -d --rm -p 5434:5432 -e POSTGRES_PASSWORD=t pgvector/pgvector:pg17
    TEST_DATABASE_URL=postgresql://postgres:t@localhost:5434/postgres pytest tests -q

테이블은 Spring 의 Flyway 스크립트(src/main/resources/db/migration)로 만든다. 스키마 주인은 Spring 이다.
"""
import os
import threading
from pathlib import Path

import pytest

DB = os.getenv("TEST_DATABASE_URL")
pytestmark = pytest.mark.skipif(not DB, reason="TEST_DATABASE_URL 없음")

MIGRATIONS = Path(__file__).resolve().parents[2] / "src/main/resources/db/migration"


@pytest.fixture()
def queue():
    from psycopg_pool import ConnectionPool
    from review_agent.job_queue import JobQueue

    pool = ConnectionPool(DB, min_size=1, max_size=8, open=True)
    with pool.connection() as conn:
        conn.execute("DROP SCHEMA public CASCADE; CREATE SCHEMA public; CREATE EXTENSION IF NOT EXISTS vector")
        for f in sorted(MIGRATIONS.glob("V*.sql"), key=lambda p: int(p.name[1:].split("__")[0])):
            conn.execute(f.read_text())
    yield JobQueue(pool)
    pool.close()


def test_넣고_꺼내고_끝내기(queue):
    assert queue.enqueue("acme/shop", 1, "abc1234") is True
    assert queue.enqueue("acme/shop", 1, "abc1234") is False
    job = queue.claim_next()
    assert (job.repository, job.pr_number, job.attempts) == ("acme/shop", 1, 1)
    assert queue.claim_next() is None, "RUNNING 인 작업은 다시 안 꺼낸다"
    queue.mark_done(job)
    with queue.pool.connection() as conn:
        assert conn.execute("SELECT status FROM review_job").fetchone()[0] == "DONE"


def test_실패하면_미뤘다가_횟수를_다_쓰면_FAILED(queue):
    queue.enqueue("acme/shop", 2, "abc1234")
    job = queue.claim_next()
    queue.mark_failed(job, "boom", max_attempts=1)
    with queue.pool.connection() as conn:
        assert conn.execute("SELECT status, last_error FROM review_job").fetchone() == ("FAILED", "boom")


def test_측정용_작업은_꺼내지_않는다(queue):
    queue.enqueue("eval/demo", 1, "abc1234")
    assert queue.claim_next() is None


def test_워커_여러_개가_동시에_꺼내도_중복이_없다(queue):
    for i in range(40):
        queue.enqueue("acme/shop", 100 + i, f"abc{i:04d}")
    claimed, lock = [], threading.Lock()

    def work():
        while (job := queue.claim_next()) is not None:
            with lock:
                claimed.append(job.id)

    threads = [threading.Thread(target=work) for _ in range(4)]
    [t.start() for t in threads]
    [t.join() for t in threads]
    assert len(claimed) == 40 and len(set(claimed)) == 40


def _status(queue, job_id):
    with queue.pool.connection() as conn:
        return conn.execute("SELECT status, attempts FROM review_job WHERE id = %s", (job_id,)).fetchone()


def test_오래_걸려_다른_워커가_다시_꺼낸_작업은_늦게_끝난_쪽_결과를_버린다(queue):
    queue.enqueue("acme/shop", 3, "abc1234")
    first = queue.claim_next()
    assert queue.touch(first) is True
    with queue.pool.connection() as conn:   # heartbeat 가 끊긴 채 10분 넘게 지났다고 친다
        conn.execute("UPDATE review_job SET locked_at = now() - interval '11 minutes'")
    second = queue.claim_next()
    assert (second.id, second.attempts) == (first.id, 2), "멈춘 작업은 다른 워커가 다시 꺼낸다"

    assert queue.touch(first) is False, "처음 워커는 더 이상 잡고 있지 않다"
    queue.mark_failed(first, "늦게 온 실패", max_attempts=1)
    assert _status(queue, first.id) == ("RUNNING", 2), "늦게 끝난 쪽은 상태를 못 바꾼다"
    queue.mark_done(second)
    assert _status(queue, first.id) == ("DONE", 2)


def test_heartbeat_를_남기면_10분이_지나도_다시_꺼내지_않는다(queue):
    queue.enqueue("acme/shop", 4, "abc1234")
    job = queue.claim_next()
    with queue.pool.connection() as conn:
        conn.execute("UPDATE review_job SET locked_at = now() - interval '11 minutes'")
    queue.touch(job)
    assert queue.claim_next() is None


def test_새_커밋으로_대체된_작업은_SUPERSEDED(queue):
    queue.enqueue("acme/shop", 5, "abc1234")
    job = queue.claim_next()
    queue.mark_superseded(job, "새 커밋으로 대체됨: abc1234 → def5678")
    assert _status(queue, job.id) == ("SUPERSEDED", 1)
    assert queue.claim_next() is None, "대체된 작업은 다시 하지 않는다"
