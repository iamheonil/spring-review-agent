package io.github.iamheonil.reviewagent.routing;

import java.util.Set;

import io.github.iamheonil.reviewagent.ReviewProperties;
import io.github.iamheonil.reviewagent.diff.FileDiff;
import io.github.iamheonil.reviewagent.diff.Layer;
import org.springframework.stereotype.Component;

/**
 * 파일마다 어떤 모델로 판정할지 고른다.
 * 작게 바뀐 컨트롤러·DTO 같은 파일은 가벼운 모델로 충분하고,
 * 서비스·SQL 처럼 로직이 들어가거나 많이 바뀐 파일은 고성능 모델로 본다.
 */
@Component
public class ModelRouter {

    public enum Tier { DEFAULT, LIGHT, HEAVY }

    /** @param model null 이면 기본 모델 */
    public record Route(Tier tier, String model, String reason) {
    }

    private static final Set<Layer> LOGIC_LAYERS = Set.of(Layer.SERVICE, Layer.REPOSITORY, Layer.MAPPER_XML);

    private final ReviewProperties.Models models;

    public ModelRouter(ReviewProperties properties) {
        this.models = properties.models();
    }

    public boolean enabled() {
        return !models.light().isBlank() && !models.heavy().isBlank();
    }

    public Route routeFor(FileDiff file) {
        if (!enabled()) {
            return new Route(Tier.DEFAULT, null, "라우팅 꺼짐");
        }
        int added = file.addedLineNumbers().size();
        if (LOGIC_LAYERS.contains(file.layer())) {
            return new Route(Tier.HEAVY, models.heavy(), file.layer().key() + " 계층");
        }
        if (added > models.lightMaxLines()) {
            return new Route(Tier.HEAVY, models.heavy(), added + "줄 변경");
        }
        return new Route(Tier.LIGHT, models.light(), added + "줄 변경, " + file.layer().key() + " 계층");
    }

    /** 실패 원인 분석은 여러 파일을 엮어 봐야 해서 늘 고성능 모델. */
    public Route forFailureAnalysis() {
        return enabled() ? new Route(Tier.HEAVY, models.heavy(), "실패 원인 분석") : new Route(Tier.DEFAULT, null, "라우팅 꺼짐");
    }
}
