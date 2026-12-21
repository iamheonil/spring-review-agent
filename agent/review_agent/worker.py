"""LangGraph 워커: 큐에서 작업을 꺼내 리뷰 그래프를 돌린다.

    python -m review_agent.worker
"""
import logging
import signal
import threading

from psycopg_pool import ConnectionPool

from .config import Settings
from .graph import build_graph, run_review
from .job_queue import Job, JobQueue
from .tools import SpringTools, Superseded

log = logging.getLogger("review_agent.worker")


# 작업 하나를 도는 동안 이 간격으로 "아직 일하는 중"을 남긴다 (로컬 모델이면 리뷰가 10분을 쉽게 넘긴다)
HEARTBEAT_SECONDS = 60.0


def _heartbeat(queue: JobQueue, job: Job, done: threading.Event, every: float) -> None:
    while not done.wait(every):
        try:
            if not queue.touch(job):
                log.warning("작업 %s 을 더 이상 잡고 있지 않습니다 (다른 워커가 다시 꺼냄)", job.id)
        except Exception as e:  # DB 가 잠깐 끊겨도 리뷰는 계속
            log.debug("작업 %s heartbeat 실패: %s", job.id, e)


def process(queue: JobQueue, graph, job: Job, max_attempts: int, heartbeat_seconds: float = HEARTBEAT_SECONDS) -> None:
    done = threading.Event()
    beat = threading.Thread(target=_heartbeat, args=(queue, job, done, heartbeat_seconds),
                            name=f"heartbeat-{job.id}", daemon=True)
    beat.start()
    try:
        state = run_review(graph, job.id)
        queue.mark_done(job)
        log.info("작업 %s 끝 (%s#%s): %s → %s", job.id, job.repository, job.pr_number,
                 " → ".join(state.get("trail", [])), state.get("comment_url"))
    except Superseded as e:
        log.info("작업 %s 멈춤: %s", job.id, e)
        queue.mark_superseded(job, str(e))
    except Exception as e:  # 한 작업 실패로 워커가 죽지 않게
        log.warning("작업 %s 실패 (시도 %s/%s): %s", job.id, job.attempts, max_attempts, e)
        queue.mark_failed(job, f"{type(e).__name__}: {e}", max_attempts)
    finally:
        done.set()
        beat.join(timeout=5)


def drain(queue: JobQueue, graph, max_attempts: int, stop: threading.Event | None = None) -> int:
    """지금 꺼낼 수 있는 작업을 다 처리하고 처리한 수를 돌려준다.
    stop 이 켜지면 하던 작업까지만 끝내고 새 작업은 꺼내지 않는다 (꺼낸 채 죽으면 10분 동안 RUNNING 으로 남으니까)."""
    done = 0
    while not (stop and stop.is_set()) and (job := queue.claim_next()) is not None:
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
    stop = threading.Event()

    def on_signal(signum, _frame):  # docker stop(SIGTERM)·Ctrl+C: 하던 리뷰는 끝내고 멈춘다
        log.info("멈춤 신호(%s): 하던 작업까지만 끝내고 멈춥니다", signal.Signals(signum).name)
        stop.set()

    signal.signal(signal.SIGTERM, on_signal)
    signal.signal(signal.SIGINT, on_signal)
    log.info("LangGraph 워커 시작: Spring %s, %s초마다 큐 확인", s.spring_url, s.poll_seconds)
    while not stop.is_set():
        try:
            drain(queue, graph, s.max_attempts, stop)
        except Exception as e:  # DB 가 잠깐 끊겨도 다시 시도
            log.warning("큐 확인 실패: %s", e)
        stop.wait(s.poll_seconds)
    pool.close()
    log.info("LangGraph 워커 멈춤")


if __name__ == "__main__":
    main()
