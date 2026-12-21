"""Spring 도구 API 로 나가는 요청 모양(주소·회차 파라미터·토큰 헤더)을 확인한다."""
import httpx
import pytest

from review_agent.tools import SpringTools, Superseded, ToolError


def make(handler):
    return SpringTools("http://spring:8080/", "tok", 5, transport=httpx.MockTransport(handler))


def test_주소와_파라미터와_토큰():
    seen = []

    def handler(req: httpx.Request):
        seen.append((req.method, req.url.path, dict(req.url.params), req.headers.get("X-Agent-Token")))
        return httpx.Response(200, json={"ok": True})

    tools = make(handler)
    tools.diff(7)
    tools.failure_analysis(7, 2)
    tools.publish(7, 2)
    assert seen == [
        ("POST", "/internal/tools/jobs/7/diff", {}, "tok"),
        ("POST", "/internal/tools/jobs/7/failure-analysis", {"attempt": "2"}, "tok"),
        ("POST", "/internal/tools/jobs/7/publish", {"failureAttempt": "2"}, "tok"),
    ]


def test_오류면_ToolError():
    tools = make(lambda req: httpx.Response(409, json={"error": "테스트가 실패하지 않아"}))
    with pytest.raises(ToolError, match="409"):
        tools.failure_analysis(7, 1)


def test_새_커밋으로_대체됐으면_Superseded():
    tools = make(lambda req: httpx.Response(409, json={"error": "새 커밋으로 대체됨: abc1234 → def5678", "superseded": True}))
    with pytest.raises(Superseded, match="def5678"):
        tools.diff(7)
