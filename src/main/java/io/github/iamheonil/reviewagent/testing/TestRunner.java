package io.github.iamheonil.reviewagent.testing;

import java.nio.file.Path;
import java.util.List;

public interface TestRunner {

    TestRunResult run(Path workspace, List<String> testClasses);
}
