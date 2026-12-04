package io.github.iamheonil.reviewagent.support;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import io.github.iamheonil.reviewagent.diff.DiffLine;
import io.github.iamheonil.reviewagent.diff.FileDiff;
import io.github.iamheonil.reviewagent.review.Finding;
import io.github.iamheonil.reviewagent.review.StandardsJudge;
import io.github.iamheonil.reviewagent.rules.Rule;

/** LLM 대신 쓰는 판정기. 정해진 패턴을 찾고, 근거 검증이 걸러 내는지 보려고 지어낸 규칙도 하나 섞는다. */
public class FakeJudge implements StandardsJudge {

    public final AtomicInteger calls = new AtomicInteger();
    public final List<String> models = java.util.Collections.synchronizedList(new ArrayList<>());

    @Override
    public List<Finding> judge(FileDiff file, List<Rule> candidateRules, String model) {
        calls.incrementAndGet();
        models.add(String.valueOf(model));
        List<String> ids = candidateRules.stream().map(Rule::id).toList();
        List<Finding> findings = new ArrayList<>();
        for (DiffLine line : file.lines()) {
            if (!line.added()) {
                continue;
            }
            if (line.content().contains("Mapper.") && ids.contains("CTRL-001")) {
                findings.add(new Finding("CTRL-001", file.path(), line.lineNumber(), "컨트롤러에서 Mapper 직접 호출", "서비스로 옮기기"));
            }
            if (line.content().contains("System.out") && ids.contains("ERR-002")) {
                findings.add(new Finding("ERR-002", file.path(), line.lineNumber(), "System.out 사용", "로거 사용"));
            }
        }
        findings.add(new Finding("FAKE-999", file.path(), 1, "지어낸 규칙", "-"));
        return findings;
    }
}
