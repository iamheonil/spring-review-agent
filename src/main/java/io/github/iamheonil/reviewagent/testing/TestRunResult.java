package io.github.iamheonil.reviewagent.testing;

import java.util.List;

/**
 * @param failures  실패한 테스트 ("클래스#메서드: 메시지")
 * @param outputTail 실행 출력의 마지막 부분 (원인 분석용)
 */
public record TestRunResult(boolean passed, List<String> testClasses, List<String> failures, String outputTail,
                            long durationMs) {

    public List<String> failedClasses() {
        return failures.stream().map(f -> f.substring(0, f.indexOf('#') > 0 ? f.indexOf('#') : f.length())).distinct().toList();
    }
}
