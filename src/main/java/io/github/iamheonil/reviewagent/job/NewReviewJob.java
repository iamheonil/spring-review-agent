package io.github.iamheonil.reviewagent.job;

public record NewReviewJob(String repository, int prNumber, String headSha) {
}
