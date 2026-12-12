package io.github.iamheonil.reviewagent.review;

import java.util.List;
import java.util.stream.Collectors;

import io.github.iamheonil.reviewagent.diff.FileDiff;
import io.github.iamheonil.reviewagent.rules.Rule;
import io.github.iamheonil.reviewagent.ai.ChatModelRegistry;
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
            - 그 줄의 코드가 규칙 본문에 적힌 행동을 "직접" 하고 있을 때만 지적한다. 메서드 선언·인터페이스 시그니처처럼 행동이 없는 줄은 지적하지 않는다.
            - evidence 에는 위반한 코드를 그 줄에서 그대로 복사해 넣는다. 복사할 코드가 없으면 지적하지 않는다.
            - 확실하지 않으면 지적하지 않는다. 대부분의 변경은 위반이 없다. 위반이 없으면 findings 를 빈 배열로 둔다.
            - message 와 suggestion 은 한국어로 짧게 쓴다.
            """;

    private static final int MAX_LINES = 400;
    /** JSON 을 못 읽으면 형식을 다시 알려 주고 한 번 더 묻는다 (3회차 h05 처럼 답이 있는데 형식만 틀린 경우) */
    static final int MAX_ATTEMPTS = 2;
    static final String RETRY_HINT = """

            [주의] 앞선 답은 JSON 으로 읽을 수 없었다. 설명이나 코드 블록 없이 위 형식의 JSON 객체 하나만 답한다.
            위반이 없으면 {"findings": []} 로 답한다.
            """;

    private final ChatModelRegistry models;

    public LlmStandardsJudge(ChatModelRegistry models) {
        this.models = models;
    }

    @Override
    public List<Finding> judge(FileDiff file, List<Rule> candidateRules, String model) {
        if (candidateRules.isEmpty()) {
            return List.of();
        }
        BeanOutputConverter<Output> converter = new BeanOutputConverter<>(Output.class);
        String prompt = userPrompt(file, candidateRules) + "\n" + converter.getFormat();
        Output output = null;
        String raw = null;
        for (int attempt = 1; ; attempt++) {
            ChatClient.ChatClientRequestSpec request = models.client(SYSTEM).prompt()
                    .user(attempt == 1 ? prompt : prompt + RETRY_HINT);
            if (model != null) {
                request = request.options(ChatOptions.builder().model(model));
            }
            raw = request.call().content();
            log.debug("판정 원본 응답 {} (규칙 {}개, 모델 {}, {}번째): {}", file.path(), candidateRules.size(), model, attempt, raw);
            try {
                output = parse(converter, raw);
                break;
            } catch (RuntimeException e) {
                if (attempt >= MAX_ATTEMPTS) {
                    // 작은 모델은 JSON 형식을 자주 어긴다. 원본을 남겨야 원인을 볼 수 있다
                    throw new IllegalStateException("모델 응답을 JSON 으로 읽지 못함: " + abbreviate(raw), e);
                }
                log.info("판정 응답을 JSON 으로 읽지 못해 형식을 다시 알려 주고 한 번 더 묻습니다 ({}): {}", file.path(), abbreviate(raw));
            }
        }
        if (output == null || output.findings() == null) {
            return List.of();
        }
        return output.findings().stream()
                .map(f -> new Finding(f.ruleId(), file.path(), correctLine(file, f.line(), f.evidence()), f.message(), f.suggestion()))
                .toList();
    }

    /** 그대로 읽어 보고, 안 되면 앞뒤 설명을 떼고 첫 '{' 부터 마지막 '}' 까지만 읽는다. 빈 답은 지적 없음. */
    static Output parse(BeanOutputConverter<Output> converter, String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return converter.convert(raw);
        } catch (RuntimeException first) {
            String json = extractJson(raw);
            if (json == null || json.equals(raw.trim())) {
                throw first;
            }
            return converter.convert(json);
        }
    }

    static String extractJson(String raw) {
        int start = raw.indexOf('{');
        int end = raw.lastIndexOf('}');
        return start >= 0 && end > start ? raw.substring(start, end + 1) : null;
    }

    /**
     * 작은 모델은 줄 번호를 한두 줄 틀리게 쓰는 일이 잦다.
     * 인용한 코드(evidence)가 적힌 줄에 없고, 바뀐 줄 중 딱 한 곳에만 있으면 그 줄로 고친다.
     */
    static int correctLine(FileDiff file, int line, String evidence) {
        if (evidence == null || evidence.isBlank()) {
            return line;
        }
        String needle = normalize(evidence);
        if (needle.length() < 4) {
            return line;
        }
        List<Integer> hits = file.lines().stream()
                .filter(l -> l.added() && normalize(l.content()).contains(needle))
                .map(l -> l.lineNumber())
                .toList();
        if (hits.contains(line) || hits.size() != 1) {
            return line;
        }
        return hits.getFirst();
    }

    private static String normalize(String s) {
        return s.replaceAll("\\s+", " ").trim();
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
        record Item(String ruleId, int line, String evidence, String message, String suggestion) {
        }
    }
}
