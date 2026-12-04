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
}
