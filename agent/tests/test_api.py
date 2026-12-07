from fastapi.testclient import TestClient

from review_agent.api import create_app
from review_agent.config import Settings


class FakeQueue:
    def __init__(self):
        self.jobs = set()

    def enqueue(self, repository, pr_number, head_sha):
        key = (repository, pr_number, head_sha)
        if key in self.jobs:
            return False
        self.jobs.add(key)
        return True


def settings(token="ingest"):
    return Settings(database_url="", spring_url="", agent_token="", ingest_token=token,
                    poll_seconds=1, max_attempts=3, tool_timeout_seconds=1)


BODY = {"repository": "acme/shop", "pr_number": 7, "head_sha": "abc1234"}


def test_토큰이_맞으면_큐에_넣고_202():
    queue = FakeQueue()
    with TestClient(create_app(queue, settings())) as c:
        r = c.post("/reviews", json=BODY, headers={"X-Ingest-Token": "ingest"})
        assert r.status_code == 202
        assert r.json()["queued"] is True
        assert queue.jobs == {("acme/shop", 7, "abc1234")}


def test_같은_커밋은_한_번만():
    queue = FakeQueue()
    with TestClient(create_app(queue, settings())) as c:
        c.post("/reviews", json=BODY, headers={"X-Ingest-Token": "ingest"})
        r = c.post("/reviews", json=BODY, headers={"X-Ingest-Token": "ingest"})
        assert r.json() == {"queued": False, "duplicate": True, "repository": "acme/shop", "pr_number": 7}


def test_토큰이_틀리면_401():
    with TestClient(create_app(FakeQueue(), settings())) as c:
        assert c.post("/reviews", json=BODY).status_code == 401
        assert c.post("/reviews", json=BODY, headers={"X-Ingest-Token": "no"}).status_code == 401


def test_토큰_설정이_없으면_503():
    with TestClient(create_app(FakeQueue(), settings(token=""))) as c:
        assert c.post("/reviews", json=BODY, headers={"X-Ingest-Token": ""}).status_code == 503


def test_형식이_이상하면_422():
    with TestClient(create_app(FakeQueue(), settings())) as c:
        h = {"X-Ingest-Token": "ingest"}
        assert c.post("/reviews", json={**BODY, "repository": "eval/x"}, headers=h).status_code == 422
        assert c.post("/reviews", json={**BODY, "head_sha": "zzz; rm"}, headers=h).status_code == 422
        assert c.post("/reviews", json={**BODY, "pr_number": 0}, headers=h).status_code == 422
