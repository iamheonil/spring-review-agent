import threading

from review_agent.graph import build_graph
from review_agent.job_queue import Job
from review_agent.worker import drain
from tests.test_graph import FakeTools


class FakeQueue:
    def __init__(self, jobs):
        self.jobs = list(jobs)
        self.done, self.failed = [], []

    def claim_next(self):
        return self.jobs.pop(0) if self.jobs else None

    def mark_done(self, job_id):
        self.done.append(job_id)

    def mark_failed(self, job, error, max_attempts):
        self.failed.append((job.id, error))


def test_끝난_작업은_DONE_도구가_실패하면_다시_하도록_넘긴다():
    class Broken(FakeTools):
        def judge(self, job_id):
            raise RuntimeError("모델 연결 실패")

    q = FakeQueue([Job(1, "a/b", 1, "abc1234", 1)])
    assert drain(q, build_graph(FakeTools()), 3) == 1
    assert q.done == [1]

    q = FakeQueue([Job(2, "a/b", 2, "abc1234", 1)])
    drain(q, build_graph(Broken()), 3)
    assert q.done == [] and q.failed[0][0] == 2 and "모델 연결 실패" in q.failed[0][1]


def test_멈춤_신호가_오면_하던_작업까지만_끝내고_새_작업은_안_꺼낸다():
    stop = threading.Event()

    class StopAfterFirst(FakeTools):
        def publish(self, job_id, failure_attempt=0):
            stop.set()  # 첫 작업을 처리하는 도중에 docker stop 이 왔다고 친다
            return super().publish(job_id, failure_attempt)

    q = FakeQueue([Job(1, "a/b", 1, "abc1234", 1), Job(2, "a/b", 2, "abc1234", 1)])
    assert drain(q, build_graph(StopAfterFirst()), 3, stop) == 1
    assert q.done == [1]
    assert [j.id for j in q.jobs] == [2], "두 번째 작업은 큐에 그대로 남는다"
