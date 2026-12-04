package io.github.iamheonil.reviewagent.job;

public record ReviewJob(long id, String repository, int prNumber, String headSha, int attempts) {
}
