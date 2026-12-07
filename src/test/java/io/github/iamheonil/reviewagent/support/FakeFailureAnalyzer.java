package io.github.iamheonil.reviewagent.support;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import io.github.iamheonil.reviewagent.diff.FileDiff;
import io.github.iamheonil.reviewagent.impact.ImpactResult;
import io.github.iamheonil.reviewagent.review.FailureAnalysis;
import io.github.iamheonil.reviewagent.review.FailureAnalyzer;
import io.github.iamheonil.reviewagent.testing.TestRunResult;

public class FakeFailureAnalyzer implements FailureAnalyzer {

    public final AtomicInteger calls = new AtomicInteger();
    public volatile String lastModel;
    /** true 면 더 넓은 코드를 받기 전까지는 원인을 못 찾은 척한다 (되돌아가는 루프 확인용) */
    public volatile boolean needsWiderContext;
    public final List<String> widerContexts = new java.util.concurrent.CopyOnWriteArrayList<>();

    @Override
    public FailureAnalysis analyze(List<FileDiff> files, ImpactResult impact, TestRunResult failedRun, String model,
                                   String widerContext) {
        widerContexts.add(widerContext == null ? "" : widerContext);
        if (needsWiderContext && widerContext == null) {
            calls.incrementAndGet();
            return new FailureAnalysis("바뀐 줄만으로는 원인을 모르겠음", List.of());
        }
        return analyze(files, impact, failedRun, model);
    }

    @Override
    public FailureAnalysis analyze(List<FileDiff> files, ImpactResult impact, TestRunResult failedRun, String model) {
        calls.incrementAndGet();
        lastModel = model;
        FileDiff first = files.getFirst();
        int line = first.addedLineNumbers().stream().sorted().findFirst().orElse(1);
        return new FailureAnalysis("할인율 계산이 바뀌어 기대 금액과 다름",
                List.of(new FailureAnalysis.Suspect(first.path(), line, "할인 비율 변경")));
    }
}
