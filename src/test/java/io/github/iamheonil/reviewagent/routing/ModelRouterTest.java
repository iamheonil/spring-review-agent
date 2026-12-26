package io.github.iamheonil.reviewagent.routing;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import io.github.iamheonil.reviewagent.ReviewProperties;
import io.github.iamheonil.reviewagent.diff.DiffLine;
import io.github.iamheonil.reviewagent.diff.FileDiff;
import io.github.iamheonil.reviewagent.diff.Layer;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

public class ModelRouterTest {

    public static ReviewProperties props(String light, String heavy) {
        return new ReviewProperties("rulesets", "spring-common", Map.of(), 6, 3, Duration.ofSeconds(5), 30, "ws", true, true,
                new ReviewProperties.GitHub("", "", "", ""), new ReviewProperties.Tests("off", Duration.ofMinutes(1), 2, ""),
                new ReviewProperties.Models(light, heavy, 40), new ReviewProperties.Slack("", "", ""), new ReviewProperties.Agent(""));
    }

    static FileDiff file(String path, int addedLines) {
        return new FileDiff(path, Layer.of(path), IntStream.rangeClosed(1, addedLines)
                .mapToObj(i -> new DiffLine(i, true, "x")).toList());
    }

    @Test
    void 작은_컨트롤러_변경은_가벼운_모델_서비스와_큰_변경은_고성능_모델() {
        ModelRouter router = new ModelRouter(props("small", "big"));
        assertThat(router.routeFor(file("a/OrderController.java", 10)).model()).isEqualTo("small");
        assertThat(router.routeFor(file("a/OrderController.java", 41)).model()).isEqualTo("big");
        assertThat(router.routeFor(file("a/OrderServiceImpl.java", 3)).model()).isEqualTo("big");
        assertThat(router.routeFor(file("src/main/resources/mapper/OrderMapper.xml", 2)).model()).isEqualTo("big");
        assertThat(router.forFailureAnalysis().model()).isEqualTo("big");
    }

    @Test
    void 모델을_하나라도_안_정하면_기본_모델() {
        ModelRouter router = new ModelRouter(props("small", ""));
        assertThat(router.routeFor(file("a/OrderServiceImpl.java", 3)).tier()).isEqualTo(ModelRouter.Tier.DEFAULT);
        assertThat(router.routeFor(file("a/OrderServiceImpl.java", 3)).model()).isNull();
        assertThat(List.of(router.forFailureAnalysis().model() == null)).containsExactly(true);
    }
}
