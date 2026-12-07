"""Spring 없이 가짜 도구로 그래프의 갈림길과 되돌아가는 루프를 확인한다."""
from review_agent.graph import MAX_FAILURE_ATTEMPTS, build_graph, run_review


class FakeTools:
    def __init__(self, files=1, test_status="PASSED", found_at=None):
        self.files = files
        self.test_status = test_status
        self.found_at = found_at        # 몇 번째 분석에서 원인 줄을 찾나 (None 이면 끝까지 못 찾음)
        self.calls: list[str] = []
        self.published_with = None

    def diff(self, job_id):
        self.calls.append("diff")
        return {"files": [{"path": f"A{i}.java", "layer": "service", "addedLines": 3} for i in range(self.files)],
                "skipped": []}

    def impact(self, job_id):
        self.calls.append("impact")
        return {"paths": ["POST /orders → OrderController#create"], "error": None}

    def rules(self, job_id):
        self.calls.append("rules")
        return {"byPath": {"A0.java": ["SEC-001"]}}

    def judge(self, job_id):
        self.calls.append("judge")
        return {"findings": 1, "failedFiles": [], "routes": {"A0.java": "HEAVY"}}

    def verify(self, job_id):
        self.calls.append("verify")
        return {"kept": 1, "dropped": 0}

    def tests(self, job_id):
        self.calls.append("tests")
        return {"status": self.test_status, "failures": ["T#t(): boom"] if self.test_status == "FAILED" else []}

    def failure_analysis(self, job_id, attempt):
        self.calls.append(f"failure_analysis:{attempt}")
        found = self.found_at is not None and attempt >= self.found_at
        return {"attempt": attempt, "summary": "원인" if found else "모르겠음",
                "suspects": [{"path": "A0.java", "line": 3, "reason": "x"}] if found else []}

    def publish(self, job_id, failure_attempt):
        self.calls.append("publish")
        self.published_with = failure_attempt
        return {"commentUrl": "https://example/pr/1#c", "findings": 1}


def test_테스트가_통과하면_원인_분석_없이_올린다():
    tools = FakeTools(test_status="PASSED")
    state = run_review(build_graph(tools), 1)
    assert state["trail"] == ["fetch_diff", "impact", "retrieve_rules", "judge", "verify", "run_tests", "publish"]
    assert tools.published_with == 0
    assert state["routes"] == {"A0.java": "HEAVY"}


def test_점검할_파일이_없으면_바로_올린다():
    tools = FakeTools(files=0)
    state = run_review(build_graph(tools), 1)
    assert state["trail"] == ["fetch_diff", "publish"]


def test_첫_분석에서_원인을_찾으면_되돌아가지_않는다():
    tools = FakeTools(test_status="FAILED", found_at=1)
    state = run_review(build_graph(tools), 1)
    assert state["trail"][-2:] == ["analyze_failure", "publish"]
    assert "reread_diff" not in state["trail"]
    assert tools.published_with == 1


def test_원인을_못_찾으면_Diff_를_다시_보고_다시_분석한다():
    tools = FakeTools(test_status="FAILED", found_at=2)
    state = run_review(build_graph(tools), 1)
    assert state["trail"][-4:] == ["analyze_failure", "reread_diff", "analyze_failure", "publish"]
    assert tools.calls.count("judge") == 1, "판정은 다시 하지 않는다"
    assert state["suspects"][0]["line"] == 3
    assert tools.published_with == 2


def test_끝까지_못_찾으면_정해진_횟수만_돌고_올린다():
    tools = FakeTools(test_status="FAILED", found_at=None)
    state = run_review(build_graph(tools), 1)
    assert [c for c in tools.calls if c.startswith("failure_analysis")] == [
        f"failure_analysis:{i}" for i in range(1, MAX_FAILURE_ATTEMPTS + 1)]
    assert state["trail"].count("reread_diff") == MAX_FAILURE_ATTEMPTS - 1
    assert tools.published_with == MAX_FAILURE_ATTEMPTS


def test_불안정한_테스트는_원인_분석을_하지_않는다():
    tools = FakeTools(test_status="FLAKY")
    state = run_review(build_graph(tools), 1)
    assert "analyze_failure" not in state["trail"]
