package io.github.iamheonil.reviewagent.web;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import io.github.iamheonil.reviewagent.job.NewReviewJob;
import io.github.iamheonil.reviewagent.job.ReviewJobRepository;
import io.github.iamheonil.reviewagent.support.FakeFailureAnalyzer;
import io.github.iamheonil.reviewagent.support.FakeBugReviewer;
import io.github.iamheonil.reviewagent.support.FakeFindingChecker;
import io.github.iamheonil.reviewagent.support.FakeJudge;
import io.github.iamheonil.reviewagent.support.FakeScmClient;
import io.github.iamheonil.reviewagent.support.FakeTestRunner;
import io.github.iamheonil.reviewagent.support.HashingEmbeddingModel;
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
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * LangGraph 워커가 부르는 도구 API 를 워커와 같은 순서로 불러 본다.
 * 테스트 실패 → 원인 분석(못 찾음) → 범위를 넓혀 다시 분석(찾음) → 리포트 등록까지.
 */
@Testcontainers
@AutoConfigureMockMvc
@SpringBootTest(properties = {
        "review.worker.enabled=false",
        "review.agent.token=agent-secret",
        "review.top-k=13",
        "review.tests.mode=process",
        "review.workspace-dir=build/test-workspaces-tools",
        "spring.ai.model.embedding=none",
        "spring.ai.ollama.init.pull-model-strategy=never",
        "spring.ai.vectorstore.pgvector.dimensions=" + HashingEmbeddingModel.DIMENSIONS,
})
class ToolApiIntegrationTest {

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
    @Autowired ReviewJobRepository jobs;
    @Autowired JdbcClient jdbc;
    @Autowired FakeScmClient scm;
    @Autowired FakeTestRunner testRunner;
    @Autowired FakeFailureAnalyzer failureAnalyzer;

    long jobId;

    @BeforeEach
    void setUp() {
        jdbc.sql("DELETE FROM review_job").update();
        scm.comments.clear();
        scm.sourceDir = Path.of("samples/demo-app");
        scm.diff = caseDiff("10-discount-bug");
        testRunner.plannedFailures.clear();
        failureAnalyzer.calls.set(0);
        failureAnalyzer.widerContexts.clear();
        failureAnalyzer.needsWiderContext = false;
        jobs.enqueue(new NewReviewJob("acme/shop", 20, "abc1234"));
        jobId = jobs.claimNext().orElseThrow().id();
    }

    @Test
    void 토큰이_없거나_틀리면_401() throws Exception {
        mvc.perform(post("/internal/tools/jobs/{id}/diff", jobId)).andExpect(status().isUnauthorized());
        mvc.perform(post("/internal/tools/jobs/{id}/diff", jobId).header("X-Agent-Token", "wrong"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void 테스트가_통과했는데_원인_분석을_부르면_409() throws Exception {
        tool("tests").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("PASSED"));
        tool("failure-analysis?attempt=1").andExpect(status().isConflict());
    }

    @Test
    void 원인을_못_찾으면_범위를_넓혀_다시_분석하고_찾은_결과로_리포트를_올린다() throws Exception {
        failureAnalyzer.needsWiderContext = true;
        String failure = "com.example.shop.order.PriceCalculatorTest#vip(): expected 18000 but was 17000";
        testRunner.plannedFailures.addAll(List.of(List.of(failure), List.of(failure), List.of(failure)));

        tool("diff").andExpect(status().isOk())
                .andExpect(jsonPath("$.files", hasSize(1)))
                .andExpect(jsonPath("$.files[0].layer").value("component"));
        tool("impact").andExpect(status().isOk())
                .andExpect(jsonPath("$.paths[0]").value(
                        "POST /orders → OrderController#create → OrderServiceImpl#create → PriceCalculator#total → PriceCalculator#discount"));
        tool("rules").andExpect(status().isOk());
        tool("judge").andExpect(status().isOk());
        tool("verify").andExpect(status().isOk());
        tool("tests").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("FAILED"));

        tool("failure-analysis?attempt=1").andExpect(status().isOk())
                .andExpect(jsonPath("$.suspects", hasSize(0)));
        tool("failure-analysis?attempt=2").andExpect(status().isOk())
                .andExpect(jsonPath("$.suspects", hasSize(1)))
                .andExpect(jsonPath("$.summary").value(org.hamcrest.Matchers.startsWith("(범위를 넓혀 2번째 분석)")));

        // 2번째 분석에는 바뀐 파일 전체가 들어가고, 바뀐 줄은 "+" 로 표시된다
        String wider = failureAnalyzer.widerContexts.getLast();
        assertThat(wider).contains("PriceCalculator.java (파일 전체)").contains("L16 + ");

        // 같은 단계를 다시 불러도 LLM 을 다시 부르지 않는다 (StepStore)
        int calls = failureAnalyzer.calls.get();
        tool("failure-analysis?attempt=2").andExpect(status().isOk());
        assertThat(failureAnalyzer.calls.get()).isEqualTo(calls);

        tool("publish?failureAttempt=2").andExpect(status().isOk())
                .andExpect(jsonPath("$.commentUrl").exists());
        assertThat(scm.comments).hasSize(1);
        assertThat(scm.comments.getFirst())
                .contains("(범위를 넓혀 2번째 분석) 할인율 계산이 바뀌어")
                .contains("PriceCalculator.java:16` 할인 비율 변경");
        assertThat(jdbc.sql("SELECT step FROM review_step WHERE job_id = :id ORDER BY step").param("id", jobId)
                .query(String.class).list())
                .contains("FAILURE_ANALYSIS", "FAILURE_ANALYSIS_2", "PUBLISH");
    }

    @Test
    void 없는_회차를_부르면_409() throws Exception {
        String failure = "com.example.shop.order.PriceCalculatorTest#vip(): boom";
        testRunner.plannedFailures.addAll(List.of(List.of(failure), List.of(failure), List.of(failure)));
        tool("failure-analysis?attempt=4").andExpect(status().isConflict());
    }

    private ResultActions tool(String step) throws Exception {
        return mvc.perform(post("/internal/tools/jobs/" + jobId + "/" + step).header("X-Agent-Token", "agent-secret"));
    }

    private static String caseDiff(String caseId) {
        try {
            return Files.readString(Path.of("samples/cases", caseId, "change.diff"), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
