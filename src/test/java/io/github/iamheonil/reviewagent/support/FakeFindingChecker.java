package io.github.iamheonil.reviewagent.support;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

import io.github.iamheonil.reviewagent.diff.FileDiff;
import io.github.iamheonil.reviewagent.review.Finding;
import io.github.iamheonil.reviewagent.review.FindingChecker;
import io.github.iamheonil.reviewagent.rules.Rule;

/** 기본은 모두 인정. rejectRules 에 넣은 규칙은 거절. */
public class FakeFindingChecker implements FindingChecker {

    public final Set<String> rejectRules = new HashSet<>();
    public final List<String> asked = new CopyOnWriteArrayList<>();

    @Override
    public boolean confirm(FileDiff file, Rule rule, Finding finding, String model) {
        asked.add(rule.id() + "@" + finding.line());
        return !rejectRules.contains(rule.id());
    }
}
