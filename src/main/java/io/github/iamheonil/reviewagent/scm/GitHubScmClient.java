package io.github.iamheonil.reviewagent.scm;

import java.util.Map;

import io.github.iamheonil.reviewagent.ReviewProperties;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;

@Component
public class GitHubScmClient implements ScmClient {

    private final RestClient rest;

    public GitHubScmClient(RestClient.Builder builder, ReviewProperties properties) {
        RestClient.Builder b = builder.clone()
                .baseUrl(properties.github().apiUrl())
                .defaultHeader("X-GitHub-Api-Version", "2022-11-28");
        if (!properties.github().token().isBlank()) {
            b.defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer " + properties.github().token());
        }
        this.rest = b.build();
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
}
