"""LangGraph 워커: 큐에서 작업을 꺼내 리뷰 그래프를 돌린다.

    python -m review_agent.worker
"""
import logging
import time

from psycopg_pool import ConnectionPool

from .config import Settings
from .graph import build_graph, run_review
from .job_queue import Job, JobQueue
from .tools import SpringTools

log = logging.getLogger("review_agent.worker")


def process(queue: JobQueue, graph, job: Job, max_attempts: int) -> None:
    try:
        state = run_review(graph, job.id)
        queue.mark_done(job.id)
        log.info("작업 %s 끝 (%s#%s): %s → %s", job.id, job.repository, job.pr_number,
                 " → ".join(state.get("trail", [])), state.get("comment_url"))
    except Exception as e:  # 한 작업 실패로 워커가 죽지 않게
        log.warning("작업 %s 실패 (시도 %s/%s): %s", job.id, job.attempts, max_attempts, e)
        queue.mark_failed(job, f"{type(e).__name__}: {e}", max_attempts)


def drain(queue: JobQueue, graph, max_attempts: int) -> int:
    """지금 꺼낼 수 있는 작업을 다 처리하고 처리한 수를 돌려준다."""
    done = 0
    while (job := queue.claim_next()) is not None:
        process(queue, graph, job, max_attempts)
        done += 1
    return done


def main() -> None:
    logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(name)s - %(message)s")
    s = Settings.from_env()
    if not s.agent_token:
        raise SystemExit("AGENT_TOKEN 이 없습니다 (Spring 의 AGENT_TOKEN 과 같은 값)")
    pool = ConnectionPool(s.database_url, min_size=1, max_size=2, open=True)
    queue = JobQueue(pool)
    graph = build_graph(SpringTools(s.spring_url, s.agent_token, s.tool_timeout_seconds))
    log.info("LangGraph 워커 시작: Spring %s, %s초마다 큐 확인", s.spring_url, s.poll_seconds)
    while True:
        try:
            drain(queue, graph, s.max_attempts)
        except Exception as e:  # DB 가 잠깐 끊겨도 다시 시도
            log.warning("큐 확인 실패: %s", e)
        time.sleep(s.poll_seconds)


if __name__ == "__main__":
    main()
