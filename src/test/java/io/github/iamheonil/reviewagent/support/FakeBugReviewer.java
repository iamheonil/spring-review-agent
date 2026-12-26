package io.github.iamheonil.reviewagent.support;

import java.util.List;

import io.github.iamheonil.reviewagent.diff.FileDiff;
import io.github.iamheonil.reviewagent.review.BugReviewer;
import io.github.iamheonil.reviewagent.review.CodeView;
import io.github.iamheonil.reviewagent.review.Finding;

/** 바뀐 줄 중 "BUG:" 가 든 줄을 버그로 짚는다. "BUG:아님" 은 다시 확인할 때 거절한다. */
public class FakeBugReviewer implements BugReviewer {

    @Override
    public List<Finding> find(CodeView view, FileDiff part, String model) {
        return part.lines().stream()
                .filter(l -> l.added() && l.content().contains("BUG:"))
                .map(l -> new Finding(BUG, view.file().path(), l.lineNumber(), l.content().trim(), "고치기"))
                .toList();
    }

    @Override
    public boolean confirm(CodeView view, Finding finding, String model) {
        if (finding.message().contains("BUG:재확인 실패")) {
            throw new IllegalStateException("빈 답");
        }
        return !finding.message().contains("BUG:아님");
    }
}
