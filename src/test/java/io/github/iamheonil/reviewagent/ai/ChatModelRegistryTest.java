package io.github.iamheonil.reviewagent.ai;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.chat.prompt.ChatOptions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 실제 API 대신 가짜 HTTP 서버를 띄워, 설정값(키·주소·모델)대로 요청이 나가는지 확인한다.
 * 최신 Claude 모델은 temperature 를 보내면 400 이라 요청에 없어야 한다.
 */
class ChatModelRegistryTest {

    HttpServer server;
    final List<Captured> requests = new ArrayList<>();
    volatile String responseBody = "{}";
    volatile long chatDelayMs;

    record Captured(String path, String authorization, String apiKeyHeader, String googKey, String body) {
    }

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            requests.add(new Captured(exchange.getRequestURI().getPath(),
                    exchange.getRequestHeaders().getFirst("Authorization"),
                    exchange.getRequestHeaders().getFirst("x-api-key"),
                    exchange.getRequestHeaders().getFirst("x-goog-api-key"), body));
            if (chatDelayMs > 0 && exchange.getRequestURI().getPath().endsWith("/chat")) {
                try {
                    Thread.sleep(chatDelayMs);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            String path = exchange.getRequestURI().getPath();
            String reply = path.equals("/api/tags") || path.equals("/api/show")
                    ? "{\"models\":[{\"name\":\"qwen2.5-coder:7b\",\"model\":\"qwen2.5-coder:7b\"}]}"
                    : responseBody;
            byte[] out = reply.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, out.length);
            exchange.getResponseBody().write(out);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    static AiSettings settings(AiProvider provider, String url) {
        return new AiSettings(provider, url, "qwen2.5-coder:7b",
                "sk-ant-test", url, "claude-opus-5-5",
                "sk-openai-test", url + "/v1", "gpt-6.2-sol",
                "AIza-gemini-test", url, "gemini-3.8-flash", "", "");
    }

    @Test
    void 로컬_Ollama가_CPU라_답이_10초_넘게_걸려도_기다린다() {
        // 2026-12-07 GPU 없는 노트북에서 첫 판정 호출이 ReadTimeoutException 으로 끊겼다.
        // 클래스패스에 reactor-netty 가 들어오면서 RestClient 기본 읽기 대기(10초)가 걸렸던 것
        responseBody = """
                {"model":"qwen2.5-coder:7b","created_at":"2026-12-07T00:00:00Z",
                 "message":{"role":"assistant","content":"OK"},"done":true}
                """;
        chatDelayMs = 12_000;
        var model = ChatModelRegistry.build(settings(AiProvider.OLLAMA, baseUrl()));
        String answer = ChatClient.builder(model).build().prompt().user("hi").call().content();
        assertThat(answer).isEqualTo("OK");
        assertThat(requests).filteredOn(r -> r.path().equals("/api/chat")).singleElement().satisfies(r ->
                assertThat(r.body()).as("안 보내면 4,096 토큰에서 앞부분이 잘린다").contains("\"num_ctx\":16384").contains("\"num_predict\":5000"));
    }

    @Test
    void 다시_물을_때_주는_temperature_는_로컬_모델에만_넘긴다() {
        var prompt = new Prompt("hi", ChatOptions.builder().temperature(0.7).build());
        for (AiProvider provider : List.of(AiProvider.OLLAMA, AiProvider.ANTHROPIC)) {
            AiSettings s = settings(provider, baseUrl());
            var options = KeyPool.adapt(prompt, ChatModelRegistry.build(s), new KeyPool.Entry("a", "a", s, true, true, null), null).getOptions();
            assertThat(options.getTemperature()).as(provider.name()).isEqualTo(provider == AiProvider.OLLAMA ? 0.7 : null);
            assertThat(options.getModel()).isEqualTo(s.activeModel());
        }
    }

    @Test
    void Claude_설정이면_Messages_API로_키와_모델을_보내고_temperature는_보내지_않는다() {
        responseBody = """
                {"id":"msg_1","type":"message","role":"assistant","model":"claude-opus-5-5",
                 "content":[{"type":"text","text":"OK"}],"stop_reason":"end_turn","stop_sequence":null,
                 "usage":{"input_tokens":5,"output_tokens":1}}
                """;
        var model = ChatModelRegistry.build(settings(AiProvider.ANTHROPIC, baseUrl()));
        String answer = ChatClient.builder(model).build().prompt().user("hi").call().content();

        assertThat(answer).isEqualTo("OK");
        Captured req = requests.getLast();
        assertThat(req.path()).isEqualTo("/v1/messages");
        // SDK 버전에 따라 x-api-key 또는 Authorization: Bearer 로 보낸다. 어느 쪽이든 설정한 키여야 한다
        assertThat(req.apiKeyHeader() != null ? req.apiKeyHeader() : req.authorization()).endsWith("sk-ant-test");
        assertThat(req.body()).contains("\"model\":\"claude-opus-5-5\"").doesNotContain("temperature");
    }

    @Test
    void 파일별_라우팅_모델은_호출할_때_바꿔_보낸다() {
        responseBody = """
                {"id":"msg_1","type":"message","role":"assistant","model":"claude-haiku-5-5",
                 "content":[{"type":"text","text":"OK"}],"stop_reason":"end_turn","stop_sequence":null,
                 "usage":{"input_tokens":5,"output_tokens":1}}
                """;
        var model = ChatModelRegistry.build(settings(AiProvider.ANTHROPIC, baseUrl()));
        ChatClient.builder(model).build().prompt().user("hi")
                .options(ChatOptions.builder().model("claude-haiku-5-5")).call().content();
        assertThat(requests.getLast().body()).contains("\"model\":\"claude-haiku-5-5\"");
    }

    @Test
    void OpenAI_설정이면_Responses_API로_Bearer_키와_모델을_보낸다() {
        responseBody = """
                {"id":"resp_1","object":"response","created_at":1764800000,"status":"completed","model":"gpt-6.2-sol",
                 "output":[{"type":"message","id":"msg_1","status":"completed","role":"assistant",
                            "content":[{"type":"output_text","text":"OK","annotations":[]}]}],
                 "parallel_tool_calls":true,"tool_choice":"auto","tools":[],"temperature":null,"top_p":null,
                 "error":null,"incomplete_details":null,"instructions":null,"metadata":{},
                 "usage":{"input_tokens":5,"output_tokens":1,"total_tokens":6,
                          "input_tokens_details":{"cached_tokens":0},"output_tokens_details":{"reasoning_tokens":0}}}
                """;
        var model = ChatModelRegistry.build(settings(AiProvider.OPENAI, baseUrl()));
        String answer = ChatClient.builder(model).build().prompt().user("hi").call().content();

        assertThat(answer).isEqualTo("OK");
        Captured req = requests.getLast();
        assertThat(req.path()).isEqualTo("/v1/responses");
        assertThat(req.authorization()).isEqualTo("Bearer sk-openai-test");
        assertThat(req.body()).contains("\"model\":\"gpt-6.2-sol\"");
    }

    @Test
    void Gemini_설정이면_AI_Studio_generateContent로_키와_모델을_보낸다() {
        responseBody = """
                {"candidates":[{"content":{"parts":[{"text":"OK"}],"role":"model"},"finishReason":"STOP","index":0}],
                 "usageMetadata":{"promptTokenCount":5,"candidatesTokenCount":1,"totalTokenCount":6},
                 "modelVersion":"gemini-3.8-flash"}
                """;
        var model = ChatModelRegistry.build(settings(AiProvider.GEMINI, baseUrl()));
        String answer = ChatClient.builder(model).build().prompt().user("hi").call().content();

        assertThat(answer).isEqualTo("OK");
        Captured req = requests.getLast();
        assertThat(req.path()).endsWith("/models/gemini-3.8-flash:generateContent");
        assertThat(req.googKey()).isEqualTo("AIza-gemini-test");
    }

    @Test
    void 연결_테스트는_짧게_Gemini는_생각을_low로_Claude는_출력을_작게_보낸다() {
        responseBody = """
                {"candidates":[{"content":{"parts":[{"text":"OK"}],"role":"model"},"finishReason":"STOP","index":0}],
                 "usageMetadata":{"promptTokenCount":5,"candidatesTokenCount":1,"totalTokenCount":6}}
                """;
        ChatClient.builder(ChatModelRegistry.build(settings(AiProvider.GEMINI, baseUrl()), true)).build().prompt().user("hi").call().content();
        assertThat(requests.getLast().body()).containsIgnoringCase("\"thinkingLevel\":\"LOW\"");

        // 리뷰용은 모델 기본값 그대로 (생각 수준을 정하지 않는다)
        ChatClient.builder(ChatModelRegistry.build(settings(AiProvider.GEMINI, baseUrl()))).build().prompt().user("hi").call().content();
        assertThat(requests.getLast().body()).doesNotContainIgnoringCase("thinkingLevel");

        responseBody = """
                {"id":"msg_1","type":"message","role":"assistant","model":"claude-opus-5-5",
                 "content":[{"type":"text","text":"OK"}],"stop_reason":"end_turn","stop_sequence":null,
                 "usage":{"input_tokens":5,"output_tokens":1}}
                """;
        ChatClient.builder(ChatModelRegistry.build(settings(AiProvider.ANTHROPIC, baseUrl()), true)).build().prompt().user("hi").call().content();
        assertThat(requests.getLast().body()).contains("\"max_tokens\":64");
    }

    @Test
    void 키가_없으면_어느_화면에서_넣어야_하는지_알려준다() {
        AiSettings noKey = new AiSettings(AiProvider.ANTHROPIC, "", "", "", "", "claude-opus-5-5", "", "", "", "", "", "", "", "");
        assertThatThrownBy(() -> ChatModelRegistry.build(noKey))
                .hasMessageContaining("Claude API 키가 없습니다");
    }
}
