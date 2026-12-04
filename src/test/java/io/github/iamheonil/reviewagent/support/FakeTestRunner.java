package io.github.iamheonil.reviewagent.support;

import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

import io.github.iamheonil.reviewagent.testing.TestRunResult;
import io.github.iamheonil.reviewagent.testing.TestRunner;

/** 정해 둔 결과를 순서대로 돌려준다. 결과가 없으면 통과. */
public class FakeTestRunner implements TestRunner {

    public final Deque<List<String>> plannedFailures = new ArrayDeque<>();
    public final List<List<String>> requested = new ArrayList<>();

    @Override
    public synchronized TestRunResult run(Path workspace, List<String> testClasses) {
        requested.add(List.copyOf(testClasses));
        List<String> failures = plannedFailures.isEmpty() ? List.of() : plannedFailures.poll();
        return new TestRunResult(failures.isEmpty(), testClasses, failures, "output", 1200);
    }
}
