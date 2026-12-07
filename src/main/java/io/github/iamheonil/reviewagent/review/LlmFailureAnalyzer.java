package io.github.iamheonil.reviewagent.review;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import io.github.iamheonil.reviewagent.diff.FileDiff;
import io.github.iamheonil.reviewagent.impact.ImpactResult;
import io.github.iamheonil.reviewagent.testing.TestRunResult;
import io.github.iamheonil.reviewagent.ai.ChatModelRegistry;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.stereotype.Component;

@Component
public class LlmFailureAnalyzer implements FailureAnalyzer {

    static final String SYSTEM = """
            너는 Java/Spring 개발자다. PR 이후 테스트가 실패했다. [실패]와 [호출 경로]를 보고 [변경 코드] 중 원인이 된 줄을 찾는다.
            - "+" 표시가 있는 줄(이번에 바뀐 줄)만 suspects 로 고른다. 줄 번호는 L 뒤 숫자를 그대로 쓴다.
            - 원인을 모르겠으면 suspects 를 비우고 summary 에 모른다고 쓴다. 지어내지 않는다.
            - summary 와 reason 은 한국어로 짧게 쓴다.
            """;

    private static final int MAX_LINES_PER_FILE = 200;

    private final ChatModelRegistry models;

    public LlmFailureAnalyzer(ChatModelRegistry models) {
        this.models = models;
    }

    @Override
    public FailureAnalysis analyze(List<FileDiff> files, ImpactResult impact, TestRunResult failedRun, String model) {
        return analyze(files, impact, failedRun, model, null);
    }

    @Override
    public FailureAnalysis analyze(List<FileDiff> files, ImpactResult impact, TestRunResult failedRun, String model,
                                   String widerContext) {
        String code = files.stream()
                .map(f -> "### " + f.path() + "\n" + f.numbered(MAX_LINES_PER_FILE))
                .collect(Collectors.joining("\n\n"));
        String prompt = """
                [실패]
                %s

                [실행 출력 끝부분]
                %s

                [호출 경로]
                %s

                [변경 코드]
                %s
                """.formatted(String.join("\n", failedRun.failures()), failedRun.outputTail(),
                String.join("\n", impact.paths()), code);
        if (widerContext != null && !widerContext.isBlank()) {
            // 앞선 분석에서 원인 줄을 못 찾았을 때: 바뀐 줄 주변만으로는 부족하니 파일 전체와 실패한 테스트를 같이 준다
            prompt += """

                    [더 넓은 코드] (앞선 분석에서 원인을 못 찾아 범위를 넓혔다. 여기서도 "+" 줄만 suspects 로 고른다)
                    %s
                    """.formatted(widerContext);
        }

        ChatClient.ChatClientRequestSpec request = models.client(SYSTEM).prompt().user(prompt);
        if (model != null) {
            request = request.options(ChatOptions.builder().model(model));
        }
        Output out = request.call().entity(Output.class);
        if (out == null) {
            return new FailureAnalysis("원인 분석 결과가 비어 있습니다", List.of());
        }
        return verify(files, out);
    }

    /** 바뀐 줄이 아닌 곳을 짚었으면 버린다. */
    static FailureAnalysis verify(List<FileDiff> files, Output out) {
        Map<String, Set<Integer>> added = files.stream()
                .collect(Collectors.toMap(FileDiff::path, FileDiff::addedLineNumbers, (a, b) -> a));
        List<FailureAnalysis.Suspect> suspects = out.suspects() == null ? List.of() : out.suspects().stream()
                .filter(s -> added.getOrDefault(s.path(), Set.of()).contains(s.line()))
                .toList();
        return new FailureAnalysis(out.summary() == null ? "" : out.summary(), suspects);
    }

    record Output(String summary, List<FailureAnalysis.Suspect> suspects) {
    }
}
