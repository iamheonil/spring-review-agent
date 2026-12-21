"""Spring 서버의 도구 API(/internal/tools) 를 부르는 클라이언트.

LangGraph 는 "어떤 단계를 어떤 순서로, 실패하면 어디로 되돌아갈지"만 정하고,
자바 코드를 뜯어보는 일(Diff, JavaParser 영향도, pgvector 규칙 검색, LLM 판정, Gradle 테스트)은 Spring 이 한다.
Spring 은 단계 결과를 DB 에 저장하므로 같은 단계를 다시 불러도 LLM 을 다시 부르지 않는다.
"""
from typing import Any, Protocol

import httpx


class Tools(Protocol):
    def diff(self, job_id: int) -> dict[str, Any]: ...
    def impact(self, job_id: int) -> dict[str, Any]: ...
    def rules(self, job_id: int) -> dict[str, Any]: ...
    def judge(self, job_id: int) -> dict[str, Any]: ...
    def verify(self, job_id: int) -> dict[str, Any]: ...
    def tests(self, job_id: int) -> dict[str, Any]: ...
    def failure_analysis(self, job_id: int, attempt: int) -> dict[str, Any]: ...
    def publish(self, job_id: int, failure_attempt: int) -> dict[str, Any]: ...


class ToolError(RuntimeError):
    pass


class Superseded(ToolError):
    """리뷰하는 사이 PR 에 새 커밋이 올라왔다. 실패가 아니라 이 작업은 여기서 그만둔다 (새 커밋은 따로 리뷰됨)."""


class SpringTools:
    def __init__(self, base_url: str, token: str, timeout: float, transport: httpx.BaseTransport | None = None):
        self.client = httpx.Client(
            base_url=base_url.rstrip("/") + "/internal/tools/jobs",
            headers={"X-Agent-Token": token},
            timeout=httpx.Timeout(timeout, connect=10),
            transport=transport,
        )

    def _post(self, job_id: int, step: str, **params: Any) -> dict[str, Any]:
        res = self.client.post(f"/{job_id}/{step}", params=params or None)
        if res.status_code == 409 and _is_superseded(res):
            raise Superseded(res.json().get("error", "새 커밋으로 대체됨"))
        if res.status_code >= 400:
            raise ToolError(f"{step} 실패 ({res.status_code}): {res.text[:500]}")
        return res.json()

    def diff(self, job_id: int) -> dict[str, Any]:
        return self._post(job_id, "diff")

    def impact(self, job_id: int) -> dict[str, Any]:
        return self._post(job_id, "impact")

    def rules(self, job_id: int) -> dict[str, Any]:
        return self._post(job_id, "rules")

    def judge(self, job_id: int) -> dict[str, Any]:
        return self._post(job_id, "judge")

    def verify(self, job_id: int) -> dict[str, Any]:
        return self._post(job_id, "verify")

    def tests(self, job_id: int) -> dict[str, Any]:
        return self._post(job_id, "tests")

    def failure_analysis(self, job_id: int, attempt: int) -> dict[str, Any]:
        return self._post(job_id, "failure-analysis", attempt=attempt)

    def publish(self, job_id: int, failure_attempt: int) -> dict[str, Any]:
        return self._post(job_id, "publish", failureAttempt=failure_attempt)


def _is_superseded(res: httpx.Response) -> bool:
    try:
        return bool(res.json().get("superseded"))
    except ValueError:
        return False
