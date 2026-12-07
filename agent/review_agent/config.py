"""환경 변수 설정. docker compose 의 agent-api / agent-worker 가 같은 값을 쓴다."""
import os
from dataclasses import dataclass


@dataclass(frozen=True)
class Settings:
    database_url: str
    spring_url: str
    agent_token: str
    ingest_token: str
    poll_seconds: float
    max_attempts: int
    tool_timeout_seconds: float

    @staticmethod
    def from_env() -> "Settings":
        return Settings(
            database_url=os.getenv("DATABASE_URL", "postgresql://review:review@localhost:5433/review"),
            spring_url=os.getenv("SPRING_URL", "http://localhost:8080"),
            agent_token=os.getenv("AGENT_TOKEN", ""),
            ingest_token=os.getenv("INGEST_TOKEN", ""),
            poll_seconds=float(os.getenv("POLL_SECONDS", "5")),
            max_attempts=int(os.getenv("MAX_ATTEMPTS", "3")),
            # 관련 테스트 실행은 10분까지 걸릴 수 있다 (Spring review.tests.timeout)
            tool_timeout_seconds=float(os.getenv("TOOL_TIMEOUT_SECONDS", "900")),
        )
