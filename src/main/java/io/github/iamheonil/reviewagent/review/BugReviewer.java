package io.github.iamheonil.reviewagent.review;

import java.util.List;

import io.github.iamheonil.reviewagent.diff.FileDiff;

/** 바뀐 코드에서 실제로 잘못 동작하는 곳을 찾는다. 규칙 위반을 보는 {@link StandardsJudge} 와 따로 돈다. */
public interface BugReviewer {

    /** 버그 지적에 붙는 표시. 규칙 ID 자리에 들어간다. */
    String BUG = "BUG";

    /**
     * @param part  {@link CodeView#parts()} 중 이번에 볼 조각
     * @param model 쓸 모델 이름. null 이면 기본 모델
     */
    List<Finding> find(CodeView view, FileDiff part, String model);

    /** 찾은 버그가 정말 일어나는지 다른 질문으로 다시 확인한다. */
    boolean confirm(CodeView view, Finding finding, String model);
}
