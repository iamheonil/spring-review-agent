package io.github.iamheonil.reviewagent.scm;

/** 코드 저장소 연동. GitHub(Enterprise 포함) 외에 사내 Gitea 등을 붙일 수 있게 인터페이스로 뺐다. */
public interface ScmClient {

    String fetchDiff(String repository, int prNumber);

    /** 같은 표식이 있는 이전 코멘트가 있으면 고치고, 없으면 새로 단다. 코멘트 주소를 돌려준다. */
    String upsertComment(String repository, int prNumber, String marker, String body);
}
