package io.github.iamheonil.reviewagent.scm;

import java.nio.file.Path;

/** 코드 저장소 연동. GitHub(Enterprise 포함) 외에 사내 Gitea 등을 붙일 수 있게 인터페이스로 뺐다. */
public interface ScmClient {

    /**
     * PR 의 바뀐 내용을 headSha 커밋 기준으로 받는다.
     * PR 번호만으로 받으면 "지금" 상태가 와서, 그사이 새 커밋이 올라오면 받아 둔 코드(checkout)와 줄 번호가 어긋난다.
     */
    String fetchDiff(String repository, int prNumber, String headSha);

    /** 같은 표식이 있는 이전 코멘트가 있으면 고치고, 없으면 새로 단다. 코멘트 주소를 돌려준다. */
    String upsertComment(String repository, int prNumber, String marker, String body);

    /** PR 의 head 커밋을 dir 에 받아 둔다. (영향도 분석, 테스트 실행용) */
    void checkout(String repository, String headSha, Path dir);

    /** PR 의 지금 head 커밋. 화면에서 PR 번호로 직접 리뷰를 걸 때 쓴다. */
    default String headSha(String repository, int prNumber) {
        throw new UnsupportedOperationException("이 저장소 연동은 PR 조회를 지원하지 않습니다");
    }

    /**
     * PR 의 지금 head 커밋. 리뷰하는 사이 새 커밋이 올라왔는지 볼 때 쓴다.
     * 비어 있으면 확인하지 않는다 (측정용 로컬 저장소처럼 커밋이 안 바뀌는 곳).
     */
    default java.util.Optional<String> latestHeadSha(String repository, int prNumber) {
        return java.util.Optional.empty();
    }

    /** 리포트에 넣을 PR 주소. */
    String pullRequestUrl(String repository, int prNumber);
}
