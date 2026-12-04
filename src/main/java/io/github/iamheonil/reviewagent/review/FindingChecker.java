package io.github.iamheonil.reviewagent.review;

import io.github.iamheonil.reviewagent.diff.FileDiff;
import io.github.iamheonil.reviewagent.rules.Rule;

/**
 * 지적 하나를 다시 확인한다. 정규식 단서로 거를 수 없는 규칙(계층 책임처럼 의미를 봐야 하는 규칙)에 쓴다.
 */
public interface FindingChecker {

    /** @return 정말 위반이면 true */
    boolean confirm(FileDiff file, Rule rule, Finding finding, String model);
}
