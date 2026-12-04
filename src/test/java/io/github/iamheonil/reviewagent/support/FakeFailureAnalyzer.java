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
