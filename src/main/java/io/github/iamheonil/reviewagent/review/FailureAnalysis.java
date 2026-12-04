package io.github.iamheonil.reviewagent.review;

import java.util.List;

/**
 * 테스트 실패 원인 분석.
 *
 * @param summary  원인 요약
 * @param suspects 원인으로 의심되는 바뀐 줄 (근거 검증을 통과한 것만)
 */
public record FailureAnalysis(String summary, List<Suspect> suspects) {

    public record Suspect(String path, int line, String reason) {
    }
}
