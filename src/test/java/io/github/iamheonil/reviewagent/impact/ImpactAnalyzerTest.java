package io.github.iamheonil.reviewagent.impact;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import io.github.iamheonil.reviewagent.diff.FileDiff;
import io.github.iamheonil.reviewagent.diff.UnifiedDiffParser;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** samples/demo-app 을 그대로 읽어 호출 관계를 확인한다. */
class ImpactAnalyzerTest {

    static final Path DEMO = Path.of("samples/demo-app");
    static final CallGraph GRAPH = CallGraphBuilder.build(DEMO);

    @Test
    void 컨트롤러_진입점과_인터페이스_구현체를_잇는다() {
        assertThat(GRAPH.node("OrderController#create").endpoint()).isEqualTo("POST /orders");
        assertThat(GRAPH.node("OrderController#get").endpoint()).isEqualTo("GET /orders/{id}");
        assertThat(GRAPH.callersOf("OrderServiceImpl#create")).contains("OrderController#create");
        assertThat(GRAPH.callersOf("OrderMapper#insert")).contains("OrderServiceImpl#create");
        assertThat(GRAPH.callersOf("OrderMapper#findAll@xml")).contains("OrderMapper#findAll");
    }

    @Test
    void 할인_로직이_바뀌면_주문_생성_API_까지_거슬러_올라간다() throws Exception {
        List<FileDiff> files = UnifiedDiffParser.parse(read("10-discount-bug"));
        ImpactResult result = ImpactAnalyzer.analyze(GRAPH, files);

        assertThat(result.changedMethods()).containsExactly("PriceCalculator#discount");
        assertThat(result.paths()).contains(
                "POST /orders → OrderController#create → OrderServiceImpl#create → PriceCalculator#total → PriceCalculator#discount");
        assertThat(result.affectedTypes()).contains("PriceCalculator", "OrderServiceImpl", "OrderController");
    }

    @Test
    void SQL_이_바뀌면_Mapper_인터페이스를_거쳐_목록_API_까지() throws Exception {
        // 04 케이스는 XML·Mapper·Service 를 같이 바꾼다. 바뀐 쪽에서 본 그래프는 원본과 같으므로 원본으로 확인
        List<FileDiff> files = UnifiedDiffParser.parse(read("04-mybatis-dollar"));
        ImpactResult result = ImpactAnalyzer.analyze(GRAPH, files);

        assertThat(result.changedMethods()).contains("OrderMapper#findAll@xml", "OrderServiceImpl#findAll");
        assertThat(result.paths()).anyMatch(p -> p.startsWith("GET /orders → OrderController#list → OrderServiceImpl#findAll"));
    }

    private static String read(String caseId) throws Exception {
        return Files.readString(Path.of("samples/cases", caseId, "change.diff"), StandardCharsets.UTF_8);
    }
}
