package io.github.iamheonil.reviewagent.review;

/**
 * 위반 지적 하나.
 *
 * @param ruleId     근거 규칙 ID (검색으로 받은 규칙 중 하나여야 함)
 * @param path       파일 경로
 * @param line       새 파일 기준 줄 번호 (이번 PR에서 바뀐 줄이어야 함)
 * @param message    무엇이 왜 규칙에 어긋나는지
 * @param suggestion 고치는 방법
 */
public record Finding(String ruleId, String path, int line, String message, String suggestion) {
}
