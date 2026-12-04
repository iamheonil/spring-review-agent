package io.github.iamheonil.reviewagent.review;

import java.util.stream.Collectors;

import io.github.iamheonil.reviewagent.diff.FileDiff;
import io.github.iamheonil.reviewagent.rules.Rule;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import io.github.iamheonil.reviewagent.ai.ChatModelRegistry;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.converter.BeanOutputConverter;
import org.springframework.stereotype.Component;

/**
 * 판정과 다른 질문으로 한 번 더 묻는다. "이 줄이 이 규칙을 어겼나?" 하나만 보게 해서
 * 여러 규칙을 한꺼번에 볼 때 생기는 엉뚱한 규칙 갖다 붙이기를 거른다.
 */
@Component
public class LlmFindingChecker implements FindingChecker {

    private static final Logger log = LoggerFactory.getLogger(LlmFindingChecker.class);
    private static final int CONTEXT = 8;

    static final String SYSTEM = """
            너는 깐깐한 Java/Spring 코드 리뷰어다. 다른 리뷰어가 낸 지적이 맞는지 확인한다.
            [규칙] 하나와 [코드] 일부, [지적]을 보고, [대상 줄]의 코드가 규칙 본문에 적힌 행동을 직접 하고 있으면 violates=true, 아니면 false.
            - 규칙 제목만 보고 판단하지 말고 본문의 조건을 확인한다.
            - 메서드 선언, 인터페이스 시그니처, 다른 계층으로 위임만 하는 호출은 위반이 아니다.
            - 애매하면 false.
            """;

    private final ChatModelRegistry models;

    public LlmFindingChecker(ChatModelRegistry models) {
        this.models = models;
    }

    @Override
    public boolean confirm(FileDiff file, Rule rule, Finding finding, String model) {
        BeanOutputConverter<Verdict> converter = new BeanOutputConverter<>(Verdict.class);
        String code = file.lines().stream()
                .filter(l -> Math.abs(l.lineNumber() - finding.line()) <= CONTEXT)
                .map(l -> (l.lineNumber() == finding.line() ? ">> " : "   ") + "L" + l.lineNumber() + " " + l.content())
                .collect(Collectors.joining("\n"));
        String prompt = """
                [규칙] %s %s
                %s

                [코드] %s (">>" 가 대상 줄)
                %s

                [지적] L%d: %s

                %s
                """.formatted(rule.id(), rule.title(), rule.body(), file.path(), code, finding.line(), finding.message(),
                converter.getFormat());
        ChatClient.ChatClientRequestSpec request = models.client(SYSTEM).prompt().user(prompt);
        if (model != null) {
            request = request.options(ChatOptions.builder().model(model));
        }
        String raw = request.call().content();
        log.debug("재확인 원본 응답 {}:{} {}: {}", file.path(), finding.line(), rule.id(), raw);
        try {
            Verdict v = converter.convert(raw);
            return v != null && v.violates();
        } catch (RuntimeException e) {
            log.warn("재확인 응답을 읽지 못해 지적을 뺌 {}:{} {}", file.path(), finding.line(), rule.id());
            return false;
        }
    }

    record Verdict(boolean violates, String reason) {
    }
}
