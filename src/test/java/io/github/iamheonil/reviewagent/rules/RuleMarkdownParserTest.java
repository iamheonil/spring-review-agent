package io.github.iamheonil.reviewagent.rules;

import java.util.List;

import io.github.iamheonil.reviewagent.diff.Layer;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class RuleMarkdownParserTest {

    @Test
    void 제목_하나가_규칙_하나가_된다() {
        String md = """
                # 계층
                ## CTRL-001 컨트롤러에는 비즈니스 로직을 두지 않는다
                - 적용: controller
                - 출처: 팀 표준 3.2절

                설명 본문
                ```java
                ## 코드 안의 샵은 제목이 아니다
                ```

                ## sql-001 SELECT * 금지
                - applies: mapper-xml, repository
                - 단서: (?i)select\\s+\\*
                본문2
                """;
        List<Rule> rules = RuleMarkdownParser.parse("team", "01.md", md);

        assertThat(rules).hasSize(2);
        Rule ctrl = rules.getFirst();
        assertThat(ctrl.id()).isEqualTo("CTRL-001");
        assertThat(ctrl.source()).isEqualTo("팀 표준 3.2절");
        assertThat(ctrl.body()).contains("설명 본문").contains("## 코드 안의 샵은 제목이 아니다");
        assertThat(ctrl.appliesTo(Layer.CONTROLLER)).isTrue();
        assertThat(ctrl.appliesTo(Layer.SERVICE)).isFalse();
        Rule javaRule = new Rule("team", "DI-001", "t", java.util.Set.of("java"), "b", "s");
        assertThat(javaRule.appliesTo(Layer.COMPONENT)).as("@Component 같은 일반 클래스도 Java 규칙 대상").isTrue();
        assertThat(javaRule.appliesTo(Layer.MAPPER_XML)).isFalse();

        Rule sql = rules.get(1);
        assertThat(sql.id()).isEqualTo("SQL-001");
        assertThat(sql.source()).isEqualTo("01.md");
        assertThat(sql.appliesTo(Layer.MAPPER_XML)).isTrue();
        assertThat(sql.cue()).isEqualTo("(?i)select\\s+\\*");
        assertThat(ctrl.hasCue()).isFalse();
    }

    @Test
    void 같은_규칙은_같은_문서ID와_해시를_갖는다() {
        Rule a = new Rule("team", "A-1", "t", java.util.Set.of("all"), "b", "s");
        Rule b = new Rule("team", "A-1", "t", java.util.Set.of("all"), "b", "s");
        Rule changed = new Rule("team", "A-1", "t", java.util.Set.of("all"), "b2", "s");
        assertThat(a.documentId()).isEqualTo(b.documentId());
        assertThat(a.contentHash()).isEqualTo(b.contentHash()).isNotEqualTo(changed.contentHash());
    }

    @Test
    void 샘플_규칙_세트를_읽는다() {
        RuleRepository repo = new RuleRepository(io.github.iamheonil.reviewagent.routing.ModelRouterTest.props("", ""));
        List<Rule> rules = repo.rules("spring-common");
        assertThat(rules).hasSizeGreaterThanOrEqualTo(10);
        assertThat(rules).allSatisfy(r -> {
            assertThat(r.body()).isNotBlank();
            assertThat(r.appliesTo()).isNotEmpty();
        });
        assertThat(repo.find("spring-common", "SEC-001")).isPresent();
    }
}
