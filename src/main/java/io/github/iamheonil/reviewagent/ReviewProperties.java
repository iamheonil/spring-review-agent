package io.github.iamheonil.reviewagent;

import java.time.Duration;
import java.util.Map;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 리뷰 에이전트 설정.
 *
 * @param rulesetsDir   규칙 세트 폴더들이 들어 있는 상위 폴더
 * @param defaultRuleset 저장소별 지정이 없을 때 쓰는 규칙 세트
 * @param repositories  저장소(owner/name) → 규칙 세트 이름
 * @param topK          변경 파일 하나당 찾아올 규칙 수
 * @param maxAttempts   작업 하나를 다시 시도하는 최대 횟수
 * @param pollInterval  큐를 확인하는 간격
 * @param maxFiles      PR 하나에서 점검할 최대 파일 수 (나머지는 리포트에 "건너뜀"으로 표시)
 */
@ConfigurationProperties(prefix = "review")
public record ReviewProperties(
        @DefaultValue("rulesets") String rulesetsDir,
        @DefaultValue("spring-common") String defaultRuleset,
        @DefaultValue Map<String, String> repositories,
        @DefaultValue("6") int topK,
        @DefaultValue("3") int maxAttempts,
        @DefaultValue("5s") Duration pollInterval,
        @DefaultValue("30") int maxFiles,
        @DefaultValue GitHub github) {

    public String rulesetFor(String repository) {
        return repositories.getOrDefault(repository, defaultRuleset);
    }

    /**
     * @param apiUrl        GitHub API 주소 (GitHub Enterprise면 바꿔서 사용)
     * @param token         PR 조회·코멘트에 쓰는 토큰
     * @param webhookSecret 웹훅 서명 검증용 비밀값
     */
    public record GitHub(
            @DefaultValue("https://api.github.com") String apiUrl,
            @DefaultValue("") String token,
            @DefaultValue("") String webhookSecret) {
    }
}
