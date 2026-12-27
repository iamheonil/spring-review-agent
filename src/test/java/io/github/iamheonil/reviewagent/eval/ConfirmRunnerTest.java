package io.github.iamheonil.reviewagent.eval;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;

import io.github.iamheonil.reviewagent.diff.FileDiff;
import io.github.iamheonil.reviewagent.review.BugReviewer;
import io.github.iamheonil.reviewagent.review.CodeView;
import io.github.iamheonil.reviewagent.review.Finding;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

class ConfirmRunnerTest {

    static final Path CLAIMS = Path.of("samples/real-bugs/confirm.json");
    final JsonMapper json = JsonMapper.builder().build();

    @Test
    void 지적_목록은_고칠_때_보는_케이스만_쓴다() throws Exception {
        List<ConfirmRunner.Claim> claims = json.readValue(Files.readString(CLAIMS), new TypeReference<>() { });
        var tune = StreamSupport.stream(json.readTree(Files.readString(Path.of("samples/real-bugs/cases.json"))).spliterator(), false)
                .filter(c -> c.get("split").asString().equals("tune")).map(c -> c.get("id").asString()).collect(Collectors.toSet());
        assertThat(claims).allMatch(c -> tune.contains(c.id()) && List.of("bug", "fixed").contains(c.kind()));
        assertThat(claims.stream().filter(ConfirmRunner.Claim::real).count()).isBetween(10L, claims.size() - 10L);
    }

    @Test
    void 받아_둔_케이스의_지적만_바뀐_코드와_함께_다시_묻는다(@TempDir Path dir) throws Exception {
        Path c = dir.resolve("cases/tune-bug/one");
        Files.createDirectories(c.resolve("after/a"));
        Files.writeString(c.resolve("after/a/A.java"), "class A {\n    int n;\n    void set(int x) {\n        n = x;\n    }\n}\n");
        Files.writeString(c.resolve("change.diff"), """
                diff --git a/a/A.java b/a/A.java
                --- a/a/A.java
                +++ b/a/A.java
                @@ -4,1 +4,1 @@
                -        n = 1;
                +        n = x;
                """);
        Path claims = dir.resolve("claims.json");
        Files.writeString(claims, """
                [{"id":"one","kind":"bug","path":"a/A.java","line":4,"message":"m","real":true},
                 {"id":"other-shard","kind":"bug","path":"a/A.java","line":4,"message":"m","real":false}]
                """);
        List<String> asked = new ArrayList<>();
        BugReviewer fake = new BugReviewer() {
            @Override
            public List<Finding> find(CodeView view, FileDiff part, String model) {
                throw new UnsupportedOperationException();
            }

            @Override
            public boolean confirm(CodeView view, Finding finding, String model) {
                asked.add(view.file().path() + ":" + finding.line() + " " + view.file().lines().size() + " " + view.removed().size());
                return true;
            }
        };

        new ConfirmRunner(fake, json, claims, dir.resolve("cases"), false, null).run(null);

        assertThat(asked).containsExactly("a/A.java:4 6 1");
    }
}
