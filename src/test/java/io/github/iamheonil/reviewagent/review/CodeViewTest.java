package io.github.iamheonil.reviewagent.review;

import java.util.List;

import io.github.iamheonil.reviewagent.diff.DiffLine;
import io.github.iamheonil.reviewagent.diff.FileDiff;
import io.github.iamheonil.reviewagent.diff.UnifiedDiffParser;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class CodeViewTest {

    static final String SOURCE = """
            package a;

            import java.util.Objects;

            public class Page {
                private Integer size;

                void other() {
                    System.gc();
                }

                void set(Integer page, Integer size) {
                    int a = 1;
                    int b = 2;
                    int c = 3;
                    int d = 4;
                    this.size = Objects.isNull(page) ? 10 : size;
                }
            }
            """;
    static final String DIFF = """
            diff --git a/src/main/java/a/Page.java b/src/main/java/a/Page.java
            --- a/src/main/java/a/Page.java
            +++ b/src/main/java/a/Page.java
            @@ -16,3 +16,3 @@
                     int d = 4;
            -        this.size = size == null ? 10 : size;
            +        this.size = Objects.isNull(page) ? 10 : size;
                 }
            """;

    static CodeView view(String source) {
        FileDiff file = UnifiedDiffParser.parse(DIFF).getFirst();
        List<DiffLine> removed = UnifiedDiffParser.removedLines(DIFF).get(file.path());
        return CodeView.of(file, source, removed);
    }

    @Test
    void 바뀐_메서드_전체와_필드를_보여주고_상관없는_메서드는_뺀다() {
        String code = CodeView.render(view(SOURCE).file(), view(SOURCE).removed());
        assertThat(code).contains("private Integer size;")
                .contains("void set(Integer page, Integer size)")
                .contains("L17 +         this.size = Objects.isNull(page) ? 10 : size;")
                .contains("...")
                .doesNotContain("System.gc()");
    }

    @Test
    void 지워진_줄을_바뀐_자리에_끼워_보여준다() {
        String code = CodeView.render(view(SOURCE).file(), view(SOURCE).removed());
        assertThat(code.indexOf("- " + "        this.size = size == null")).isPositive()
                .isLessThan(code.indexOf("L17 +"));
    }

    @Test
    void 코드를_못_받았으면_Diff_만_보여준다() {
        assertThat(view(null).file().lines()).hasSize(3);
    }

    @Test
    void 자바로_읽지_못해도_바뀐_줄_주변을_보여준다() {
        String broken = SOURCE.replace("public class Page {", "이건 자바가 아님 {{{");
        assertThat(CodeView.render(view(broken).file(), List.of())).contains("L17 +");
    }
}
