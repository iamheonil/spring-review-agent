package io.github.iamheonil.reviewagent.scm;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.Map;

import io.github.iamheonil.reviewagent.ReviewProperties;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.HttpClientErrorException;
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

    /**
     * headSha 커밋 기준의 PR 변경을 받는다. PR 화면의 "Files changed" 와 같은 범위(base 와 갈라진 지점 → headSha)다.
     * GitHub 은 diff 가 너무 크면(2만 줄 등) diff 형식을 406 으로 거절해서, 그때는 파일별 patch 를 받아 이어 붙인다.
     */
    @Override
    public String fetchDiff(String repository, int prNumber, String headSha) {
        requireSha(headSha);
        String baseSha = pullRequest(repository, prNumber).path("base").path("sha").asString();
        requireSha(baseSha);
        String compare = repoPath(repository) + "/compare/" + baseSha + "..." + headSha;
        try {
            return rest.get()
                    .uri(compare)
                    .header(HttpHeaders.ACCEPT, "application/vnd.github.v3.diff")
                    .retrieve()
                    .body(String.class);
        } catch (HttpClientErrorException e) {
            if (e.getStatusCode() != HttpStatus.NOT_ACCEPTABLE && e.getStatusCode() != HttpStatus.UNPROCESSABLE_CONTENT) {
                throw e;
            }
            return diffFromFiles(compare);
        }
    }

    /** compare 응답의 파일별 patch 로 unified diff 를 다시 만든다. patch 가 없는 파일(바이너리, 너무 큰 파일)은 빠진다. */
    private String diffFromFiles(String compare) {
        StringBuilder out = new StringBuilder();
        for (int page = 1; page <= MAX_PAGES; page++) {
            JsonNode body = rest.get().uri(compare + "?per_page=100&page={p}", page).retrieve().body(JsonNode.class);
            JsonNode files = body == null ? null : body.path("files");
            if (files == null || !files.isArray() || files.isEmpty()) {
                break;
            }
            for (JsonNode f : files) {
                String patch = f.path("patch").asString();
                String name = f.path("filename").asString();
                if (patch.isBlank() || name.isBlank()) {
                    continue;
                }
                boolean added = "added".equals(f.path("status").asString());
                boolean removed = "removed".equals(f.path("status").asString());
                out.append("diff --git a/").append(name).append(" b/").append(name).append('\n')
                        .append("--- ").append(added ? "/dev/null" : "a/" + name).append('\n')
                        .append("+++ ").append(removed ? "/dev/null" : "b/" + name).append('\n')
                        .append(patch).append(patch.endsWith("\n") ? "" : "\n");
            }
            if (files.size() < 100) {
                break;
            }
        }
        return out.toString();
    }

    /** 페이지를 넘겨 가며 볼 때 최대 페이지 수 (100개씩) */
    static final int MAX_PAGES = 30;

    private JsonNode pullRequest(String repository, int prNumber) {
        JsonNode pr = rest.get()
                .uri(repoPath(repository) + "/pulls/{n}", prNumber)
                .retrieve()
                .body(JsonNode.class);
        if (pr == null || pr.path("head").path("sha").asString().isBlank()) {
            throw new IllegalStateException("PR 을 찾을 수 없음: " + repository + "#" + prNumber);
        }
        return pr;
    }

    private static void requireSha(String sha) {
        if (sha == null || !sha.matches("[0-9a-fA-F]{7,64}")) {
            throw new IllegalArgumentException("잘못된 커밋: " + sha);
        }
    }

    @Override
    public java.util.Optional<String> latestHeadSha(String repository, int prNumber) {
        return java.util.Optional.of(headSha(repository, prNumber));
    }

    @Override
    public String headSha(String repository, int prNumber) {
        return pullRequest(repository, prNumber).path("head").path("sha").asString();
    }

    /** 코멘트가 100개를 넘는 PR 도 있어서 페이지를 넘겨 가며 표식을 찾는다 (못 찾으면 리뷰 코멘트가 하나 더 달린다). */
    @Override
    public String upsertComment(String repository, int prNumber, String marker, String body) {
        for (int page = 1; page <= MAX_PAGES; page++) {
            JsonNode comments = rest.get()
                    .uri(repoPath(repository) + "/issues/{n}/comments?per_page=100&page={p}", prNumber, page)
                    .retrieve()
                    .body(JsonNode.class);
            if (comments == null || comments.isEmpty()) {
                break;
            }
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
            if (comments.size() < 100) {
                break;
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
        requireSha(headSha);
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
