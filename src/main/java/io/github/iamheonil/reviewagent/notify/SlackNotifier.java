package io.github.iamheonil.reviewagent.notify;

import java.util.Map;

import io.github.iamheonil.reviewagent.ReviewProperties;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/** 리뷰가 끝나면 Slack 에 요약과 PR 링크를 보낸다. 승인(머지)은 사람이 PR 에서 한다. */
@Component
public class SlackNotifier {

    private final RestClient rest;
    private final String webhookUrl;

    public SlackNotifier(RestClient.Builder builder, ReviewProperties properties) {
        this.rest = builder.clone().build();
        this.webhookUrl = properties.slack().webhookUrl();
    }

    public boolean enabled() {
        return !webhookUrl.isBlank();
    }

    public void send(String text) {
        rest.post().uri(webhookUrl).body(Map.of("text", text)).retrieve().toBodilessEntity();
    }
}
