package io.github.iamheonil.reviewagent;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import io.github.iamheonil.reviewagent.diff.UnifiedDiffParserTest;
import io.github.iamheonil.reviewagent.job.NewReviewJob;
import io.github.iamheonil.reviewagent.job.ReviewJob;
import io.github.iamheonil.reviewagent.job.ReviewJobRepository;
import io.github.iamheonil.reviewagent.job.ReviewJobWorker;
import io.github.iamheonil.reviewagent.review.ReviewPipeline;
import io.github.iamheonil.reviewagent.scm.ScmClient;
import io.github.iamheonil.reviewagent.review.StandardsJudge;
import io.github.iamheonil.reviewagent.support.FakeJudge;
import io.github.iamheonil.reviewagent.support.FakeScmClient;
import io.github.iamheonil.reviewagent.support.HashingEmbeddingModel;
import io.github.iamheonil.reviewagent.webhook.WebhookSignatureVerifier;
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
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 웹훅 → 큐 → 파이프라인 → PR 코멘트까지 실제 PostgreSQL(pgvector)로 확인한다.
 * LLM 과 GitHub 만 대역으로 바꾼다.
 */
@Testcontainers
@AutoConfigureMockMvc
@SpringBootTest(properties = {
        "review.worker.enabled=false",
        "review.top-k=13",
        "review.github.webhook-secret=test-secret",
        "spring.ai.model.embedding=none",
        "spring.ai.ollama.init.pull-model-strategy=never",
        "spring.ai.vectorstore.pgvector.dimensions=" + HashingEmbeddingModel.DIMENSIONS,
})
class ReviewFlowIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer(
            DockerImageName.parse("pgvector/pgvector:pg17").asCompatibleSubstituteFor("postgres"));

    @TestConfiguration
    static class Fakes {
        @Bean
        @Primary
        EmbeddingModel hashingEmbeddingModel() {
            return new HashingEmbeddingModel();
        }

        @Bean
        @Primary
        FakeScmClient fakeScmClient() {
            return new FakeScmClient();
        }

        @Bean
        @Primary
        FakeJudge fakeJudge() {
            return new FakeJudge();
        }
    }

    @Autowired MockMvc mvc;
    @Autowired ReviewJobRepository jobs;
    @Autowired ReviewPipeline pipeline;
    @Autowired ReviewProperties properties;
    @Autowired FakeScmClient scm;
    @Autowired FakeJudge judge;
    @Autowired JdbcClient jdbc;

    ReviewJobWorker worker;

    @BeforeEach
    void setUp() {
        jdbc.sql("DELETE FROM review_job").update();
        scm.comments.clear();
        scm.diff = UnifiedDiffParserTest.DIFF;
        judge.calls.set(0);
        worker = new ReviewJobWorker(jobs, pipeline, properties);
    }

    @Test
    void 서명이_틀린_웹훅은_401() throws Exception {
        mvc.perform(post("/webhooks/github")
                        .header("X-GitHub-Event", "pull_request")
                        .header("X-Hub-Signature-256", "sha256=00")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void PR_웹훅부터_코멘트까지() throws Exception {
        byte[] payload = """
                {"action":"opened","repository":{"full_name":"acme/shop"},
                 "pull_request":{"number":7,"head":{"sha":"abcdef1234567"}}}
                """.getBytes(StandardCharsets.UTF_8);
        String signature = new WebhookSignatureVerifier("test-secret").signatureOf(payload);

        for (boolean expectQueued : new boolean[]{true, false}) {   // 같은 커밋 두 번 → 한 번만 등록
            mvc.perform(post("/webhooks/github")
                            .header("X-GitHub-Event", "pull_request")
                            .header("X-Hub-Signature-256", signature)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(payload))
                    .andExpect(status().isAccepted())
                    .andExpect(jsonPath("$.queued").value(expectQueued));
        }

        worker.poll();

        assertThat(scm.comments).hasSize(1);
        String comment = scm.comments.getFirst();
        assertThat(comment)
                .contains("OrderController.java:12` | CTRL-001")
                .contains("OrderController.java:14` | ERR-002")
                .contains("근거를 확인하지 못해 뺀 지적 2건")   // 파일 2개 × 지어낸 규칙 1건
                .doesNotContain("FAKE-999");
        assertThat(jdbc.sql("SELECT status FROM review_job").query(String.class).single()).isEqualTo("DONE");
    }

    @Test
    void 실패하면_끝난_단계는_건너뛰고_이어서_한다() {
        jobs.enqueue(new NewReviewJob("acme/shop", 8, "1111111"));
        scm.failNextPublishes.set(1);

        ReviewJob first = jobs.claimNext().orElseThrow();
        assertThatThrownBy(() -> pipeline.run(first)).hasMessageContaining("503");
        int judgeCallsAfterFirst = judge.calls.get();
        assertThat(judgeCallsAfterFirst).isEqualTo(2);

        jdbc.sql("UPDATE review_job SET status = 'QUEUED'").update();
        ReviewJob second = jobs.claimNext().orElseThrow();
        assertThat(second.attempts()).isEqualTo(2);
        pipeline.run(second);

        assertThat(judge.calls.get()).as("LLM 판정은 다시 하지 않는다").isEqualTo(judgeCallsAfterFirst);
        assertThat(scm.comments).hasSize(1);
    }

    @Test
    void 재시도_횟수를_다_쓰면_FAILED() {
        jobs.enqueue(new NewReviewJob("acme/shop", 9, "2222222"));
        ReviewJob job = jobs.claimNext().orElseThrow();

        jobs.markFailed(job, "boom", 2);
        assertThat(jobs.statusOf(job.id())).contains("QUEUED");
        assertThat(jobs.claimNext()).as("backoff 동안은 꺼내지 않는다").isEmpty();

        jobs.markFailed(new ReviewJob(job.id(), job.repository(), job.prNumber(), job.headSha(), 2), "boom", 2);
        assertThat(jobs.statusOf(job.id())).contains("FAILED");
    }

    @Test
    void 워커_여러_대가_동시에_꺼내도_같은_작업을_두_번_잡지_않는다() throws Exception {
        for (int i = 0; i < 40; i++) {
            jobs.enqueue(new NewReviewJob("acme/shop", 100 + i, "sha" + i));
        }
        List<Long> claimed = Collections.synchronizedList(new ArrayList<>());
        ExecutorService pool = Executors.newFixedThreadPool(4);
        for (int t = 0; t < 4; t++) {
            pool.submit(() -> {
                Optional<ReviewJob> job;
                while ((job = jobs.claimNext()).isPresent()) {
                    claimed.add(job.get().id());
                }
            });
        }
        pool.shutdown();
        assertThat(pool.awaitTermination(30, TimeUnit.SECONDS)).isTrue();

        assertThat(claimed).hasSize(40).doesNotHaveDuplicates();
    }
}
