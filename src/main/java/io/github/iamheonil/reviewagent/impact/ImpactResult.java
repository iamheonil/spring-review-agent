package io.github.iamheonil.reviewagent.impact;

import java.util.List;
import java.util.Set;

/**
 * @param changedMethods 이번 PR에서 바뀐 메서드 (Mapper XML 문장 포함)
 * @param paths          바뀐 메서드에서 HTTP 진입점까지 거슬러 올라간 호출 경로 (예: "POST /orders → OrderController#create → ...")
 * @param affectedTypes  영향을 받는 클래스 이름들. 관련 테스트를 고르는 데 쓴다.
 */
public record ImpactResult(List<String> changedMethods, List<String> paths, Set<String> affectedTypes) {

    public static ImpactResult empty() {
        return new ImpactResult(List.of(), List.of(), Set.of());
    }
}
