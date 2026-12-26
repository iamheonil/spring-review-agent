package io.github.iamheonil.reviewagent.rules;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import io.github.iamheonil.reviewagent.ReviewProperties;
import io.github.iamheonil.reviewagent.diff.DiffLine;
import io.github.iamheonil.reviewagent.diff.FileDiff;
import io.github.iamheonil.reviewagent.diff.Layer;
import org.junit.jupiter.api.Test;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 샘플 규칙 세트(rulesets/spring-common)로 후보 고르기를 확인한다. 벡터 검색은 가짜로 바꾼다. */
class RuleRetrieverTest {

    final RuleRepository rules = new RuleRepository(new ReviewProperties("rulesets", "spring-common", Map.of(), 6, 3,
            Duration.ofSeconds(5), 30, "ws", true, true, new ReviewProperties.GitHub("", "", "", ""),
            new ReviewProperties.Tests("off", Duration.ofMinutes(1), 2, ""), new ReviewProperties.Models("", "", 40),
            new ReviewProperties.Slack("", "", ""), new ReviewProperties.Agent("")));
    final VectorStore vectors = mock(VectorStore.class);
    final List<String> queries = new ArrayList<>();

    static Document hit(String ruleId) {
        return new Document("x", Map.of("ruleId", ruleId));
    }

    static FileDiff file(Layer layer, String... added) {
        return new FileDiff("a/X." + (layer == Layer.MAPPER_XML ? "xml" : "java"), layer,
                IntStream.range(0, added.length).mapToObj(i -> new DiffLine(i + 1, true, added[i])).toList());
    }

    @Test
    void 단서가_바뀐_줄에_보이면_검색에_안_걸려도_후보에_넣는다() {
        when(vectors.similaritySearch(any(SearchRequest.class))).thenReturn(List.of(hit("LOG-001")));
        FileDiff xml = file(Layer.MAPPER_XML, "<select id=\"find\">", "  SELECT id FROM products WHERE code = '${code}'", "</select>");

        List<String> ids = new RuleRetriever(vectors, rules).retrieve("spring-common", xml, 6).stream().map(Rule::id).toList();

        assertThat(ids).contains("SEC-001", "SQL-002");
        assertThat(ids).as("계층이 안 맞는 규칙은 단서가 보여도 빼고, 검색 결과도 계층으로 거른다")
                .doesNotContain("LOG-001", "CTRL-001");
    }

    @Test
    void 긴_변경은_조각마다_검색해서_뒤쪽_규칙도_후보에_든다() {
        when(vectors.similaritySearch(any(SearchRequest.class))).thenAnswer(inv -> {
            String q = inv.<SearchRequest>getArgument(0).getQuery();
            queries.add(q);
            return q.contains("restTemplate") ? List.of(hit("HTTP-001")) : List.of(hit("DI-001"));
        });
        String[] lines = new String[400];
        for (int i = 0; i < lines.length; i++) {
            lines[i] = i == 390 ? "        return restTemplate.getForObject(url, String.class);" : "        int value" + i + " = compute(" + i + ");";
        }

        List<String> ids = new RuleRetriever(vectors, rules).retrieve("spring-common", file(Layer.SERVICE, lines), 6)
                .stream().map(Rule::id).toList();

        assertThat(queries.size()).isGreaterThan(1);
        assertThat(queries).allSatisfy(q -> assertThat(q.length()).isLessThan(RuleRetriever.MAX_QUERY_CHARS + 100));
        assertThat(ids).contains("DI-001", "HTTP-001");
    }

    @Test
    void 조각_나누기() {
        assertThat(RuleRetriever.chunks("짧은 코드")).containsExactly("짧은 코드");
        assertThat(RuleRetriever.chunks("")).containsExactly("");
        String longLine = "x".repeat(5000);
        assertThat(RuleRetriever.chunks(longLine)).singleElement().satisfies(c -> assertThat(c).hasSize(RuleRetriever.MAX_QUERY_CHARS));
        String many = String.join("\n", IntStream.range(0, 5000).mapToObj(i -> "line " + i).toList());
        List<String> picked = RuleRetriever.chunks(many);
        assertThat(picked).hasSize(RuleRetriever.MAX_QUERIES);
        assertThat(picked.getFirst()).startsWith("line 0\n");
        assertThat(picked.getLast()).as("너무 많으면 끝부분도 고른다").endsWith("line 4999");
    }
}
