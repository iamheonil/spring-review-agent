package io.github.iamheonil.reviewagent.review;

import java.util.List;

import io.github.iamheonil.reviewagent.diff.FileDiff;
import io.github.iamheonil.reviewagent.impact.ImpactResult;
import io.github.iamheonil.reviewagent.testing.TestRunResult;

/** 테스트가 실패하면 실패 내용을 붙여 Diff 를 다시 분석해 원인을 찾는다. */
public interface FailureAnalyzer {

    FailureAnalysis analyze(List<FileDiff> files, ImpactResult impact, TestRunResult failedRun, String model);
}
