package io.github.iamheonil.reviewagent.diff;

/**
 * 새 파일 기준 한 줄.
 *
 * @param lineNumber 새 파일에서의 줄 번호
 * @param added      이번 PR에서 추가·수정된 줄이면 true, 앞뒤 문맥 줄이면 false
 */
public record DiffLine(int lineNumber, boolean added, String content) {
}
