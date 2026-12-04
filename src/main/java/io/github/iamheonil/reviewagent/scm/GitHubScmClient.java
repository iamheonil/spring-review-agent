package io.github.iamheonil.reviewagent.scm;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.Map;

import io.github.iamheonil.reviewagent.ReviewProperties;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;

@Component
public class GitHubScmClient implements ScmClient {

    private final RestClient rest;
    private final ReviewProperties.GitHub github;

    public GitHubScmClient(RestClient.Builder builder, ReviewProperties properties) {
        RestClient.Builder b = builder.clone()
                .baseUrl(properties.github().apiUrl())
                .defaultHeader("X-GitHub-Api-Version", "2022-11-28");
        if (!properties.github().token().isBlank()) {
            b.defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer " + properties.github().token());
        }
        this.rest = b.build();
        this.github = properties.github();
    }

    private static final java.util.regex.Pattern REPOSITORY = java.util.regex.Pattern.compile("[\\w.-]+/[\\w.-]+");

    /** owner/name 형식만 허용해서 경로가 다른 API로 새지 않게 한다. */
    static String repoPath(String repository) {
        if (repository == null || !REPOSITORY.matcher(repository).matches()
                || java.util.Arrays.stream(repository.split("/")).anyMatch(seg -> seg.equals(".") || seg.equals(".."))) {
            throw new IllegalArgumentException("잘못된 저장소 이름: " + repository);
        }
        return "/repos/" + repository;
    }

    @Override
    public String fetchDiff(String repository, int prNumber) {
        return rest.get()
                .uri(repoPath(repository) + "/pulls/{n}", prNumber)
                .header(HttpHeaders.ACCEPT, "application/vnd.github.v3.diff")
                .retrieve()
                .body(String.class);
    }

    @Override
    public String headSha(String repository, int prNumber) {
        JsonNode pr = rest.get()
                .uri(repoPath(repository) + "/pulls/{n}", prNumber)
                .retrieve()
                .body(JsonNode.class);
        String sha = pr == null ? "" : pr.path("head").path("sha").asString();
        if (sha.isBlank()) {
            throw new IllegalStateException("PR 을 찾을 수 없음: " + repository + "#" + prNumber);
        }
        return sha;
    }

    @Override
    public String upsertComment(String repository, int prNumber, String marker, String body) {
        JsonNode comments = rest.get()
                .uri(repoPath(repository) + "/issues/{n}/comments?per_page=100", prNumber)
                .retrieve()
                .body(JsonNode.class);
        if (comments != null) {
            for (JsonNode c : comments) {
                if (c.path("body").asString().contains(marker)) {
                    JsonNode updated = rest.patch()
                            .uri(repoPath(repository) + "/issues/comments/{id}", c.path("id").asLong())
                            .body(Map.of("body", body))
                            .retrieve()
                            .body(JsonNode.class);
                    return updated == null ? "" : updated.path("html_url").asString();
                }
            }
        }
        JsonNode created = rest.post()
                .uri(repoPath(repository) + "/issues/{n}/comments", prNumber)
                .body(Map.of("body", body))
                .retrieve()
                .body(JsonNode.class);
        return created == null ? "" : created.path("html_url").asString();
    }

    @Override
    public void checkout(String repository, String headSha, Path dir) {
        repoPath(repository);
        if (!headSha.matches("[0-9a-fA-F]{7,64}")) {
            throw new IllegalArgumentException("잘못된 커밋: " + headSha);
        }
        try {
            Files.createDirectories(dir);
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
        String auth = github.token().isBlank() ? null : "Authorization: Basic " + Base64.getEncoder()
                .encodeToString(("x-access-token:" + github.token()).getBytes(StandardCharsets.UTF_8));
        GitCommand.run(dir, null, "init", "-q");
        GitCommand.run(dir, auth, "fetch", "-q", "--depth", "1", github.cloneUrl() + "/" + repository + ".git", headSha);
        GitCommand.run(dir, null, "checkout", "-q", "--force", "FETCH_HEAD");
    }

    @Override
    public String pullRequestUrl(String repository, int prNumber) {
        return github.cloneUrl() + "/" + repository + "/pull/" + prNumber;
    }
}
