package io.github.iamheonil.reviewagent.review;

import java.util.List;

import io.github.iamheonil.reviewagent.diff.DiffLine;
import io.github.iamheonil.reviewagent.diff.FileDiff;
import io.github.iamheonil.reviewagent.diff.Layer;
import org.junit.jupiter.api.Test;
import org.springframework.ai.converter.BeanOutputConverter;

import static org.assertj.core.api.Assertions.assertThat;

class LlmStandardsJudgeTest {

    static final FileDiff FILE = new FileDiff("a/OrderController.java", Layer.CONTROLLER, List.of(
            new DiffLine(18, false, "    private final OrderService orderService;"),
            new DiffLine(19, true, "    private final OrderMapper orderMapper;"),
            new DiffLine(33, true, "        Order order = orderMapper.findById(id);"),
            new DiffLine(34, true, "        return OrderResponse.from(order);")));

    @Test
    void 인용한_코드가_다른_바뀐_줄_한_곳에만_있으면_그_줄로_고친다() {
        assertThat(LlmStandardsJudge.correctLine(FILE, 34, "orderMapper.findById(id)")).isEqualTo(33);
        assertThat(LlmStandardsJudge.correctLine(FILE, 33, "orderMapper.findById(id)")).isEqualTo(33);
    }

    @Test
    void 인용이_없거나_여러_곳이거나_못_찾으면_그대로() {
        assertThat(LlmStandardsJudge.correctLine(FILE, 34, null)).isEqualTo(34);
        assertThat(LlmStandardsJudge.correctLine(FILE, 34, "orderMapper")).isEqualTo(34);   // 19, 33 두 곳
        assertThat(LlmStandardsJudge.correctLine(FILE, 34, "없는 코드")).isEqualTo(34);
        assertThat(LlmStandardsJudge.correctLine(FILE, 18, "private final OrderService")).as("문맥 줄은 대상 아님").isEqualTo(18);
    }

    @Test
    void 앞뒤에_설명이_붙은_JSON_도_읽는다() {
        var converter = new BeanOutputConverter<>(LlmStandardsJudge.Output.class);
        String raw = "검토 결과입니다.\n{\"findings\":[{\"ruleId\":\"CTRL-001\",\"line\":33,\"evidence\":\"orderMapper.findById(id)\","
                + "\"message\":\"m\",\"suggestion\":\"s\"}]}\n이상입니다.";
        LlmStandardsJudge.Output out = LlmStandardsJudge.parse(converter, raw);
        assertThat(out.findings()).singleElement().satisfies(f -> assertThat(f.ruleId()).isEqualTo("CTRL-001"));
        assertThat(LlmStandardsJudge.parse(converter, "  ")).isNull();
    }

    @Test
    void JSON_이_아예_없으면_실패시킨다() {
        var converter = new BeanOutputConverter<>(LlmStandardsJudge.Output.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> LlmStandardsJudge.parse(converter, "위반 없음"))
                .isInstanceOf(RuntimeException.class);
    }

    @Test
    void 형식이_틀린_답이_오면_형식을_다시_알려_주고_한_번_더_묻는다() {
        java.util.List<String> prompts = new java.util.ArrayList<>();
        java.util.Deque<String> answers = new java.util.ArrayDeque<>(List.of(
                "CTRL-001 위반이 있습니다 (33번 줄)",
                "{\"findings\":[{\"ruleId\":\"CTRL-001\",\"line\":33,\"evidence\":\"orderMapper.findById(id)\",\"message\":\"m\",\"suggestion\":\"s\"}]}"));
        org.springframework.ai.chat.model.ChatModel fake = prompt -> {
            prompts.add(prompt.getContents());
            return new org.springframework.ai.chat.model.ChatResponse(List.of(new org.springframework.ai.chat.model.Generation(
                    new org.springframework.ai.chat.messages.AssistantMessage(answers.removeFirst()))));
        };
        var registry = org.mockito.Mockito.mock(io.github.iamheonil.reviewagent.ai.ChatModelRegistry.class);
        org.mockito.Mockito.when(registry.client(org.mockito.ArgumentMatchers.anyString()))
                .thenAnswer(inv -> org.springframework.ai.chat.client.ChatClient.builder(fake).defaultSystem(inv.<String>getArgument(0)).build());
        var rule = new io.github.iamheonil.reviewagent.rules.Rule("spring-common", "CTRL-001", "컨트롤러에는 비즈니스 로직을 두지 않는다",
                java.util.Set.of("controller"), "본문", "출처");

        List<Finding> found = new LlmStandardsJudge(registry).judge(FILE, List.of(rule), null);

        assertThat(found).singleElement().satisfies(f -> assertThat(f.line()).isEqualTo(33));
        assertThat(prompts).hasSize(2);
        assertThat(prompts.get(1)).contains("JSON 으로 읽을 수 없었다");
    }
}
