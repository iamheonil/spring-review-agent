package io.github.iamheonil.reviewagent.review;

import java.util.List;
import java.util.Map;
import java.util.Set;

import io.github.iamheonil.reviewagent.diff.DiffLine;
import io.github.iamheonil.reviewagent.diff.FileDiff;
import io.github.iamheonil.reviewagent.diff.Layer;
import io.github.iamheonil.reviewagent.review.StepResults.VerifiedFindings;
import io.github.iamheonil.reviewagent.rules.Rule;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class CitationVerifierTest {

    static final String PATH = "src/main/java/a/OrderController.java";
    static final FileDiff FILE = new FileDiff(PATH, Layer.CONTROLLER, List.of(
            new DiffLine(10, false, "class A {"),
            new DiffLine(11, true, "  orderMapper.insert(req);")));
    static final Rule CTRL = new Rule("r", "CTRL-001", "t", Set.of("controller"), "b", "s");

    @Test
    void 검색된_규칙과_바뀐_줄을_짚은_지적만_남긴다() {
        List<Finding> findings = List.of(
                new Finding("CTRL-001", PATH, 11, "ok", "fix"),
                new Finding("CTRL-001", PATH, 11, "중복", "fix"),
                new Finding("MADE-UP-9", PATH, 11, "지어낸 규칙", "fix"),
                new Finding("CTRL-001", PATH, 10, "안 바뀐 줄", "fix"),
                new Finding("CTRL-001", "other/File.java", 11, "없는 파일", "fix"));

        VerifiedFindings result = CitationVerifier.verify(findings, List.of(FILE), Map.of(PATH, List.of(CTRL)));

        assertThat(result.kept()).extracting(Finding::message).containsExactly("ok");
        assertThat(result.dropped()).extracting(Finding::message).containsExactly("지어낸 규칙", "안 바뀐 줄", "없는 파일");
    }

    @Test
    void 단서가_있는_규칙은_그_줄이나_앞뒤_한_줄에_단서가_보여야_한다() {
        String path = "a/OrderMapper.xml";
        FileDiff xml = new FileDiff(path, Layer.MAPPER_XML, List.of(
                new DiffLine(20, true, "<select id=\"findAll\">"),
                new DiffLine(21, true, "  SELECT * FROM orders"),
                new DiffLine(22, true, "</select>"),
                new DiffLine(23, true, "<select id=\"count\">SELECT COUNT(id) FROM orders</select>")));
        Rule selectStar = new Rule("r", "SQL-001", "t", Set.of("mapper-xml"), "b", "s", "(?i)select\\s+\\*");

        VerifiedFindings result = CitationVerifier.verify(List.of(
                        new Finding("SQL-001", path, 21, "정확한 줄", "f"),
                        new Finding("SQL-001", path, 22, "한 줄 아래 (허용)", "f"),
                        new Finding("SQL-001", path, 23, "COUNT 는 SELECT * 아님", "f")),
                List.of(xml), Map.of(path, List.of(selectStar)));

        assertThat(result.kept()).extracting(Finding::message).containsExactly("정확한 줄", "한 줄 아래 (허용)");
        assertThat(result.dropped()).extracting(Finding::message).containsExactly("COUNT 는 SELECT * 아님");
    }

    @Test
    void 샘플_규칙의_단서가_정답_줄에는_맞고_엉뚱한_줄에는_안_맞는다() {
        var repo = new io.github.iamheonil.reviewagent.rules.RuleRepository(io.github.iamheonil.reviewagent.routing.ModelRouterTest.props("", ""));
        java.util.function.BiPredicate<String, String> hit = (id, line) ->
                java.util.regex.Pattern.compile(repo.find("spring-common", id).orElseThrow().cue()).matcher(line).find();

        assertThat(hit.test("SEC-001", "ORDER BY ${sort} DESC")).isTrue();
        assertThat(hit.test("SEC-001", "String sql = \"SELECT id FROM t WHERE name = '\" + name;")).isTrue();
        assertThat(hit.test("SEC-001", "return orderMapper.findAll(size, page * size, \"id\");")).isFalse();
        assertThat(hit.test("SEC-002", "private static final String API_KEY = \"demo-pay-secret-0000\";")).isTrue();
        assertThat(hit.test("LOG-001", "log.info(\"login attempt username={} password={}\", username, password);")).isTrue();
        assertThat(hit.test("LOG-001", "return base * 15 / 100;")).isFalse();
        assertThat(hit.test("SQL-001", "SELECT * FROM orders")).isTrue();
        assertThat(hit.test("SQL-001", "long countAll();")).isFalse();
        assertThat(hit.test("SVC-001", "long count();")).isFalse();
        assertThat(hit.test("SQL-002", "    <select id=\"findByProduct\" resultType=\"com.example.shop.review.Review\">")).isTrue();
        assertThat(hit.test("SQL-002", "          FROM reviews")).isTrue();
        assertThat(hit.test("SQL-002", "    List<Review> findByProduct(@Param(\"productCode\") String productCode);"))
                .as("Mapper 인터페이스 선언 줄 (3회차 잘못된 지적)").isFalse();
        assertThat(repo.find("spring-common", "SVC-001").orElseThrow().appliesTo())
                .as("서비스의 @Transactional 은 SVC-001 대상 아님 (3회차 잘못된 지적)").doesNotContain("service");
    }
}
