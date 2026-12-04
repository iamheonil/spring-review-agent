package io.github.iamheonil.reviewagent.review;

import java.util.List;

import io.github.iamheonil.reviewagent.diff.DiffLine;
import io.github.iamheonil.reviewagent.diff.FileDiff;
import io.github.iamheonil.reviewagent.diff.Layer;
import org.junit.jupiter.api.Test;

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
}
