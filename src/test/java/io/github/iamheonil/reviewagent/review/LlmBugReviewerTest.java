package io.github.iamheonil.reviewagent.review;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

import io.github.iamheonil.reviewagent.ai.ChatModelRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class LlmBugReviewerTest {

    final List<String> prompts = new ArrayList<>();
    final Deque<String> answers = new ArrayDeque<>();

    LlmBugReviewer reviewer() {
        ChatModel fake = prompt -> {
            prompts.add(prompt.getContents());
            return new ChatResponse(List.of(new Generation(new AssistantMessage(answers.removeFirst()))));
        };
        ChatModelRegistry registry = mock(ChatModelRegistry.class);
        when(registry.client(anyString()))
                .thenAnswer(inv -> ChatClient.builder(fake).defaultSystem(inv.<String>getArgument(0)).build());
        return new LlmBugReviewer(registry);
    }

    @Test
    void 상황과_결과를_말하지_못한_지적은_버리고_줄은_인용으로_바로잡는다() {
        answers.add("""
                {"findings":[
                  {"line":16,"evidence":"Objects.isNull(page) ? 10 : size","trigger":"page 는 있고 size 가 null","result":"size 가 null 로 남는다","fix":"size 를 검사"},
                  {"line":17,"evidence":"x","trigger":"","result":"좋지 않다","fix":"-"}]}
                """);

        List<Finding> found = reviewer().find(CodeViewTest.view(CodeViewTest.SOURCE), null);

        assertThat(found).containsExactly(new Finding("BUG", "src/main/java/a/Page.java", 17,
                "page 는 있고 size 가 null → size 가 null 로 남는다", "size 를 검사"));
        assertThat(prompts.getFirst()).contains("private Integer size;").contains("- " + "        this.size = size == null");
    }

    @Test
    void 다시_물어서_맞다고_한_것만_확인된_것으로_본다() {
        Finding finding = new Finding("BUG", "src/main/java/a/Page.java", 17, "m", "s");
        CodeView view = CodeViewTest.view(CodeViewTest.SOURCE);
        answers.add("{\"real\":true,\"reason\":\"맞다\"}");
        answers.add("{\"real\":false,\"reason\":\"앞에서 막는다\"}");

        LlmBugReviewer reviewer = reviewer();
        assertThat(reviewer.confirm(view, finding, null)).isTrue();
        assertThat(reviewer.confirm(view, finding, null)).isFalse();
        assertThat(prompts.getFirst()).contains("[지적] L17");
    }
}
