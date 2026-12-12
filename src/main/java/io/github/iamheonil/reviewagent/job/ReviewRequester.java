package io.github.iamheonil.reviewagent.job;

import io.github.iamheonil.reviewagent.scm.ScmClient;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * 웹훅 없이 "이 PR 리뷰해 줘"를 받는 곳(화면의 PR 번호 리뷰, Slack 명령)이 함께 쓴다.
 * PR 의 지금 head 커밋을 받아 큐에 넣고, 같은 커밋이 이미 있으면 그 작업을 다시 돌린다.
 */
@Component
public class ReviewRequester {

    /** @param requeued true 면 같은 커밋의 기존 작업을 다시 돌린 것 */
    public record Requested(long jobId, String headSha, boolean requeued) {
    }

    /** PR 을 GitHub 에서 못 가져왔을 때 (토큰·저장소 이름·네트워크) */
    public static class ScmUnavailable extends RuntimeException {
        public ScmUnavailable(String message, Throwable cause) {
            super(message, cause);
        }
    }

    private final ReviewJobRepository jobs;
    private final ScmClient scm;
    private final JdbcClient jdbc;

    public ReviewRequester(ReviewJobRepository jobs, ScmClient scm, JdbcClient jdbc) {
        this.jobs = jobs;
        this.scm = scm;
        this.jdbc = jdbc;
    }

    public Requested request(String repository, int prNumber) {
        if (repository == null || !repository.trim().matches("[\\w.-]+/[\\w.-]+") || repository.startsWith("eval/") || prNumber <= 0) {
            throw new IllegalArgumentException("저장소(owner/name)와 PR 번호를 확인하세요");
        }
        String repo = repository.trim();
        String sha;
        try {
            sha = scm.headSha(repo, prNumber);
        } catch (RuntimeException e) {
            throw new ScmUnavailable("PR 을 가져오지 못했습니다: " + e.getMessage(), e);
        }
        boolean created = jobs.enqueue(new NewReviewJob(repo, prNumber, sha));
        long id = jdbc.sql("SELECT id FROM review_job WHERE repository = :r AND pr_number = :n AND head_sha = :s")
                .param("r", repo).param("n", prNumber).param("s", sha).query(Long.class).single();
        if (!created) {
            jobs.requeue(id);
        }
        return new Requested(id, sha, !created);
    }
}
