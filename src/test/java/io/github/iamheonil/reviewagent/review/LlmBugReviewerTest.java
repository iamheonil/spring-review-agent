package io.github.iamheonil.reviewagent.review;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

import io.github.iamheonil.reviewagent.ai.ChatModelRegistry;
import io.github.iamheonil.reviewagent.diff.DiffLine;
import io.github.iamheonil.reviewagent.diff.FileDiff;
import io.github.iamheonil.reviewagent.diff.Layer;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class LlmBugReviewerTest {

    static final CodeView VIEW = CodeViewTest.view(CodeViewTest.SOURCE);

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

        answers.add("{\"findings\":[]}");

        List<Finding> found = reviewer().find(VIEW, VIEW.file(), null);

        assertThat(found).containsExactly(new Finding("BUG", "src/main/java/a/Page.java", 17,
                "page 는 있고 size 가 null → size 가 null 로 남는다", "size 를 검사"));
        assertThat(prompts.getFirst()).contains("private Integer size;").contains("- " + "        this.size = size == null");
    }

    @Test
    void 두_번_중_한_번이_실패해도_찾은_것은_남기고_찾은_게_없으면_실패로_알린다() {
        String one = "{\"findings\":[{\"line\":17,\"evidence\":\"x\",\"trigger\":\"t\",\"result\":\"r\",\"fix\":\"f\"}]}";
        answers.addAll(List.of(one, "", ""));
        assertThat(reviewer().find(VIEW, VIEW.file(), null)).hasSize(1);

        answers.addAll(List.of("{\"findings\":[]}", "", ""));
        assertThatThrownBy(() -> reviewer().find(VIEW, VIEW.file(), null)).hasMessageContaining("JSON 으로 읽지 못함");
    }

    @Test
    void 코드를_조금_다르게_옮겨_적거나_줄을_틀려도_바뀐_줄에_맞춘다() {
        FileDiff file = new FileDiff("a/A.java", Layer.SERVICE, List.of(
                new DiffLine(10, false, "    void delete(List<String> ids) {"),
                new DiffLine(11, true, "        mapper.delete(ids);"),
                new DiffLine(12, true, "        runAfterCommit(() -> cache.removeRulesFromCache(ids));"),
                new DiffLine(13, false, "    }"),
                new DiffLine(30, false, "    int far;")));
        assertThat(LlmBugReviewer.pinLine(file, 10, "cache.removeRulesFromCache(ids);")).as("괄호를 빼먹음").isEqualTo(12);
        assertThat(LlmBugReviewer.pinLine(file, 40, "mapper.delete(ids);\n    cache.x();")).as("여러 줄 인용은 첫 줄로").isEqualTo(11);
        assertThat(LlmBugReviewer.pinLine(file, 13, "전혀 다른 말입니다")).as("가까운 바뀐 줄").isEqualTo(12);
        assertThat(LlmBugReviewer.pinLine(file, 30, "int far;")).as("멀면 그대로 두고 뒤에서 거른다").isEqualTo(30);
    }

    @Test
    void 맞다고_하고_반박할_점도_없는_것만_확인된_것으로_본다() {
        Finding finding = new Finding("BUG", "src/main/java/a/Page.java", 17, "m", "s");
        String real = "{\"real\":true,\"nullOf\":\"\",\"reason\":\"맞다\"}";
        answers.addAll(List.of(
                real, "{\"objection\":\"NONE\",\"reason\":\"고쳐야 한다\"}",
                "{\"real\":false,\"nullOf\":\"\",\"reason\":\"앞에서 막는다\"}",
                real, "{\"objection\":\"INTENDED\",\"reason\":\"일부러 그렇게 했다\"}"));

        LlmBugReviewer reviewer = reviewer();
        assertThat(reviewer.confirm(VIEW, finding, null)).isTrue();
        assertThat(reviewer.confirm(VIEW, finding, null)).isFalse();
        assertThat(reviewer.confirm(VIEW, finding, null)).as("의도한 동작").isFalse();
        assertThat(prompts.getFirst()).contains("[지적] L17");
        assertThat(answers).isEmpty();
    }

    @Test
    void 인자가_null_일_거라는_지적은_코드에_null_을_생각한_흔적이_있을_때만_남긴다() {
        FileDiff file = new FileDiff("a/A.java", Layer.SERVICE, List.of(
                new DiffLine(1, false, "    void send(final Alert alert, List<String> ids, Integer size, Metrics metrics) {"),
                new DiffLine(2, true, "        format(alert.getDate());"),
                new DiffLine(3, true, "        if (metrics == null) {")));
        assertThat(LlmBugReviewer.guessedNull(file, "alert")).isTrue();
        assertThat(LlmBugReviewer.guessedNull(file, "ids")).isTrue();
        assertThat(LlmBugReviewer.guessedNull(file, "size")).as("박싱 타입").isFalse();
        assertThat(LlmBugReviewer.guessedNull(file, "metrics")).as("null 을 검사한다").isFalse();
        assertThat(LlmBugReviewer.guessedNull(file, "alert.getDate()")).as("getter").isFalse();
        assertThat(LlmBugReviewer.guessedNull(file, "")).as("null 과 상관없는 지적").isFalse();
    }

    @Test
    void 다른_메서드의_인자_이름과_같다고_해서_인자_가정으로_보지_않는다() {
        FileDiff file = new FileDiff("a/Log.java", Layer.SERVICE, List.of(
                new DiffLine(1, true, "    Log(LogEntity e) {"),
                new DiffLine(2, true, "        this.handleTime = format(e.getHandleTime());"),
                new DiffLine(3, true, "    }"),
                new DiffLine(4, true, "    void setHandleTime(Date handleTime) {"),
                new DiffLine(5, true, "    }")));
        CodeView view = new CodeView(file, List.of(new int[]{1, 3}, new int[]{4, 5}), List.of(), "");
        answers.addAll(List.of("{\"real\":true,\"nullOf\":\"handleTime\",\"reason\":\"r\"}", "{\"objection\":\"NONE\",\"reason\":\"r\"}"));
        assertThat(reviewer().confirm(view, new Finding("BUG", "a/Log.java", 2, "m", "s"), null)).isTrue();

        answers.add("{\"real\":true,\"nullOf\":\"e\",\"reason\":\"r\"}");
        assertThat(reviewer().confirm(view, new Finding("BUG", "a/Log.java", 2, "m", "s"), null)).isFalse();
    }
}
