package io.github.iamheonil.reviewagent.review;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

class RelatedCodeTest {

    @TempDir Path workspace;

    static final String SERVICE = """
            package a;
            import b.RuleCache;
            class RuleService {
                private RuleCache cache;
                private Unused unused;
                void delete(java.util.List<String> ids, Tag tag) {
                    cache.remove(ids);
                    if (tag.getType() == 0) { return; }
                }
                void other(Page page) { page.next(); }
            }
            """;

    void write(String path, String code) throws IOException {
        Path file = workspace.resolve(path);
        Files.createDirectories(file.getParent());
        Files.writeString(file, code);
    }

    @Test
    void 바뀐_메서드가_부르는_다른_파일의_메서드와_필드만_보여준다() throws IOException {
        write("src/b/RuleCache.java", "package b; class RuleCache {\n    void remove(List<String> names) { }\n    void clear() { }\n}");
        write("src/c/RuleCache.java", "package c; class RuleCache {\n    void remove(int wrong) { }\n}");
        write("src/a/Tag.java", "package a; class Tag {\n    @Schema(title = \"종류\") @NotNull\n    private Byte type;\n    Byte getType() { return type; }\n    private String color;\n}");
        write("src/a/Page.java", "package a; class Page {\n    void next() { }\n}");
        write("src/a/Unused.java", "package a; class Unused {\n    void remove() { }\n}");

        String related = new RelatedCode(workspace).of(SERVICE, Set.of(7));

        assertThat(related).contains("// RuleCache", "void remove(List<String> names)", "// Tag", "@NotNull private Byte type;")
                .doesNotContain("clear", "color", "wrong", "Schema", "getType", "Page", "Unused");
    }

    @Test
    void 코드를_못_받았으면_비워_둔다() {
        assertThat(new RelatedCode(workspace.resolve("missing")).of(SERVICE, Set.of(7))).isEmpty();
        assertThat(new RelatedCode(workspace).of(null, Set.of(7))).isEmpty();
    }
}
