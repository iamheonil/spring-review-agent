package io.github.iamheonil.reviewagent;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import io.github.iamheonil.reviewagent.job.NewReviewJob;
import io.github.iamheonil.reviewagent.job.ReviewJob;
import io.github.iamheonil.reviewagent.job.ReviewJobRepository;
import io.github.iamheonil.reviewagent.job.ReviewJobWorker;
import io.github.iamheonil.reviewagent.review.ReviewPipeline;
import io.github.iamheonil.reviewagent.support.FakeFailureAnalyzer;
import io.github.iamheonil.reviewagent.support.FakeBugReviewer;
import io.github.iamheonil.reviewagent.support.FakeFindingChecker;
import io.github.iamheonil.reviewagent.support.FakeJudge;
import io.github.iamheonil.reviewagent.support.FakeTestRunner;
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
        "review.tests.mode=process",
        "review.bugs=true",
        "review.workspace-dir=build/test-workspaces",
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

        @Bean
        @Primary
        FakeTestRunner fakeTestRunner() {
            return new FakeTestRunner();
        }

        @Bean
        @Primary
        FakeFailureAnalyzer fakeFailureAnalyzer() {
            return new FakeFailureAnalyzer();
        }

        @Bean
        @Primary
        FakeFindingChecker fakeFindingChecker() {
            return new FakeFindingChecker();
        }

        @Bean
        @Primary
        FakeBugReviewer fakeBugReviewer() {
            return new FakeBugReviewer();
        }
    }

    @Autowired MockMvc mvc;
    @Autowired ReviewJobRepository jobs;
    @Autowired ReviewPipeline pipeline;
    @Autowired ReviewProperties properties;
    @Autowired FakeScmClient scm;
    @Autowired FakeJudge judge;
    @Autowired JdbcClient jdbc;
    @Autowired FakeTestRunner testRunner;
    @Autowired FakeFailureAnalyzer failureAnalyzer;
    @Autowired FakeFindingChecker checker;

    ReviewJobWorker worker;

    @BeforeEach
    void setUp() {
        jdbc.sql("DELETE FROM review_job").update();
        scm.comments.clear();
        scm.diff = caseDiff("01-controller-calls-mapper");
        scm.sourceDir = Path.of("samples/demo-app");
        scm.checkouts.set(0);
        judge.calls.set(0);
        testRunner.plannedFailures.clear();
        testRunner.requested.clear();
        failureAnalyzer.calls.set(0);
        checker.rejectRules.clear();
        checker.asked.clear();
        scm.latestHead = null;
        worker = new ReviewJobWorker(jobs, pipeline, properties);
    }

    @Autowired org.springframework.context.ApplicationContext context;

    @Test
    void 쓰지_않는_decision_모델은_만들지_않는다() {
        // 만들면 시작할 때 d1-omni 모델을 받으려다 실패한다 (Spring AI 2.1 기본값)
        assertThat(context.getBeanNamesForType(org.springframework.ai.ollama.OllamaDecisionModel.class)).isEmpty();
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
                .contains("OrderController.java:33` | CTRL-001")
                .contains("근거 확인·재확인에서 뺀 지적 1건")   // 지어낸 규칙 FAKE-999
                .doesNotContain("FAKE-999")
                .contains("`GET /orders/{id} → OrderController#get`")
                .contains("관련 테스트 없음");   // 컨트롤러를 참조하는 테스트가 샘플 앱에 없음
        assertThat(testRunner.requested).isEmpty();
        assertThat(checker.asked).as("단서 없는 CTRL-001 은 재확인을 거친다").containsExactly("CTRL-001@33");
        assertThat(jdbc.sql("SELECT status FROM review_job").query(String.class).single()).isEqualTo("DONE");
    }

    @Test
    void 초안_PR_은_건너뛰고_리뷰_준비_완료가_되면_리뷰한다() throws Exception {
        for (String[] c : new String[][]{{"opened", "true", "$.ignored"}, {"ready_for_review", "false", "$.queued"}}) {
            byte[] payload = """
                    {"action":"%s","repository":{"full_name":"acme/shop"},
                     "pull_request":{"number":15,"draft":%s,"head":{"sha":"5555555"}}}
                    """.formatted(c[0], c[1]).getBytes(StandardCharsets.UTF_8);
            mvc.perform(post("/webhooks/github")
                            .header("X-GitHub-Event", "pull_request")
                            .header("X-Hub-Signature-256", new WebhookSignatureVerifier("test-secret").signatureOf(payload))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(payload))
                    .andExpect(status().isAccepted())
                    .andExpect(jsonPath(c[2]).exists());
        }
        assertThat(jdbc.sql("SELECT count(*) FROM review_job").query(Long.class).single()).isEqualTo(1);
    }

    @Test
    void 버그_점검은_다시_확인된_것만_코멘트에_남기고_결과를_저장한다() {
        scm.diff = caseDiff("10-discount-bug").replace("@@ -13,7 +13,7 @@", "@@ -13,7 +13,9 @@")
                .replace("+            return base * 15 / 100;", """
                        +            // BUG:재확인 실패
                        +            // BUG:아님
                        +            return base * 15 / 100; // BUG:할인율이 다름""".strip());
        jobs.enqueue(new NewReviewJob("acme/shop", 31, "3131313"));

        pipeline.run(jobs.claimNext().orElseThrow());

        assertThat(scm.comments.getFirst()).contains("버그 의심 **1건**").contains("BUG:할인율이 다름").doesNotContain("BUG:아님");
        assertThat(jdbc.sql("SELECT jsonb_array_length(output -> 'dropped') FROM review_step WHERE step = 'BUGS'").query(Long.class).single()).isEqualTo(2);
    }

    @Test
    void 실패하면_끝난_단계는_건너뛰고_이어서_한다() {
        scm.diff = caseDiff("10-discount-bug");
        jobs.enqueue(new NewReviewJob("acme/shop", 8, "1111111"));
        scm.failNextPublishes.set(1);

        ReviewJob first = jobs.claimNext().orElseThrow();
        assertThatThrownBy(() -> pipeline.run(first)).hasMessageContaining("503");
        int judgeCallsAfterFirst = judge.calls.get();
        assertThat(judgeCallsAfterFirst).isEqualTo(1);

        jdbc.sql("UPDATE review_job SET status = 'QUEUED'").update();
        ReviewJob second = jobs.claimNext().orElseThrow();
        assertThat(second.attempts()).isEqualTo(2);
        pipeline.run(second);

        assertThat(judge.calls.get()).as("LLM 판정은 다시 하지 않는다").isEqualTo(judgeCallsAfterFirst);
        assertThat(testRunner.requested).as("테스트도 다시 돌리지 않는다").hasSize(1);
        assertThat(scm.comments).hasSize(1);
    }

    @Test
    void 테스트가_계속_실패하면_실패한_것만_다시_돌리고_원인을_분석한다() {
        scm.diff = caseDiff("10-discount-bug");
        String failure = "com.example.shop.order.PriceCalculatorTest#vip(): expected 18000 but was 17000";
        testRunner.plannedFailures.addAll(List.of(List.of(failure), List.of(failure), List.of(failure)));
        jobs.enqueue(new NewReviewJob("acme/shop", 10, "3333333"));

        worker.poll();

        assertThat(testRunner.requested).hasSize(3);   // 처음 1번 + 다시 2번
        assertThat(testRunner.requested.getFirst())
                .containsExactlyInAnyOrder("com.example.shop.order.PriceCalculatorTest", "com.example.shop.order.OrderServiceImplTest");
        assertThat(testRunner.requested.get(1)).containsExactly("com.example.shop.order.PriceCalculatorTest");
        assertThat(failureAnalyzer.calls.get()).isEqualTo(1);
        assertThat(scm.comments.getFirst())
                .contains("관련 테스트 **실패**")
                .contains("실패한 테스트 다시 실행 2회")
                .contains("**원인 분석**: 할인율 계산이 바뀌어")
                .contains("PriceCalculator.java:16` 할인 비율 변경")
                .contains("`POST /orders → OrderController#create → OrderServiceImpl#create → PriceCalculator#total → PriceCalculator#discount`");
    }

    @Test
    void 다시_돌려서_통과하면_불안정_테스트로_표시하고_원인_분석은_안_한다() {
        scm.diff = caseDiff("10-discount-bug");
        testRunner.plannedFailures.add(List.of("com.example.shop.order.PriceCalculatorTest#vip(): timeout"));
        jobs.enqueue(new NewReviewJob("acme/shop", 11, "4444444"));

        worker.poll();

        assertThat(testRunner.requested).hasSize(2);
        assertThat(failureAnalyzer.calls.get()).isZero();
        assertThat(scm.comments.getFirst()).contains("불안정한 테스트일 수 있어요: `com.example.shop.order.PriceCalculatorTest`");
    }

    @Test
    void 재확인에서_거절된_지적은_리포트에서_빠진다() {
        checker.rejectRules.add("CTRL-001");
        jobs.enqueue(new NewReviewJob("acme/shop", 13, "6666666"));

        worker.poll();

        assertThat(scm.comments.getFirst())
                .contains("표준 위반 없음")
                .contains("근거 확인·재확인에서 뺀 지적 2건");   // 지어낸 규칙 1 + 재확인 거절 1
    }

    @Test
    void 코드를_못_받아도_표준_점검_결과는_올린다() {
        scm.sourceDir = null;
        jobs.enqueue(new NewReviewJob("acme/shop", 12, "5555555"));

        worker.poll();

        assertThat(scm.comments.getFirst())
                .contains("CTRL-001")
                .contains("코드를 받지 못해 분석하지 못했어요")
                .contains("테스트 실행 오류");
    }

    private static String caseDiff(String caseId) {
        try {
            return Files.readString(Path.of("samples/cases", caseId, "change.diff"), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Test
    void 재시도_횟수를_다_쓰면_FAILED() {
        jobs.enqueue(new NewReviewJob("acme/shop", 9, "2222222"));
        ReviewJob job = jobs.claimNext().orElseThrow();

        jobs.markFailed(job, "boom", 2);
        assertThat(jobs.statusOf(job.id())).contains("QUEUED");
        assertThat(jobs.claimNext()).as("backoff 동안은 꺼내지 않는다").isEmpty();

        jdbc.sql("UPDATE review_job SET next_run_at = now()").update();
        ReviewJob again = jobs.claimNext().orElseThrow();
        assertThat(again.attempts()).isEqualTo(2);
        jobs.markFailed(again, "boom", 2);
        assertThat(jobs.statusOf(job.id())).contains("FAILED");
    }

    @Test
    void 리뷰하는_사이_새_커밋이_올라오면_옛_결과로_코멘트를_덮어쓰지_않는다() {
        jobs.enqueue(new NewReviewJob("acme/shop", 11, "aaaaaaa"));
        scm.latestHead = "bbbbbbb";   // 웹훅이 오기 전에 이미 새 커밋이 올라와 있다

        worker.poll();

        assertThat(scm.comments).isEmpty();
        assertThat(judge.calls.get()).as("옛 커밋은 판정도 하지 않는다").isZero();
        assertThat(jobs.statusOf(firstJobId())).contains("SUPERSEDED");
    }

    @Test
    void 판정까지_끝났어도_올리기_직전에_새_커밋이_보이면_올리지_않는다() {
        jobs.enqueue(new NewReviewJob("acme/shop", 12, "aaaaaaa"));
        ReviewJob job = jobs.claimNext().orElseThrow();
        scm.latestHead = "aaaaaaa";
        pipeline.judge(job, scm);
        scm.latestHead = "ccccccc";   // 판정하는 동안 새 커밋이 올라왔다

        worker.process(job);

        assertThat(scm.comments).isEmpty();
        assertThat(jobs.statusOf(job.id())).contains("SUPERSEDED");
    }

    @Test
    void 오래_걸려_다른_워커가_다시_꺼낸_작업은_늦게_끝난_쪽이_상태를_바꾸지_못한다() {
        jobs.enqueue(new NewReviewJob("acme/shop", 13, "3333333"));
        ReviewJob first = jobs.claimNext().orElseThrow();
        assertThat(jobs.touch(first)).isTrue();

        jdbc.sql("UPDATE review_job SET locked_at = now() - interval '11 minutes'").update();   // heartbeat 가 끊긴 채 10분 지남
        ReviewJob second = jobs.claimNext().orElseThrow();
        assertThat(second.attempts()).as("멈춘 작업은 다시 꺼낸다").isEqualTo(2);

        assertThat(jobs.touch(first)).isFalse();
        jobs.markFailed(first, "늦게 온 실패", 1);
        assertThat(jobs.statusOf(first.id())).as("늦게 끝난 쪽은 무시").contains("RUNNING");
        jobs.markDone(second);
        assertThat(jobs.statusOf(first.id())).contains("DONE");
    }

    @Test
    void heartbeat_를_남기면_10분이_지나도_다시_꺼내지_않는다() {
        jobs.enqueue(new NewReviewJob("acme/shop", 14, "4444444"));
        ReviewJob job = jobs.claimNext().orElseThrow();
        jdbc.sql("UPDATE review_job SET locked_at = now() - interval '11 minutes'").update();
        jobs.touch(job);
        assertThat(jobs.claimNext()).isEmpty();
    }

    private long firstJobId() {
        return jdbc.sql("SELECT min(id) FROM review_job").query(Long.class).single();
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
