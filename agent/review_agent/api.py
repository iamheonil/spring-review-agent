"""FastAPI 접수 서버: n8n 이 걸러서 보낸 PR 을 큐에 넣고 바로 202 를 돌려준다.

    uvicorn review_agent.api:app --host 0.0.0.0 --port 8000

리뷰는 몇 분씩 걸리므로 여기서 기다리지 않는다. 받는 서버와 처리하는 워커를 나눠서,
PR 이 한꺼번에 몰려도 접수는 막히지 않고 워커는 자기 속도로 하나씩 처리한다.
"""
import hmac
import re
from contextlib import asynccontextmanager
from typing import Optional

from fastapi import Depends, FastAPI, Header, HTTPException, status
from pydantic import BaseModel, Field

from .config import Settings

REPO_PATTERN = re.compile(r"^[\w.-]+/[\w.-]+$")
SHA_PATTERN = re.compile(r"^[0-9a-fA-F]{7,64}$")


class ReviewRequest(BaseModel):
    repository: str = Field(description="owner/name", examples=["iamheonil/demo"])
    pr_number: int = Field(gt=0)
    head_sha: str
    source: str = Field(default="n8n", description="어디서 왔는지 (로그용)")


def create_app(queue=None, settings: Optional[Settings] = None) -> FastAPI:
    """queue·settings 를 바꿔 끼우면 DB 없이 테스트할 수 있다."""
    settings = settings or Settings.from_env()
    state: dict = {"queue": queue}

    @asynccontextmanager
    async def lifespan(app: FastAPI):
        pool = None
        if state["queue"] is None:
            from psycopg_pool import ConnectionPool
            from .job_queue import JobQueue
            pool = ConnectionPool(settings.database_url, min_size=1, max_size=5, open=True)
            state["queue"] = JobQueue(pool)
        yield
        if pool is not None:
            pool.close()

    app = FastAPI(title="spring-review-agent 접수 서버", lifespan=lifespan)

    def check_token(x_ingest_token: Optional[str] = Header(default=None)) -> None:
        if not settings.ingest_token:
            raise HTTPException(status.HTTP_503_SERVICE_UNAVAILABLE, "INGEST_TOKEN not configured")
        if x_ingest_token is None or not hmac.compare_digest(x_ingest_token, settings.ingest_token):
            raise HTTPException(status.HTTP_401_UNAUTHORIZED, "invalid ingest token")

    @app.get("/health")
    def health() -> dict:
        return {"status": "UP"}

    @app.post("/reviews", status_code=status.HTTP_202_ACCEPTED, dependencies=[Depends(check_token)])
    def enqueue(req: ReviewRequest) -> dict:
        if not REPO_PATTERN.match(req.repository) or req.repository.startswith("eval/"):
            raise HTTPException(status.HTTP_422_UNPROCESSABLE_CONTENT, "repository 는 owner/name 형식")
        if not SHA_PATTERN.match(req.head_sha):
            raise HTTPException(status.HTTP_422_UNPROCESSABLE_CONTENT, "head_sha 가 커밋 해시가 아님")
        created = state["queue"].enqueue(req.repository, req.pr_number, req.head_sha)
        return {"queued": created, "duplicate": not created,
                "repository": req.repository, "pr_number": req.pr_number}

    return app


app = create_app()
