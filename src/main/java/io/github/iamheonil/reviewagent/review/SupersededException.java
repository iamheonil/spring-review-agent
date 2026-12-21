package io.github.iamheonil.reviewagent.review;

/**
 * 리뷰하는 사이 PR 에 새 커밋이 올라왔다. 옛 커밋의 결과로 코멘트를 덮어쓰지 않게 이 작업은 여기서 멈추고,
 * 새 커밋은 웹훅으로 따로 들어온 작업이 리뷰한다.
 */
public class SupersededException extends RuntimeException {

    public SupersededException(String jobSha, String latestSha) {
        super("새 커밋으로 대체됨: " + shortSha(jobSha) + " → " + shortSha(latestSha));
    }

    private static String shortSha(String sha) {
        return sha == null ? "?" : sha.substring(0, Math.min(7, sha.length()));
    }
}
