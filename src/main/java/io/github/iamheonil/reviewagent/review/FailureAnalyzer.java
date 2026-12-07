package io.github.iamheonil.reviewagent.review;

import java.util.List;

import io.github.iamheonil.reviewagent.diff.FileDiff;
import io.github.iamheonil.reviewagent.impact.ImpactResult;
import io.github.iamheonil.reviewagent.testing.TestRunResult;

/** 테스트가 실패하면 실패 내용을 붙여 Diff 를 다시 분석해 원인을 찾는다. */
public interface FailureAnalyzer {

    FailureAnalysis analyze(List<FileDiff> files, ImpactResult impact, TestRunResult failedRun, String model);

    /**
     * 범위를 넓혀 다시 분석할 때 쓴다.
     *
     * @param widerContext 바뀐 파일 전체·실패한 테스트 코드 등 더 넓은 코드. null 이면 처음 분석과 같다
     */
    default FailureAnalysis analyze(List<FileDiff> files, ImpactResult impact, TestRunResult failedRun, String model,
                                    String widerContext) {
        return analyze(files, impact, failedRun, model);
    }
}
