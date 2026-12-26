package io.github.iamheonil.reviewagent.eval;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import io.github.iamheonil.reviewagent.support.FakeFailureAnalyzer;
import io.github.iamheonil.reviewagent.support.FakeBugReviewer;
import io.github.iamheonil.reviewagent.support.FakeFindingChecker;
import io.github.iamheonil.reviewagent.support.FakeJudge;
import io.github.iamheonil.reviewagent.support.FakeTestRunner;
import io.github.iamheonil.reviewagent.support.HashingEmbeddingModel;
import org.junit.jupiter.api.Test;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 측정 명령이 케이스 10개를 끝까지 돌리고 표를 만드는지 확인한다.
 * 판정기는 대역(정해진 패턴 2개만 찾음)이라 점수 자체는 의미가 없다.
 * -Deval.real-tests=true 로 돌리면 샘플 앱의 테스트를 Gradle 로 실제 실행한다.
 */
@Testcontainers
@ActiveProfiles("eval")
@SpringBootTest(properties = {
        "spring.ai.model.embedding=none",
        "spring.ai.ollama.init.pull-model-strategy=never",
        "spring.ai.vectorstore.pgvector.dimensions=" + HashingEmbeddingModel.DIMENSIONS,
        "review.top-k=13",
        "review.workspace-dir=build/eval-workspaces",
        "eval.output-dir=build/eval-results",
        "eval.exit-after-run=false",
        "spring.main.web-application-type=none",
})
class EvalRunnerIntegrationTest {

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
        FakeJudge fakeJudge() {
            return new FakeJudge();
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

        @Bean
        @Primary
        @ConditionalOnProperty(name = "eval.real-tests", havingValue = "false", matchIfMissing = true)
        FakeTestRunner fakeTestRunner() {
            return new FakeTestRunner();
        }
    }

    @Autowired EvalRunner runner;

    @Test
    void 시작할_때_케이스를_모두_돌리고_측정표를_만든다() throws Exception {
        // 앱 시작 시 실행된 결과를 본다. 규칙 색인보다 먼저 돌면 검색 규칙 0개로 "지적 0건"이 나오던 문제를 잡는다
        Path report = runner.lastReport();
        assertThat(report).isNotNull();
        String md = Files.readString(report, StandardCharsets.UTF_8);
        System.out.println(md);

        assertThat(md).contains("케이스 10개");
        assertThat(md).contains("| 01-controller-calls-mapper 컨트롤러에서 Mapper 직접 호출 | 1 | 1 | 0 | 0 |");
        assertThat(md).contains("| 02-system-out System.out 으로 로그 | 1 | 1 | 0 | 0 |");
        assertThat(md).contains("| 03-empty-catch 예외를 잡고 아무것도 안 함 | 1 | 0 | 1 [ERR-001(");
        assertThat(md).contains("- 케이스 묶음: cases").contains("점검한 파일 18개");
        assertThat(md).doesNotContain("오류:");
        assertThat(md).contains("(색인 17건)");
        assertThat(md).doesNotContain("| 0 | 0 | 0 | O (NO_TESTS)");   // 검색된 규칙 0개 → LLM 지적 0개 패턴이 없어야 함
    }
}
