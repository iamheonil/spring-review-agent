"""리뷰 흐름을 LangGraph 상태 그래프로 그린다.

    fetch_diff ─(점검할 파일 없음)──────────────────────────────────────▶ publish
        │
        ▼
    impact → retrieve_rules → judge(모델 라우팅) → verify → run_tests ─(통과·불안정·꺼짐)─▶ publish
                                                               │
                                                            (실패)
                                                               ▼
                       ┌──────────────▶ analyze_failure ─(원인 줄 찾음 / 횟수 다 씀)─▶ publish → END
                       │                      │
                       └── reread_diff ◀──(못 찾음)
                          (Diff 를 더 넓게 다시 보기: 바뀐 부분 → 파일 전체 → + 실패한 테스트 코드)

- 상자(노드)는 할 일, 화살표(엣지)는 다음 할 일, 갈림길(conditional edge)은 결과를 보고 길을 고르는 곳.
- state 는 모든 노드가 같이 보는 메모장이다. 노드는 바꿀 칸만 돌려준다.
- 각 노드는 Spring 도구 API 를 부른다. 무거운 일은 Spring 이, 길 고르기는 여기서 한다.
"""
import logging
import operator
from typing import Annotated, Any, Optional, TypedDict

from langgraph.graph import END, START, StateGraph

from .tools import Tools

log = logging.getLogger(__name__)

# Spring 의 ReviewPipeline.MAX_FAILURE_ATTEMPTS 와 같다 (1: 바뀐 부분, 2: 파일 전체, 3: + 실패한 테스트)
MAX_FAILURE_ATTEMPTS = 3


class ReviewState(TypedDict, total=False):
    job_id: int
    files: list[dict[str, Any]]
    skipped: list[str]
    impact_paths: list[str]
    impact_error: Optional[str]
    rules_by_path: dict[str, list[str]]
    routes: dict[str, str]          # 파일 → 판정에 쓴 모델 등급 (LIGHT / HEAVY / DEFAULT)
    kept: int                       # 근거 확인을 통과한 지적 수
    dropped: int                    # 근거가 없어 뺀 지적 수
    test_status: str                # SKIPPED, NO_TESTS, PASSED, FLAKY, FAILED, ERROR
    failures: list[str]
    failure_attempt: int            # 몇 번째 원인 분석까지 했나 (0 이면 안 함)
    suspects: list[dict[str, Any]]  # 원인으로 짚은 바뀐 줄 (Spring 이 바뀐 줄인지 확인한 것만)
    failure_summary: str
    comment_url: str
    trail: Annotated[list[str], operator.add]   # 지나온 노드 (로그·테스트용). 덧붙이기만 한다


def build_graph(tools: Tools):
    """tools 를 바꿔 끼우면 Spring 없이도 그래프를 돌려 볼 수 있다 (tests/test_graph.py)."""

    def fetch_diff(s: ReviewState) -> dict:
        r = tools.diff(s["job_id"])
        return {"files": r["files"], "skipped": r.get("skipped", []), "trail": ["fetch_diff"]}

    def impact(s: ReviewState) -> dict:
        r = tools.impact(s["job_id"])
        return {"impact_paths": r.get("paths", []), "impact_error": r.get("error"), "trail": ["impact"]}

    def retrieve_rules(s: ReviewState) -> dict:
        r = tools.rules(s["job_id"])
        return {"rules_by_path": r.get("byPath", {}), "trail": ["retrieve_rules"]}

    def judge(s: ReviewState) -> dict:
        r = tools.judge(s["job_id"])
        log.info("작업 %s 모델 라우팅: %s", s["job_id"], r.get("routes"))
        return {"routes": r.get("routes", {}), "trail": ["judge"]}

    def verify(s: ReviewState) -> dict:
        r = tools.verify(s["job_id"])
        return {"kept": r["kept"], "dropped": r["dropped"], "trail": ["verify"]}

    def run_tests(s: ReviewState) -> dict:
        r = tools.tests(s["job_id"])
        return {"test_status": r["status"], "failures": r.get("failures", []), "trail": ["run_tests"]}

    def analyze_failure(s: ReviewState) -> dict:
        attempt = s.get("failure_attempt", 0) + 1
        r = tools.failure_analysis(s["job_id"], attempt)
        log.info("작업 %s 원인 분석 %s번째: 의심 줄 %s개", s["job_id"], attempt, len(r.get("suspects", [])))
        return {"failure_attempt": attempt, "suspects": r.get("suspects", []),
                "failure_summary": r.get("summary", ""), "trail": ["analyze_failure"]}

    def reread_diff(s: ReviewState) -> dict:
        # 실제로 더 넓은 코드를 모으는 일은 다음 analyze_failure 에서 Spring 이 회차(attempt)를 보고 한다.
        # 이 노드는 그림의 "실패 → Diff 분석으로 되돌아가기" 화살표를 그래프에 드러내는 자리다.
        log.info("작업 %s 원인 줄을 못 찾아 Diff 를 더 넓게 다시 봄 (%s → %s번째)",
                 s["job_id"], s["failure_attempt"], s["failure_attempt"] + 1)
        return {"trail": ["reread_diff"]}

    def publish(s: ReviewState) -> dict:
        attempt = s.get("failure_attempt", 0) if s.get("test_status") == "FAILED" else 0
        r = tools.publish(s["job_id"], attempt)
        return {"comment_url": r.get("commentUrl", ""), "trail": ["publish"]}

    # 갈림길: 결과를 보고 다음 노드 이름을 돌려준다
    def after_diff(s: ReviewState) -> str:
        return "impact" if s.get("files") else "publish"

    def after_tests(s: ReviewState) -> str:
        return "analyze_failure" if s.get("test_status") == "FAILED" else "publish"

    def after_analysis(s: ReviewState) -> str:
        if s.get("suspects"):
            return "publish"
        if s["failure_attempt"] < MAX_FAILURE_ATTEMPTS:
            return "reread_diff"
        return "publish"   # 끝까지 못 찾으면 "모르겠다"는 분석 그대로 올리고 사람이 본다

    g = StateGraph(ReviewState)
    for name, fn in [("fetch_diff", fetch_diff), ("impact", impact), ("retrieve_rules", retrieve_rules),
                     ("judge", judge), ("verify", verify), ("run_tests", run_tests),
                     ("analyze_failure", analyze_failure), ("reread_diff", reread_diff), ("publish", publish)]:
        g.add_node(name, fn)

    g.add_edge(START, "fetch_diff")
    g.add_conditional_edges("fetch_diff", after_diff, ["impact", "publish"])
    g.add_edge("impact", "retrieve_rules")
    g.add_edge("retrieve_rules", "judge")
    g.add_edge("judge", "verify")
    g.add_edge("verify", "run_tests")
    g.add_conditional_edges("run_tests", after_tests, ["analyze_failure", "publish"])
    g.add_conditional_edges("analyze_failure", after_analysis, ["reread_diff", "publish"])
    g.add_edge("reread_diff", "analyze_failure")
    g.add_edge("publish", END)
    return g.compile()


def run_review(graph, job_id: int) -> ReviewState:
    # 루프가 있어 recursion_limit 로 무한 반복을 한 번 더 막는다 (정상이면 최대 13단계)
    return graph.invoke({"job_id": job_id, "failure_attempt": 0, "trail": []}, config={"recursion_limit": 25})
