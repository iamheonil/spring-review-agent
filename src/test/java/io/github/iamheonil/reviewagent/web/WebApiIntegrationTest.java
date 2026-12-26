package io.github.iamheonil.reviewagent.web;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import io.github.iamheonil.reviewagent.ReviewProperties;
import io.github.iamheonil.reviewagent.job.ReviewJobRepository;
import io.github.iamheonil.reviewagent.job.ReviewJobWorker;
import io.github.iamheonil.reviewagent.review.ReviewPipeline;
import io.github.iamheonil.reviewagent.support.FakeFailureAnalyzer;
import io.github.iamheonil.reviewagent.support.FakeBugReviewer;
import io.github.iamheonil.reviewagent.support.FakeFindingChecker;
import io.github.iamheonil.reviewagent.support.FakeJudge;
import io.github.iamheonil.reviewagent.support.FakeScmClient;
import io.github.iamheonil.reviewagent.support.FakeTestRunner;
import io.github.iamheonil.reviewagent.support.HashingEmbeddingModel;
import io.github.iamheonil.reviewagent.ai.ChatModelRegistry;
import io.github.iamheonil.reviewagent.ai.AiProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 화면용 API: 로그인, 설정(키 암호화·가림), PR 번호로 리뷰 → 목록·상세·다시 돌리기, 규칙. */
@Testcontainers
@AutoConfigureMockMvc
@SpringBootTest(properties = {
        "review.worker.enabled=false",
        "review.top-k=13",
        "review.github.webhook-secret=test-secret",
        "review.slack.signing-secret=test-slack-secret",
        "review.slack.allowed-repositories=acme/shop",
        "review.workspace-dir=build/web-test-workspaces",
        "review.data-dir=build/web-test-data",
        "review.secret-key=test-master-key",
        "review.admin.username=admin",
        "review.admin.password=pw-1234",
        "spring.ai.model.embedding=none",
        "spring.ai.ollama.init.pull-model-strategy=never",
        "spring.ai.vectorstore.pgvector.dimensions=" + HashingEmbeddingModel.DIMENSIONS,
})
class WebApiIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer(
            DockerImageName.parse("pgvector/pgvector:pg17").asCompatibleSubstituteFor("postgres"));

    @TestConfiguration
    static class Fakes {
        @Bean @Primary EmbeddingModel hashingEmbeddingModel() { return new HashingEmbeddingModel(); }
        @Bean @Primary FakeScmClient fakeScmClient() { return new FakeScmClient(); }
        @Bean @Primary FakeJudge fakeJudge() { return new FakeJudge(); }
        @Bean @Primary FakeTestRunner fakeTestRunner() { return new FakeTestRunner(); }
        @Bean @Primary FakeFailureAnalyzer fakeFailureAnalyzer() { return new FakeFailureAnalyzer(); }
        @Bean @Primary FakeFindingChecker fakeFindingChecker() { return new FakeFindingChecker(); }
        @Bean @Primary FakeBugReviewer fakeBugReviewer() { return new FakeBugReviewer(); }
    }

    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;
    @Autowired FakeScmClient scm;
    @Autowired ReviewJobRepository jobs;
    @Autowired ReviewPipeline pipeline;
    @Autowired ReviewProperties properties;
    @Autowired ChatModelRegistry registry;
    @Autowired io.github.iamheonil.reviewagent.ai.AiSettingsService aiSettings;

    @BeforeEach
    void setUp() throws Exception {
        jdbc.sql("DELETE FROM review_job").update();
        jdbc.sql("DELETE FROM app_setting").update();
        jdbc.sql("DELETE FROM ai_key_usage").update();
        jdbc.sql("DELETE FROM ai_key").update();
        aiSettings.reload();
        registry.pool().reload();
        scm.comments.clear();
        scm.diff = Files.readString(Path.of("samples/cases/01-controller-calls-mapper/change.diff"), StandardCharsets.UTF_8);
        scm.sourceDir = Path.of("samples/demo-app");
    }

    @Test
    void 로그인하지_않으면_API는_401_웹훅은_로그인_없이_서명으로_확인() throws Exception {
        mvc.perform(get("/api/dashboard")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/auth/me")).andExpect(status().isUnauthorized());
        mvc.perform(post("/webhooks/github").header("X-GitHub-Event", "ping")
                        .header("X-Hub-Signature-256", "sha256=00").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized());   // 로그인 문제가 아니라 서명 검증 실패 (CSRF 에도 막히지 않음)
    }

    @Test
    void 아이디_비밀번호로_로그인하면_세션으로_API를_쓴다() throws Exception {
        mvc.perform(post("/api/auth/login").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"admin\",\"password\":\"wrong\"}"))
                .andExpect(status().isUnauthorized());

        MockHttpSession session = (MockHttpSession) mvc.perform(post("/api/auth/login").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"admin\",\"password\":\"pw-1234\"}"))
                .andExpect(status().isOk())
                .andReturn().getRequest().getSession();

        mvc.perform(get("/api/auth/me").session(session)).andExpect(jsonPath("$.username").value("admin"));
        mvc.perform(get("/api/dashboard").session(session)).andExpect(status().isOk());
    }

    @Test
    void CSRF_토큰_없이_바꾸는_요청은_403() throws Exception {
        mvc.perform(put("/api/settings/ai").with(user("admin")).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void API_키는_암호화해서_저장하고_화면에는_가려서_보낸다() throws Exception {
        String body = """
                {"provider":"ANTHROPIC","ollamaUrl":"http://localhost:11434","ollamaModel":"qwen2.5-coder:7b",
                 "anthropicApiKey":"sk-ant-api03-SECRETSECRET-9876","anthropicBaseUrl":"","anthropicModel":"claude-opus-5-5",
                 "openaiApiKey":null,"openaiBaseUrl":"","openaiModel":"gpt-6.2-sol","lightModel":"claude-haiku-5-5","heavyModel":"claude-opus-5-5"}
                """;
        mvc.perform(put("/api/settings/ai").with(user("admin")).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.provider").value("ANTHROPIC"))
                .andExpect(jsonPath("$.anthropicKeySet").value(true))
                .andExpect(jsonPath("$.anthropicKeyMasked").value("sk-a…9876"));

        String stored = jdbc.sql("SELECT value FROM app_setting WHERE key = 'ai.anthropic.api-key'").query(String.class).single();
        assertThat(stored).startsWith("v1:").doesNotContain("SECRET");

        String json = mvc.perform(get("/api/settings").with(user("admin"))).andReturn().getResponse().getContentAsString();
        assertThat(json).doesNotContain("SECRETSECRET").contains("sk-a…9876");

        // 키를 null 로 보내면(화면에서 안 건드림) 그대로 둔다
        mvc.perform(put("/api/settings/ai").with(user("admin")).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content(body.replace("\"sk-ant-api03-SECRETSECRET-9876\"", "null")))
                .andExpect(jsonPath("$.anthropicKeyMasked").value("sk-a…9876"));

        // 다음 판정부터 바뀐 제공자로 모델을 만든다 (재시작 없이)
        assertThat(registry.settings().provider()).isEqualTo(AiProvider.ANTHROPIC);
        assertThat(registry.primary()).isInstanceOf(org.springframework.ai.anthropic.AnthropicChatModel.class);
    }

    @Test
    void PR_번호로_리뷰를_걸면_목록과_상세에서_보이고_다시_돌릴_수_있다() throws Exception {
        String created = mvc.perform(post("/api/reviews").with(user("admin")).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"repository\":\"acme/shop\",\"prNumber\":12}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        long id = Long.parseLong(created.replaceAll(".*\"id\":(\\d+).*", "$1"));

        new ReviewJobWorker(jobs, pipeline, properties).poll();

        mvc.perform(get("/api/reviews").with(user("admin")))
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].repository").value("acme/shop"))
                .andExpect(jsonPath("$.items[0].status").value("DONE"))
                .andExpect(jsonPath("$.items[0].findings").value(1))
                .andExpect(jsonPath("$.items[0].aiProvider").value("OLLAMA"));

        mvc.perform(get("/api/reviews/" + id).with(user("admin")))
                .andExpect(jsonPath("$.steps.PUBLISH.report").value(org.hamcrest.Matchers.containsString("CTRL-001")))
                .andExpect(jsonPath("$.steps.RECHECK.kept[0].ruleId").value("CTRL-001"))
                .andExpect(jsonPath("$.ruleTitles.CTRL-001").exists());

        mvc.perform(get("/api/dashboard").with(user("admin")))
                .andExpect(jsonPath("$.summary.done").value(1))
                .andExpect(jsonPath("$.topRules[0].ruleId").value("CTRL-001"))
                .andExpect(jsonPath("$.daily.length()").value(14));

        mvc.perform(post("/api/reviews/" + id + "/rerun").with(user("admin")).with(csrf())).andExpect(status().isOk());
        assertThat(jdbc.sql("SELECT status FROM review_job WHERE id = :id").param("id", id).query(String.class).single()).isEqualTo("QUEUED");
        assertThat(jdbc.sql("SELECT count(*) FROM review_step WHERE job_id = :id").param("id", id).query(Long.class).single()).isZero();
    }

    @Test
    void 예비_키는_암호화해서_저장하고_가린_값과_상태와_사용량을_보여준다() throws Exception {
        String created = mvc.perform(post("/api/settings/keys").with(user("admin")).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"label":"개인 Gemini","provider":"GEMINI","apiKey":"AIzaSy-SPARESECRET-4321","baseUrl":"","model":"","priority":null,"enabled":true}
                                """))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        long id = Long.parseLong(created.replaceAll(".*\"id\":(\\d+).*", "$1"));

        String stored = jdbc.sql("SELECT api_key FROM ai_key WHERE id = :id").param("id", id).query(String.class).single();
        assertThat(stored).startsWith("v1:").doesNotContain("SPARESECRET");

        jdbc.sql("INSERT INTO ai_key_usage (ref, day, calls, rate_limited, failures, input_tokens, output_tokens) VALUES (:r, CURRENT_DATE, 5, 1, 1, 1200, 300)")
                .param("r", "key:" + id).update();

        String json = mvc.perform(get("/api/settings/keys").with(user("admin")))
                .andExpect(jsonPath("$.strategy").value("PRIORITY"))
                .andExpect(jsonPath("$.keys[0].primary").value(true))
                .andExpect(jsonPath("$.keys[0].provider").value("OLLAMA"))
                .andExpect(jsonPath("$.keys[1].label").value("개인 Gemini"))
                .andExpect(jsonPath("$.keys[1].keyMasked").value("AIza…4321"))
                .andExpect(jsonPath("$.keys[1].model").value("gemini-3.8-flash"))
                .andExpect(jsonPath("$.keys[1].status").value("READY"))
                .andExpect(jsonPath("$.keys[1].usage.todayCalls").value(5))
                .andExpect(jsonPath("$.keys[1].usage.todayRateLimited").value(1))
                .andReturn().getResponse().getContentAsString();
        assertThat(json).doesNotContain("SPARESECRET");
        assertThat(registry.pool().chain()).hasSize(2);

        // 키를 null 로 보내면 그대로 두고, 끄면 줄에서 빠진다
        mvc.perform(put("/api/settings/keys/" + id).with(user("admin")).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"label\":\"개인 Gemini\",\"provider\":\"GEMINI\",\"apiKey\":null,\"baseUrl\":\"\",\"model\":\"gemini-4-argon\",\"priority\":5,\"enabled\":false}"))
                .andExpect(status().isOk());
        assertThat(jdbc.sql("SELECT api_key FROM ai_key WHERE id = :id").param("id", id).query(String.class).single()).isEqualTo(stored);
        assertThat(registry.pool().chain()).hasSize(1);
        mvc.perform(get("/api/settings/keys").with(user("admin")))
                .andExpect(jsonPath("$.keys[1].status").value("DISABLED"))
                .andExpect(jsonPath("$.keys[1].customModel").value("gemini-4-argon"));

        mvc.perform(put("/api/settings/keys/strategy").with(user("admin")).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"strategy\":\"ROUND_ROBIN\"}"))
                .andExpect(jsonPath("$.strategy").value("ROUND_ROBIN"));

        mvc.perform(post("/api/settings/keys").with(user("admin")).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"label\":\"키 없음\",\"provider\":\"OPENAI\",\"apiKey\":\"\"}"))
                .andExpect(status().isBadRequest());

        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete("/api/settings/keys/" + id)
                        .with(user("admin")).with(csrf()))
                .andExpect(status().isNoContent());
        assertThat(jdbc.sql("SELECT count(*) FROM ai_key_usage").query(Long.class).single()).isZero();
    }

    @Test
    void 규칙_세트와_색인_수를_보여준다() throws Exception {
        mvc.perform(get("/api/rules").with(user("admin")))
                .andExpect(jsonPath("$[0].name").value("spring-common"))
                .andExpect(jsonPath("$[0].indexed").value(17))
                .andExpect(jsonPath("$[0].rules[*].id", hasItem("SQL-001")));
    }

    @Test
    void 중간에_끊겨_RUNNING_으로_남은_측정은_목록을_볼_때_FAILED_로_정리한다() throws Exception {
        jdbc.sql("DELETE FROM eval_run").update();
        long stale = jdbc.sql("INSERT INTO eval_run (status, heartbeat_at) VALUES ('RUNNING', now() - interval '10 minutes') RETURNING id")
                .query(Long.class).single();
        long alive = jdbc.sql("INSERT INTO eval_run (status) VALUES ('RUNNING') RETURNING id").query(Long.class).single();

        mvc.perform(get("/api/eval/runs").with(user("admin"))).andExpect(status().isOk());

        assertThat(jdbc.sql("SELECT status FROM eval_run WHERE id = :id").param("id", stale).query(String.class).single())
                .isEqualTo("FAILED");
        assertThat(jdbc.sql("SELECT status FROM eval_run WHERE id = :id").param("id", alive).query(String.class).single())
                .as("명령줄에서 지금 돌고 있는 측정은 건드리지 않는다").isEqualTo("RUNNING");
        jdbc.sql("DELETE FROM eval_run").update();
    }

    @Test
    void Slack_명령으로_리뷰를_걸면_서명을_확인하고_큐에_넣는다() throws Exception {
        var signer = new io.github.iamheonil.reviewagent.slack.SlackSignatureVerifier("test-slack-secret", java.time.Clock.systemUTC());
        String ts = String.valueOf(java.time.Instant.now().getEpochSecond());
        String body = "command=%2Freview&user_name=heonil&text=acme%2Fshop%2342";

        mvc.perform(post("/slack/commands").contentType(MediaType.APPLICATION_FORM_URLENCODED).content(body)
                        .header("X-Slack-Request-Timestamp", ts).header("X-Slack-Signature", "v0=00"))
                .andExpect(status().isUnauthorized());

        mvc.perform(post("/slack/commands").contentType(MediaType.APPLICATION_FORM_URLENCODED).content(body)
                        .header("X-Slack-Request-Timestamp", ts).header("X-Slack-Signature", signer.signatureOf(ts, body.getBytes(StandardCharsets.UTF_8))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.response_type").value("ephemeral"))
                .andExpect(jsonPath("$.text").value(org.hamcrest.Matchers.containsString("리뷰를 접수했어요: acme/shop#42")));
        assertThat(jdbc.sql("SELECT count(*) FROM review_job WHERE repository = 'acme/shop' AND pr_number = 42 AND status = 'QUEUED'")
                .query(Long.class).single()).isEqualTo(1);

        String other = "command=%2Freview&user_name=heonil&text=evil%2Frepo%231";
        mvc.perform(post("/slack/commands").contentType(MediaType.APPLICATION_FORM_URLENCODED).content(other)
                        .header("X-Slack-Request-Timestamp", ts).header("X-Slack-Signature", signer.signatureOf(ts, other.getBytes(StandardCharsets.UTF_8))))
                .andExpect(jsonPath("$.text").value(org.hamcrest.Matchers.containsString("걸 수 없는 저장소")));
        assertThat(jdbc.sql("SELECT count(*) FROM review_job WHERE repository = 'evil/repo'").query(Long.class).single()).isZero();
    }

    @Test
    void 비밀번호를_다섯_번_틀리면_맞는_비밀번호도_잠시_막는다() throws Exception {
        org.springframework.test.web.servlet.request.RequestPostProcessor from = r -> { r.setRemoteAddr("10.9.9.9"); return r; };
        for (int i = 0; i < 5; i++) {
            mvc.perform(post("/api/auth/login").with(csrf()).with(from).contentType(MediaType.APPLICATION_JSON)
                            .content("{\"username\":\"admin\",\"password\":\"guess-" + i + "\"}"))
                    .andExpect(status().isUnauthorized());
        }
        mvc.perform(post("/api/auth/login").with(csrf()).with(from).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"admin\",\"password\":\"pw-1234\"}"))
                .andExpect(status().isTooManyRequests())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header().exists("Retry-After"));
    }

    @Test
    void 화면_응답에_보안_헤더가_붙는다() throws Exception {
        mvc.perform(get("/api/auth/me"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header()
                        .string("Content-Security-Policy", org.hamcrest.Matchers.containsString("frame-ancestors 'none'")))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header().string("Referrer-Policy", "same-origin"));
    }
}
