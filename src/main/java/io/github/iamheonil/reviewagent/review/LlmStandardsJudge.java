package io.github.iamheonil.reviewagent.review;

import java.util.List;
import java.util.stream.Collectors;

import io.github.iamheonil.reviewagent.diff.FileDiff;
import io.github.iamheonil.reviewagent.rules.Rule;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.converter.BeanOutputConverter;
import org.springframework.stereotype.Component;

/**
 * LLM 으로 판정한다. 모델에는 바뀐 코드와 검색된 규칙만 주고,
 * 그 밖의 지식으로 지적하지 말라고 못 박는다. (지어낸 규칙은 {@link CitationVerifier} 가 한 번 더 거른다)
 */
@Component
public class LlmStandardsJudge implements StandardsJudge {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(LlmStandardsJudge.class);

    static final String SYSTEM = """
            너는 Java/Spring 코드 리뷰어다. 아래 [규칙] 목록에 있는 규칙만 근거로, [변경 코드]가 규칙을 어긴 곳을 찾는다.
            - [규칙]에 없는 일반 상식, 취향, 다른 표준으로는 지적하지 않는다.
            - "+" 표시가 있는 줄(이번에 바뀐 줄)만 지적한다. 줄 번호는 L 뒤의 숫자를 그대로 쓴다.
            - 확실하지 않으면 지적하지 않는다. 위반이 없으면 findings 를 빈 배열로 둔다.
            - message 와 suggestion 은 한국어로 짧게 쓴다.
            """;

    private static final int MAX_LINES = 400;

    private final ChatClient chatClient;

    public LlmStandardsJudge(ChatClient.Builder builder) {
        this.chatClient = builder.defaultSystem(SYSTEM).build();
    }

    @Override
    public List<Finding> judge(FileDiff file, List<Rule> candidateRules, String model) {
        if (candidateRules.isEmpty()) {
            return List.of();
        }
        BeanOutputConverter<Output> converter = new BeanOutputConverter<>(Output.class);
        ChatClient.ChatClientRequestSpec request = chatClient.prompt()
                .user(userPrompt(file, candidateRules) + "\n" + converter.getFormat());
        if (model != null) {
            request = request.options(ChatOptions.builder().model(model));
        }
        String raw = request.call().content();
        log.debug("판정 원본 응답 {} (규칙 {}개, 모델 {}): {}", file.path(), candidateRules.size(), model, raw);
        Output output;
        try {
            output = raw == null || raw.isBlank() ? null : converter.convert(raw);
        } catch (RuntimeException e) {
            // 작은 모델은 JSON 형식을 자주 어긴다. 원본을 남겨야 원인을 볼 수 있다
            throw new IllegalStateException("모델 응답을 JSON 으로 읽지 못함: " + abbreviate(raw), e);
        }
        if (output == null || output.findings() == null) {
            return List.of();
        }
        return output.findings().stream()
                .map(f -> new Finding(f.ruleId(), file.path(), f.line(), f.message(), f.suggestion()))
                .toList();
    }

    private static String abbreviate(String s) {
        if (s == null) {
            return "null";
        }
        String one = s.replace('\n', ' ');
        return one.length() > 300 ? one.substring(0, 300) + "..." : one;
    }

    static String userPrompt(FileDiff file, List<Rule> rules) {
        String ruleText = rules.stream()
                .map(r -> "### " + r.id() + " " + r.title() + "\n" + r.body())
                .collect(Collectors.joining("\n\n"));
        return """
                [규칙]
                %s

                [변경 코드] %s (계층: %s)
                %s
                """.formatted(ruleText, file.path(), file.layer().key(), file.numbered(MAX_LINES));
    }

    /** 모델이 채울 JSON 형태. 파일 경로는 모델이 틀릴 수 있어 받지 않고 코드에서 넣는다. */
    record Output(List<Item> findings) {
        record Item(String ruleId, int line, String message, String suggestion) {
        }
    }
}
