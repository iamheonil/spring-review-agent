package io.github.iamheonil.reviewagent.scm;

import java.time.Duration;
import java.util.Map;
import java.util.stream.IntStream;

import io.github.iamheonil.reviewagent.ReviewProperties;
import io.github.iamheonil.reviewagent.diff.UnifiedDiffParser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/** GitHub API 로 나가는 요청 모양을 가짜 서버로 확인한다. */
class GitHubScmClientTest {

    static final String API = "https://api.github.test";
    static final String PR = API + "/repos/acme/shop/pulls/7";
    static final String COMPARE = API + "/repos/acme/shop/compare/bbbbbbb...aaaaaaa";

    MockRestServiceServer server;
    GitHubScmClient client;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        ReviewProperties props = new ReviewProperties("rulesets", "spring-common", Map.of(), 6, 3, Duration.ofSeconds(5), 30, "ws", true, true,
                new ReviewProperties.GitHub(API, "t0ken", "", "https://github.test"), new ReviewProperties.Tests("off", Duration.ofMinutes(1), 2, ""),
                new ReviewProperties.Models("", "", 40), new ReviewProperties.Slack("", "", ""), new ReviewProperties.Agent(""));
        client = new GitHubScmClient(builder, props);
    }

    private void expectPullRequest(String head) {
        server.expect(requestTo(PR)).andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("{\"head\":{\"sha\":\"" + head + "\"},\"base\":{\"sha\":\"bbbbbbb\"}}", MediaType.APPLICATION_JSON));
    }

    @Test
    void diff_는_PR_의_지금_상태가_아니라_리뷰할_커밋_기준으로_받는다() {
        expectPullRequest("ccccccc");   // 그사이 새 커밋이 올라와 있어도
        server.expect(requestTo(COMPARE))
                .andExpect(header("Accept", "application/vnd.github.v3.diff"))
                .andRespond(withSuccess("diff --git a/A.java b/A.java\n", MediaType.TEXT_PLAIN));

        assertThat(client.fetchDiff("acme/shop", 7, "aaaaaaa")).startsWith("diff --git a/A.java");
        server.verify();
    }

    @Test
    void diff_가_너무_커서_거절되면_파일별_patch_로_다시_만든다() {
        expectPullRequest("aaaaaaa");
        server.expect(requestTo(COMPARE)).andRespond(withStatus(HttpStatus.NOT_ACCEPTABLE)
                .body("{\"message\":\"Sorry, the diff exceeded the maximum number of lines (20000)\"}"));
        server.expect(requestTo(COMPARE + "?per_page=100&page=1")).andRespond(withSuccess("""
                {"files":[
                  {"filename":"src/A.java","status":"modified","patch":"@@ -1,2 +1,2 @@\\n class A {\\n-  int x;\\n+  int y;"},
                  {"filename":"src/New.java","status":"added","patch":"@@ -0,0 +1 @@\\n+class New {}"},
                  {"filename":"logo.png","status":"added"}
                ]}""", MediaType.APPLICATION_JSON));

        String diff = client.fetchDiff("acme/shop", 7, "aaaaaaa");

        assertThat(diff).contains("--- /dev/null\n+++ b/src/New.java").doesNotContain("logo.png");
        assertThat(UnifiedDiffParser.parse(diff))
                .extracting(f -> f.path() + " " + f.addedLineNumbers())
                .containsExactly("src/A.java [2]", "src/New.java [1]");
        server.verify();
    }

    @Test
    void 코멘트가_100개를_넘어도_예전_리뷰_코멘트를_찾아_고친다() {
        String page1 = "[" + String.join(",", IntStream.range(0, 100)
                .mapToObj(i -> "{\"id\":" + i + ",\"body\":\"LGTM\"}").toList()) + "]";
        server.expect(requestTo(PR.replace("pulls", "issues") + "/comments?per_page=100&page=1"))
                .andRespond(withSuccess(page1, MediaType.APPLICATION_JSON));
        server.expect(requestTo(PR.replace("pulls", "issues") + "/comments?per_page=100&page=2"))
                .andRespond(withSuccess("[{\"id\":555,\"body\":\"<!-- marker --> 예전 리뷰\"}]", MediaType.APPLICATION_JSON));
        server.expect(requestTo(API + "/repos/acme/shop/issues/comments/555")).andExpect(method(HttpMethod.PATCH))
                .andRespond(withSuccess("{\"html_url\":\"https://github.test/c/555\"}", MediaType.APPLICATION_JSON));

        assertThat(client.upsertComment("acme/shop", 7, "<!-- marker -->", "새 리뷰")).isEqualTo("https://github.test/c/555");
        server.verify();
    }

    @Test
    void 지금_head_커밋() {
        expectPullRequest("ddddddd");
        assertThat(client.latestHeadSha("acme/shop", 7)).contains("ddddddd");
    }
}
