package io.github.iamheonil.reviewagent.ai;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.metadata.DefaultUsage;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.jdbc.core.simple.JdbcClient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 가짜 Claude/Gemini 서버로 키 줄(KeyPool)을 확인한다.
 * 키 이름에 따라 서버가 429(한도)·400(잘못된 요청)·200(정상)을 돌려준다.
 */
class KeyPoolTest {

    HttpServer server;
    /** 키별 요청 수 */
    final Map<String, AtomicInteger> calls = new ConcurrentHashMap<>();
    final List<String> geminiPaths = new CopyOnWriteArrayList<>();
    final List<String> anthropicBodies = new CopyOnWriteArrayList<>();

    AiSettingsService settings;
    AiKeyRepository repo;
    KeyPool pool;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", this::handle);
        server.start();
        settings = mock(AiSettingsService.class);
        repo = mock(AiKeyRepository.class);
        when(settings.preferEnv()).thenReturn(false);
        pool = new KeyPool(settings, repo, mock(JdbcClient.class, RETURNS_DEEP_STUBS), ChatModelRegistry::build, Clock.systemUTC());
        pool.sleeper(sleeps::add);
    }

    /** 실제로 기다리지 않고 기다리려던 시간만 모은다 */
    final List<java.time.Duration> sleeps = new CopyOnWriteArrayList<>();

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private void handle(HttpExchange ex) throws IOException {
        String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        String auth = ex.getRequestHeaders().getFirst("x-api-key");
        if (auth == null) {
            auth = ex.getRequestHeaders().getFirst("Authorization");
        }
        if (auth == null) {
            auth = ex.getRequestHeaders().getFirst("x-goog-api-key");
        }
        String key = auth == null ? "" : auth.replace("Bearer ", "");
        calls.computeIfAbsent(key, k -> new AtomicInteger()).incrementAndGet();
        String path = ex.getRequestURI().getPath();
        int status;
        String out;
        if (key.contains("limited") || (key.contains("flaky") && sleeps.isEmpty())) {
            status = 429;
            out = """
                    {"type":"error","error":{"type":"rate_limit_error","message":"Number of request tokens has exceeded your per-minute rate limit"}}""";
        } else if (key.contains("bad-request")) {
            status = 400;
            out = """
                    {"type":"error","error":{"type":"invalid_request_error","message":"prompt is too long"}}""";
        } else if (path.contains(":generateContent")) {
            geminiPaths.add(path);
            status = 200;
            out = """
                    {"candidates":[{"content":{"role":"model","parts":[{"text":"%s"}]},"finishReason":"STOP"}],
                     "usageMetadata":{"promptTokenCount":7,"candidatesTokenCount":2,"totalTokenCount":9}}""".formatted(key);
        } else {
            anthropicBodies.add(body);
            status = 200;
            out = """
                    {"id":"msg_1","type":"message","role":"assistant","model":"claude-opus-5-5",
                     "content":[{"type":"text","text":"%s"}],"stop_reason":"end_turn","stop_sequence":null,
                     "usage":{"input_tokens":11,"output_tokens":3}}""".formatted(key);
        }
        byte[] bytes = out.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", "application/json");
        ex.sendResponseHeaders(status, bytes.length);
        ex.getResponseBody().write(bytes);
        ex.close();
    }

    String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    void primary(String anthropicKey) {
        when(settings.current()).thenReturn(new AiSettings(AiProvider.ANTHROPIC, url(), "qwen2.5-coder:7b",
                anthropicKey, url(), "claude-opus-5-5", "", "", "gpt-6.2-sol", "", url(), "gemini-3.8-flash", "", ""));
    }

    void pool(AiKey... keys) {
        when(repo.findAll()).thenReturn(List.of(keys));
        pool.reload();
    }

    AiKey anthropic(long id, String key) {
        return new AiKey(id, "예비 " + id, AiProvider.ANTHROPIC, key, url(), "", (int) id * 10, true);
    }

    String ask() {
        return ChatClient.builder(pool.chatModel()).build().prompt().user("hi").call().content();
    }

    int count(String key) {
        AtomicInteger c = calls.get(key);
        return c == null ? 0 : c.get();
    }

    @Test
    void 기본_키가_한도에_걸리면_예비_키로_넘어가고_다음_호출부터는_쉬는_키를_건너뛴다() {
        primary("sk-limited");
        pool(anthropic(1, "sk-spare"));

        KeyPool.startTracking();
        assertThat(ask()).isEqualTo("sk-spare");
        int limitedCalls = count("sk-limited");
        assertThat(limitedCalls).isGreaterThan(0);
        assertThat(pool.coolingDown("primary:ANTHROPIC")).isTrue();
        assertThat(pool.states().get("primary:ANTHROPIC").lastKind()).isEqualTo("RATE_LIMIT");

        assertThat(ask()).isEqualTo("sk-spare");
        assertThat(count("sk-limited")).as("쉬는 키에는 다시 보내지 않는다").isEqualTo(limitedCalls);
        assertThat(KeyPool.stopTracking()).as("측정 리포트에 남길 '실제로 답한 키'").isEqualTo("예비 1 (claude-opus-5-5) 2회");
        verify(repo, atLeastOnce()).record(eq("primary:ANTHROPIC"), eq(false), eq(true), anyLong(), anyLong());
        verify(repo, atLeastOnce()).record("key:1", true, false, 11, 3);

        pool.clearCooldown("primary:ANTHROPIC");
        assertThat(pool.coolingDown("primary:ANTHROPIC")).isFalse();
    }

    @Test
    void 요청_자체가_잘못된_400은_다른_키로_보내도_같으니_넘어가지_않는다() {
        primary("sk-bad-request");
        pool(anthropic(1, "sk-spare"));

        assertThatThrownBy(this::ask).hasMessageContaining("prompt is too long");
        assertThat(count("sk-spare")).isZero();
        assertThat(pool.coolingDown("primary:ANTHROPIC")).isFalse();
    }

    @Test
    void 모든_키가_한도면_키별_원인을_모아_알려준다() {
        primary("sk-limited-a");
        pool(anthropic(1, "sk-limited-b"));

        assertThatThrownBy(this::ask)
                .hasMessageContaining("모든 키가 실패했습니다")
                .hasMessageContaining("기본 설정: RATE_LIMIT")
                .hasMessageContaining("예비 1: RATE_LIMIT");
        assertThat(sleeps).as("짧은 한도라 기다렸다 다시 보내 보고, 정해진 횟수 뒤 포기").hasSize(KeyPool.MAX_WAIT_ROUNDS - 1)
                .allSatisfy(d -> assertThat(d).isLessThanOrEqualTo(KeyPool.MAX_WAIT.plusSeconds(1)));
    }

    @Test
    void 모든_키가_분당_한도에_걸리면_풀릴_때까지_기다렸다_다시_보낸다() {
        primary("sk-flaky");
        pool();

        assertThat(ask()).isEqualTo("sk-flaky");
        assertThat(sleeps).hasSize(1);
        assertThat(sleeps.getFirst()).isBetween(java.time.Duration.ofSeconds(1), KeyPool.MAX_WAIT.plusSeconds(1));
    }

    @Test
    void 돌아가며_쓰기를_고르면_키를_번갈아_쓴다() {
        primary("sk-a");
        pool(anthropic(1, "sk-b"));
        when(repo.findAll()).thenReturn(List.of(anthropic(1, "sk-b")));
        KeyPool rr = new KeyPool(settings, repo, mock(JdbcClient.class, RETURNS_DEEP_STUBS), ChatModelRegistry::build, Clock.systemUTC()) {
            @Override
            public Strategy strategy() {
                return Strategy.ROUND_ROBIN;
            }
        };
        ChatClient client = ChatClient.builder(rr.chatModel()).build();
        List<String> answers = List.of(client.prompt().user("1").call().content(), client.prompt().user("2").call().content(),
                client.prompt().user("3").call().content(), client.prompt().user("4").call().content());

        assertThat(answers).containsExactly("sk-a", "sk-b", "sk-a", "sk-b");
    }

    @Test
    void 다른_회사_키로_넘어가면_그_회사_모델로_보내고_라우팅_모델_이름은_같은_회사_키만_이어받는다() {
        primary("sk-limited");
        AiKey sameCompany = new AiKey(1, "회사 Claude", AiProvider.ANTHROPIC, "sk-limited-too", url(), "", 10, true);
        AiKey gemini = new AiKey(2, "개인 Gemini", AiProvider.GEMINI, "AIza-spare", url(), "", 20, true);
        pool(sameCompany, gemini);

        String answer = ChatClient.builder(pool.chatModel()).build().prompt().user("hi")
                .options(ChatOptions.builder().model("claude-light-model")).call().content();

        assertThat(answer).isEqualTo("AIza-spare");
        // claude 모델 이름이 아니라 기본 설정의 Gemini 모델로 보낸다
        assertThat(geminiPaths.getLast()).endsWith("/models/gemini-3.8-flash:generateContent");
        verify(repo).record("key:2", true, false, 7, 2);
    }

    @Test
    void 같은_회사_예비_키는_호출마다_고른_모델을_그대로_쓴다() {
        primary("sk-limited");
        pool(anthropic(1, "sk-spare"));

        ChatClient.builder(pool.chatModel()).build().prompt().user("hi")
                .options(ChatOptions.builder().model("claude-light-model")).call().content();

        assertThat(anthropicBodies.getLast()).contains("\"model\":\"claude-light-model\"");
    }

    @Test
    void 꺼_둔_키와_측정_프로필에서는_예비_키를_쓰지_않는다() {
        primary("sk-limited");
        AiKey off = new AiKey(1, "꺼 둠", AiProvider.ANTHROPIC, "sk-spare", url(), "", 10, false);
        pool(off);
        assertThat(pool.chain()).hasSize(1);
        assertThatThrownBy(this::ask).hasMessageContaining("rate limit");
        assertThat(count("sk-spare")).isZero();

        pool(anthropic(2, "sk-spare"));
        when(settings.preferEnv()).thenReturn(true);
        assertThat(pool.chain()).hasSize(1);
    }

    @Test
    void 기본_설정에_키가_없으면_건너뛰고_예비_키를_쓴다() {
        primary("");
        pool(anthropic(1, "sk-spare"));

        assertThat(ask()).isEqualTo("sk-spare");
        verify(repo).record(eq("key:1"), eq(true), anyBoolean(), anyLong(), anyLong());
    }

    @Test
    void 출력_토큰에는_생각에_쓴_토큰도_넣는다() {
        assertThat(KeyPool.outputTokens(new DefaultUsage(1000, 136, 5136))).isEqualTo(4136);
        assertThat(KeyPool.outputTokens(new DefaultUsage(1000, 136))).isEqualTo(136);
    }

    @Test
    void 예비_키도_없고_기본_키도_없으면_원래_안내_문구를_그대로_보여준다() {
        primary("");
        pool();

        assertThatThrownBy(this::ask).hasMessageContaining("API 키가 없습니다");
    }

}
