package io.github.iamheonil.reviewagent.ai;

import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import java.util.List;

import org.springframework.ai.anthropic.AnthropicChatModel;
import org.springframework.ai.anthropic.AnthropicChatOptions;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatModel;
import com.google.genai.Client;
import com.google.genai.types.HttpOptions;
import com.google.genai.types.HttpRetryOptions;
import org.springframework.ai.google.genai.GoogleGenAiChatModel;
import org.springframework.ai.google.genai.GoogleGenAiChatOptions;
import org.springframework.ai.google.genai.common.GoogleGenAiThinkingLevel;
import org.springframework.ai.ollama.OllamaChatModel;
import org.springframework.ai.ollama.api.OllamaApi;
import org.springframework.ai.ollama.api.OllamaChatOptions;
import org.springframework.ai.ollama.management.ModelManagementOptions;
import org.springframework.ai.ollama.management.PullModelStrategy;
import org.springframework.ai.openai.responses.OpenAiResponsesChatModel;
import org.springframework.ai.openai.responses.OpenAiResponsesChatOptions;
import org.springframework.core.retry.RetryPolicy;
import org.springframework.core.retry.RetryTemplate;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * 지금 설정에 맞는 채팅 모델을 만들어 준다. 설정이 바뀌면 다음 호출부터 새 모델을 쓴다 (재시작 필요 없음).
 * 예비 키가 있으면 KeyPool 이 한도에 걸린 키를 건너뛰고 다음 키로 보낸다.
 */
@Component
public class ChatModelRegistry {

    private static final Duration TIMEOUT = Duration.ofMinutes(5);
    /** SDK 자체 재시도는 한 번만. 한도에 걸리면 같은 키로 오래 기다리기보다 예비 키로 넘어가는 게 빠르다 */
    private static final int MAX_RETRIES = 1;
    /** 연결 테스트는 짧게. 키·주소가 틀렸으면 바로 알고, 안 닿으면 5분이 아니라 30초 만에 끝낸다 */
    static final Duration PING_TIMEOUT = Duration.ofSeconds(30);
    /**
     * 로컬 Ollama 답을 기다리는 시간. GPU 없는 PC 에서 7B 모델은 파일 하나 판정에 몇 분씩 걸리고,
     * 처음 호출 때는 모델을 메모리에 올리는 시간도 든다. 따로 정하지 않으면 RestClient 가 클래스패스의
     * reactor-netty 를 골라 읽기 대기 10초가 걸린다 (2026-12-07 노트북에서 ReadTimeoutException).
     * 느린 서버는 1초에 3토큰밖에 못 써서 답 상한({@link #OLLAMA_MAX_ANSWER})까지 25분이 넘는다
     */
    static final Duration OLLAMA_TIMEOUT = Duration.ofMinutes(30);

    /**
     * Ollama 에 한 번에 넣을 수 있는 길이(토큰). 따로 정하지 않으면 그래픽 메모리 24GB 미만에서는 4,096 이라,
     * 규칙과 400줄짜리 코드를 함께 보내면 앞부분이 오류 없이 잘린 채 판정된다 (https://docs.ollama.com/context-length)
     */
    static final int OLLAMA_CONTEXT = 16384;
    /**
     * 답 길이 상한(토큰). 생각을 길게 하는 모델은 가끔 끝내지 못하고 계속 쓴다. 상한이 없으면
     * GPU 없는 서버에서 파일 하나에 20분 넘게 멈춰 있었다 (2026-12-26 gpt-oss:20b)
     */
    static final int OLLAMA_MAX_ANSWER = 5000;

    private static ClientHttpRequestFactory ollamaRequestFactory(boolean ping) {
        HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(client);
        factory.setReadTimeout(ping ? PING_TIMEOUT : OLLAMA_TIMEOUT);
        return factory;
    }

    private final AiSettingsService settings;
    private final KeyPool pool;
    private final ChatModel pooled;

    public ChatModelRegistry(AiSettingsService settings, AiKeyRepository keys, JdbcClient jdbc) {
        this.settings = settings;
        this.pool = new KeyPool(settings, keys, jdbc, ChatModelRegistry::build, Clock.systemUTC());
        this.pooled = pool.chatModel();
    }

    /** 기본 설정 + 예비 키를 묶은 모델. 한도에 걸리면 다음 키로 넘어간다. */
    public ChatModel current() {
        return pooled;
    }

    /** 기본 설정 하나로만 만든 모델 (예비 키 없이). */
    public ChatModel primary() {
        return pool.modelFor(pool.chain().getFirst());
    }

    public KeyPool pool() {
        return pool;
    }

    /** system 프롬프트를 넣은 ChatClient. 판정·재확인·원인 분석이 호출마다 새로 만든다 (가볍다). */
    public ChatClient client(String system) {
        return ChatClient.builder(current()).defaultSystem(system).build();
    }

    public AiSettings settings() {
        return settings.current();
    }

    /** 저장하기 전에 연결을 확인할 때. 짧은 질문 하나를 보낸다. */
    public String ping(AiSettings s) {
        return ping(build(s, true));
    }

