package io.github.iamheonil.reviewagent.eval;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import io.github.iamheonil.reviewagent.diff.FileDiff;
import io.github.iamheonil.reviewagent.diff.UnifiedDiffParser;
import io.github.iamheonil.reviewagent.review.StepResults.DiffResult;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 측정 케이스 묶음이 채점할 수 있는 모양인지 확인한다 (모델 없이).
 * 정답 줄(match)이 그 파일의 추가된 줄에 실제로 있어야 하고, 파일 수는 한 번에 점검하는 상한(30개)을 넘지 않아야 한다.
 */
class CaseSetsTest {

    @ParameterizedTest
    @CsvSource({"cases, 10", "cases-holdout, 12", "cases-large, 3", "cases-extra, 20", "cases-modern, 14"})
    void 정답_줄이_추가된_줄에_있다(String set, int expectedCases) throws IOException {
        List<EvalCase> cases = EvalService.loadCases(Path.of("samples", set), JsonMapper.builder().build());
        assertThat(cases).hasSize(expectedCases);
        for (EvalCase c : cases) {
            List<FileDiff> files = UnifiedDiffParser.parse(Files.readString(c.dir().resolve("change.diff"), StandardCharsets.UTF_8));
            assertThat(files.size()).as(c.id() + " 파일 수").isBetween(1, 30);
            DiffResult diff = new DiffResult(files, List.of());
            for (EvalCase.Expected e : c.findings()) {
                assertThat(e.matches().stream().anyMatch(m -> !EvalService.linesMatching(diff, e.path(), m).isEmpty()))
                        .as(c.id() + " " + e.ruleId() + " 정답 줄").isTrue();
            }
            if (c.testsFail()) {
                assertThat(files.stream().anyMatch(f -> !EvalService.linesMatching(diff, f.path(), c.suspect()).isEmpty()))
                        .as(c.id() + " 원인 줄").isTrue();
            }
        }
    }
}
