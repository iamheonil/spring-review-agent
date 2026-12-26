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
 * @param workspaceDir  영향도 분석·테스트 실행용으로 PR 코드를 받아 둘 폴더
 * @param bugs         규칙 점검과 별도로 버그도 찾을지
 * @param recheck       단서(정규식)가 없는 규칙의 지적을 LLM 으로 한 번 더 확인할지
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
        @DefaultValue("review-workspaces") String workspaceDir,
        @DefaultValue("true") boolean recheck,
        @DefaultValue("false") boolean bugs,
        @DefaultValue GitHub github,
        @DefaultValue Tests tests,
        @DefaultValue Models models,
        @DefaultValue Slack slack,
        @DefaultValue Agent agent) {

    public String rulesetFor(String repository) {
        return repositories.getOrDefault(repository, defaultRuleset);
    }

    /**
     * @param apiUrl        GitHub API 주소 (GitHub Enterprise면 바꿔서 사용)
     * @param token         PR 조회·코멘트에 쓰는 토큰
     * @param webhookSecret 웹훅 서명 검증용 비밀값
     * @param cloneUrl      git clone 주소의 앞부분 (GitHub Enterprise 면 https://&lt;호스트&gt;)
     */
    public record GitHub(
            @DefaultValue("https://api.github.com") String apiUrl,
            @DefaultValue("") String token,
            @DefaultValue("") String webhookSecret,
            @DefaultValue("https://github.com") String cloneUrl) {
    }

    /**
     * 관련 테스트 실행. PR 코드를 실행하는 일이라 기본은 꺼 둔다.
     *
     * @param mode        off: 실행 안 함, process: 이 서버에서 바로 실행(믿을 수 있는 저장소만), docker: 일회용 컨테이너에서 실행
     * @param timeout     테스트 한 번의 제한 시간
     * @param maxReruns   실패한 테스트를 다시 돌리는 최대 횟수. 다시 돌려서 통과하면 불안정(flaky) 테스트로 표시
     * @param dockerImage docker 모드에서 쓸 이미지
     */
    public record Tests(
            @DefaultValue("off") String mode,
            @DefaultValue("10m") Duration timeout,
            @DefaultValue("2") int maxReruns,
            @DefaultValue("eclipse-temurin:21-jdk") String dockerImage) {

        public boolean enabled() {
            return !"off".equalsIgnoreCase(mode);
        }
    }

    /**
     * 모델 라우팅. 둘 다 비어 있으면 기본 모델 하나만 쓴다.
     *
     * @param light           작은 변경에 쓰는 가벼운 모델 (예: qwen2.5-coder:3b)
     * @param heavy           큰 변경·서비스/SQL 변경·실패 원인 분석에 쓰는 고성능 모델 (예: qwen2.5-coder:14b)
     * @param lightMaxLines   이 줄 수 이하로 바뀐 파일만 가벼운 모델로 본다
     */
    public record Models(
            @DefaultValue("") String light,
            @DefaultValue("") String heavy,
            @DefaultValue("40") int lightMaxLines) {
    }

    /**
     * @param webhookUrl          Slack Incoming Webhook 주소. 비어 있으면 알림을 보내지 않는다.
     * @param signingSecret       Slack 앱의 Signing Secret. 비어 있으면 Slack 명령(/review)을 받지 않는다.
     * @param allowedRepositories Slack 에서 리뷰를 걸 수 있는 저장소(쉼표로 구분). 비우면 토큰으로 볼 수 있는 저장소 전부
     */
    public record Slack(@DefaultValue("") String webhookUrl, @DefaultValue("") String signingSecret,
                        @DefaultValue("") String allowedRepositories) {
    }

    /**
     * LangGraph 워커(agent/)가 Spring 을 도구로 부를 때 쓰는 비밀값.
     *
     * @param token /internal/tools 호출 헤더 X-Agent-Token 과 같아야 한다. 비어 있으면 도구 API 를 끈다
     */
    public record Agent(@DefaultValue("") String token) {
    }
}