    /** 예비 키 하나만 따로 확인할 때. */
    public String ping(AiKey key) {
        return ping(build(key.applyTo(settings.current()), true));
    }

    private static String ping(ChatModel model) {
        String answer = ChatClient.builder(model).build()
                .prompt().user("Reply with the single word OK.").call().content();
        return answer == null ? "" : answer.trim();
    }

    /** Ollama 에 받아 둔 모델 목록. 설정 화면의 고르기 상자용. */
    public List<String> ollamaModels(String baseUrl) {
        var res = OllamaApi.builder().baseUrl(baseUrl).build().listModels();
        return res == null || res.models() == null ? List.of() : res.models().stream().map(OllamaApi.Model::name).sorted().toList();
    }

    static ChatModel build(AiSettings s) {
        return build(s, false);
    }

    /**
     * @param ping 연결 테스트용: 대기 30초, 재시도 없음, 생각(thinking)은 가장 짧게.
     *             "OK" 한 마디라 판정 품질과 상관없고, 기다리는 시간만 줄인다
     */
    static ChatModel build(AiSettings s, boolean ping) {
        Duration timeout = ping ? PING_TIMEOUT : TIMEOUT;
        int retries = ping ? 0 : MAX_RETRIES;
        return switch (s.provider()) {
            case OLLAMA -> OllamaChatModel.builder()
                    .ollamaApi(OllamaApi.builder().baseUrl(s.ollamaUrl())
                            .restClientBuilder(RestClient.builder().requestFactory(ollamaRequestFactory(ping)))
                            .build())
                    .options(OllamaChatOptions.builder().model(s.ollamaModel()).temperature(0.0)
                            .numCtx(OLLAMA_CONTEXT).numPredict(OLLAMA_MAX_ANSWER).build())
                    // 기본은 실패할 때마다 10번까지 다시 보낸다. 긴 대기가 겹치면 파일 하나에 두 시간씩 걸렸다
                    .retryTemplate(new RetryTemplate(RetryPolicy.withMaxRetries(ping ? 0 : MAX_RETRIES)))
                    // 모델이 없으면 첫 호출 때 받는다 (docker compose exec ollama ollama pull 과 같음)
                    .modelManagementOptions(ModelManagementOptions.builder()
                            .pullModelStrategy(PullModelStrategy.WHEN_MISSING).timeout(Duration.ofMinutes(30)).build())
                    .build();
            case ANTHROPIC -> {
                requireKey(s.anthropicApiKey(), "Claude");
                // 최신 Claude 모델은 temperature 를 받지 않는다 (보내면 400). 그래서 넣지 않는다
                AnthropicChatOptions.Builder o = AnthropicChatOptions.builder()
                        .apiKey(s.anthropicApiKey())
                        .timeout(timeout)
                        .maxRetries(retries);
                o.model(s.anthropicModel());
                o.maxTokens(ping ? 64 : 16000);
                if (!AiSettings.blank(s.anthropicBaseUrl())) {
                    o.baseUrl(s.anthropicBaseUrl());
                }
                yield AnthropicChatModel.builder().options(o.build()).build();
            }
            case OPENAI -> {
                requireKey(s.openaiApiKey(), "OpenAI");
                OpenAiResponsesChatOptions.Builder o = OpenAiResponsesChatOptions.builder()
                        .apiKey(s.openaiApiKey())
                        .timeout(timeout)
                        .maxRetries(retries);
                o.model(s.openaiModel());
                if (!AiSettings.blank(s.openaiBaseUrl())) {
                    o.baseUrl(s.openaiBaseUrl());
                }
                yield OpenAiResponsesChatModel.builder().options(o.build()).build();
            }
            case GEMINI -> {
                requireKey(s.geminiApiKey(), "Google AI Studio(Gemini)");
                // AI Studio 키 방식 (Vertex AI 아님). 주소를 비우면 generativelanguage.googleapis.com
                Client.Builder c = Client.builder().apiKey(s.geminiApiKey()).vertexAI(false);
                HttpOptions.Builder http = HttpOptions.builder().timeout((int) timeout.toMillis())
                        // SDK 기본은 429·5xx 에 5번까지 다시 보낸다. 다른 SDK 와 맞춰 리뷰는 1번, 연결 테스트는 0번
                        .retryOptions(HttpRetryOptions.builder().attempts(retries + 1).build());
                if (!AiSettings.blank(s.geminiBaseUrl())) {
                    http.baseUrl(s.geminiBaseUrl());
                }
                c.httpOptions(http.build());
                GoogleGenAiChatOptions.Builder o = GoogleGenAiChatOptions.builder();
                o.model(s.geminiModel());
                if (ping) {
                    // Gemini 3.x 는 기본으로 생각을 오래 한다(medium). 테스트는 low 로 (모든 모델이 받는 가장 낮은 값)
                    o.thinkingLevel(GoogleGenAiThinkingLevel.LOW);
                }
                yield GoogleGenAiChatModel.builder().genAiClient(c.build()).options(o.build()).build();
            }
        };
    }

    private static void requireKey(String key, String name) {
        if (AiSettings.blank(key)) {
            throw new IllegalStateException(name + " API 키가 없습니다. 설정 화면에서 넣어 주세요");
        }
    }
}
