package io.github.iamheonil.reviewagent.review;

import java.util.List;

import io.github.iamheonil.reviewagent.diff.FileDiff;
import io.github.iamheonil.reviewagent.rules.Rule;

/** 바뀐 코드가 후보 규칙을 어겼는지 판정한다. */
public interface StandardsJudge {

    List<Finding> judge(FileDiff file, List<Rule> candidateRules);
}
