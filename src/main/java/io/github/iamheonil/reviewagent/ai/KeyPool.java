package io.github.iamheonil.reviewagent.ai;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.ollama.OllamaChatModel;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * 기본 설정의 키 + 예비 키들을 한 줄로 세워 쓴다.
 * 한 키가 한도(429)·크레딧 소진·인증 실패·장애로 막히면 그 키를 잠시 쉬게 하고 다음 키로 바로 다시 보낸다.
 * 순서는 "기본 설정 → 예비 키 우선순위" (PRIORITY) 또는 돌아가며 나눠 쓰기 (ROUND_ROBIN).
 *
 * <p>본인이 가진 키(개인 키, 회사 키, 다른 회사 AI 키)를 묶는 용도다.
 * 같은 회사의 무료 계정을 여러 개 만들어 한도를 피하는 건 대부분 약관 위반이라 그런 용도로 만들지 않았다.
 */
public class KeyPool {

    private static final Logger log = LoggerFactory.getLogger(KeyPool.class);
    static final String STRATEGY_KEY = "pool.strategy";

    public enum Strategy { PRIORITY, ROUND_ROBIN }

    /** 줄에 선 키 하나. primary 는 설정 화면 위쪽 카드(기본 설정). */
    public record Entry(String ref, String label, AiSettings settings, boolean primary, boolean inheritsRouting,
                        AiKey key) {

        public AiProvider provider() {
            return settings.provider();
        }

        public String model() {
            return settings.activeModel();
        }
    }

    /** 메모리에만 두는 상태. 재시작하면 쉬던 키도 다시 써 본다 (그래도 문제없다). */
    public record State(Instant cooldownUntil, String lastError, String lastKind, Instant lastErrorAt) {
    }

    /** 측정처럼 "실제로 어느 키가 답했나"를 남겨야 할 때 이 스레드의 성공 호출을 센다 */
    private static final ThreadLocal<Map<String, Integer>> TRACK = new ThreadLocal<>();

    private final AiSettingsService settings;
    private final AiKeyRepository keys;
    private final JdbcClient jdbc;
    private final Function<AiSettings, ChatModel> factory;
    private final Clock clock;
    private final Map<String, State> states = new ConcurrentHashMap<>();
    /** ref → (설정 지문, 모델). 키·설정이 바뀌면 다음 호출에서 새로 만든다 */
    private final Map<String, Built> built = new ConcurrentHashMap<>();

    private record Built(String fingerprint, ChatModel model) {
    }

    private final AtomicInteger cursor = new AtomicInteger();
    private volatile List<AiKey> cachedKeys;
    private volatile Strategy cachedStrategy;

    public KeyPool(AiSettingsService settings, AiKeyRepository keys, JdbcClient jdbc,
                   Function<AiSettings, ChatModel> factory, Clock clock) {
        this.settings = settings;
        this.keys = keys;
        this.jdbc = jdbc;
        this.factory = factory;
        this.clock = clock;
    }

    /** 키를 추가·수정·삭제했을 때. */
    public void reload() {
        cachedKeys = null;
        cachedStrategy = null;
    }

    public List<AiKey> keys() {
        List<AiKey> k = cachedKeys;
        if (k == null) {
            k = keys.findAll();
            cachedKeys = k;
        }
        return k;
    }

    public Strategy strategy() {
        Strategy s = cachedStrategy;
        if (s == null) {
            s = jdbc.sql("SELECT value FROM app_setting WHERE key = :k").param("k", STRATEGY_KEY)
                    .query(String.class).optional()
                    .map(v -> "ROUND_ROBIN".equalsIgnoreCase(v) ? Strategy.ROUND_ROBIN : Strategy.PRIORITY)
                    .orElse(Strategy.PRIORITY);
            cachedStrategy = s;
        }
        return s;
    }

    public void saveStrategy(Strategy s) {
        jdbc.sql("""
                        INSERT INTO app_setting (key, value, secret, updated_at) VALUES (:k, :v, false, now())
                        ON CONFLICT (key) DO UPDATE SET value = EXCLUDED.value, updated_at = now()
                        """)
                .param("k", STRATEGY_KEY).param("v", s.name()).update();
        cachedStrategy = s;
    }

    /**
     * 지금 줄 선 순서. 측정 프로필(prefer-env)은 결과를 다시 내기 쉽게 기본 설정 하나만 쓴다.
     */
    public List<Entry> chain() {
        AiSettings s = settings.current();
        List<Entry> out = new ArrayList<>();
        out.add(new Entry("primary:" + s.provider().name(), PRIMARY_LABEL, s, true, true, null));
        if (settings.preferEnv()) {
            return out;
        }
        for (AiKey k : keys()) {
            if (!k.enabled()) {
                continue;
            }
            boolean inherits = k.provider() == s.provider() && AiSettings.blank(k.model());
            out.add(new Entry(k.ref(), k.label(), k.applyTo(s), false, inherits, k));
        }
        return out;
    }

    public Map<String, State> states() {
        return Map.copyOf(states);
    }

    public boolean coolingDown(String ref) {
        State st = states.get(ref);
        return st != null && st.cooldownUntil() != null && st.cooldownUntil().isAfter(clock.instant());
    }

    /** 쉬는 중인 키를 바로 다시 쓰게 한다 (화면의 "다시 쓰기" 버튼). */
    public void clearCooldown(String ref) {
        states.computeIfPresent(ref, (r, st) -> new State(null, st.lastError(), st.lastKind(), st.lastErrorAt()));
    }

    ChatModel modelFor(Entry e) {
        String fp = e.settings().fingerprint();
        Built b = built.get(e.ref());
        if (b == null || !b.fingerprint().equals(fp)) {
            b = new Built(fp, factory.apply(e.settings()));
            built.put(e.ref(), b);
        }
        return b.model();
    }

    /** 이 줄로 호출하는 ChatModel. ChatClient 에 그대로 넣는다. */
    public ChatModel chatModel() {
        return new PooledChatModel(this);
    }

    /** 키가 전부 분당 한도에 걸렸을 때 이만큼까지는 기다렸다 다시 보낸다. 이보다 길면(하루 한도 등) 바로 실패시킨다. */
    static final Duration MAX_WAIT = Duration.ofSeconds(90);
    /** 기다렸다 다시 보내는 최대 횟수 */
    static final int MAX_WAIT_ROUNDS = 3;

    /** 테스트에서 실제로 기다리지 않게 바꿔 끼운다. */
    interface Sleeper {
        void sleep(Duration d) throws InterruptedException;
    }

    private volatile Sleeper sleeper = d -> Thread.sleep(d.toMillis());

    void sleeper(Sleeper s) {
        this.sleeper = s;
    }

    ChatResponse call(Prompt prompt) {
        String override = prompt.getOptions() == null ? null : prompt.getOptions().getModel();
        for (int round = 0; ; round++) {
            List<Entry> order = ordered(chain());
            Duration wait = shortestRest(order);
            if (wait != null) {
                // 모든 키가 잠깐 쉬는 중: 바로 보내 봐야 또 한도에 걸리니 풀릴 때까지 기다린다
                log.info("모든 키가 한도에 걸려 {}초 기다렸다 다시 보냅니다", wait.toSeconds());
                pause(wait);
                order = ordered(chain());
            }
            try {
                return callOnce(prompt, order, override);
            } catch (AllLimited limited) {
                if (round + 1 >= MAX_WAIT_ROUNDS) {
                    throw limited.failure;
                }
            }
        }
    }

    /** 이번 줄의 키가 모두 짧게(MAX_WAIT 이하) 쉬는 중이면 가장 빨리 풀리는 데까지 남은 시간, 아니면 null */
    private Duration shortestRest(List<Entry> order) {
        Instant now = clock.instant();
        Duration min = null;
        for (Entry e : order) {
            State st = states.get(e.ref());
            if (st == null || st.cooldownUntil() == null || !st.cooldownUntil().isAfter(now)) {
                return null;
            }
            boolean limitedKind = "RATE_LIMIT".equals(st.lastKind()) || "QUOTA".equals(st.lastKind());
            Duration left = Duration.between(now, st.cooldownUntil());
            if (!limitedKind || left.compareTo(MAX_WAIT) > 0) {
                return null;
            }
            if (min == null || left.compareTo(min) < 0) {
                min = left;
            }
        }
        return min == null ? null : min.plusSeconds(1);
    }

    private void pause(Duration d) {
        try {
            sleeper.sleep(d);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("한도가 풀리길 기다리다 중단됨", ie);
        }
    }

    /** 모든 키가 짧은 한도에 걸려 실패했다는 표시. failure 가 원래 던질 예외 */
    private static final class AllLimited extends RuntimeException {
        final RuntimeException failure;

        AllLimited(RuntimeException failure) {
            super(null, null, false, false);
            this.failure = failure;
        }
    }

    private ChatResponse callOnce(Prompt prompt, List<Entry> order, String override) {
        List<String> tried = new ArrayList<>();
        RuntimeException last = null;
        boolean allShortLimit = true;
        int limitedCount = 0;
        for (Entry e : order) {
            ChatModel model;
            try {
                model = modelFor(e);
            } catch (RuntimeException missing) {
                // 키가 비어 있는 기본 설정 등. 기록하지 않고 다음으로
                last = missing;
                tried.add(e.label() + ": " + missing.getMessage());
                continue;
            }
            try {
                ChatResponse res = model.call(adapt(prompt, model, e, override));
                Usage u = res.getMetadata() == null ? null : res.getMetadata().getUsage();
                record(e, true, false, u == null ? 0 : nz(u.getPromptTokens()), u == null ? 0 : outputTokens(u));
                Map<String, Integer> track = TRACK.get();
                if (track != null) {
                    track.merge(e.primary() ? PRIMARY_LABEL : e.label() + " (" + e.model() + ")", 1, Integer::sum);
                }
                return res;
            } catch (RuntimeException err) {
                FailoverPolicy.Verdict v = FailoverPolicy.classify(err);
                boolean limited = v.kind() == FailoverPolicy.Kind.RATE_LIMIT || v.kind() == FailoverPolicy.Kind.QUOTA;
                record(e, false, limited, 0, 0);
                Instant until = v.kind().failover() ? clock.instant().plus(v.cooldown()) : null;
                states.put(e.ref(), new State(until, v.reason(), v.kind().name(), clock.instant()));
                if (!v.kind().failover()) {
                    throw err;
                }
                log.warn("키 '{}' ({}) {}: {} → {}초 쉬고 다음 키로", e.label(), e.provider(), v.kind(), v.reason(),
                        v.cooldown().toSeconds());
                if (limited && v.cooldown().compareTo(MAX_WAIT) <= 0) {
                    limitedCount++;
                } else {
                    allShortLimit = false;
                }
                last = err;
                tried.add(e.label() + ": " + v.kind() + " " + v.reason());
            }
        }
        if (last == null) {
            throw new IllegalStateException("쓸 수 있는 AI 키가 없습니다. 설정 화면에서 키를 넣어 주세요");
        }
        RuntimeException failure = tried.size() == 1 ? last
                : new IllegalStateException("모든 키가 실패했습니다: " + String.join(" / ", tried), last);
        if (allShortLimit && limitedCount > 0) {
            throw new AllLimited(failure);
        }
        throw failure;
    }

    /** 쉬는 키는 뒤로 보낸다. 모두 쉬는 중이면 가장 빨리 풀리는 키부터 그래도 시도한다. */
    private List<Entry> ordered(List<Entry> chain) {
        List<Entry> base = new ArrayList<>(chain);
        if (strategy() == Strategy.ROUND_ROBIN && base.size() > 1) {
            int shift = Math.floorMod(cursor.getAndIncrement(), base.size());
            List<Entry> rotated = new ArrayList<>(base.subList(shift, base.size()));
            rotated.addAll(base.subList(0, shift));
            base = rotated;
        }
        List<Entry> ready = new ArrayList<>();
        List<Entry> resting = new ArrayList<>();
        for (Entry e : base) {
            (coolingDown(e.ref()) ? resting : ready).add(e);
        }
        resting.sort(Comparator.comparing(e -> states.get(e.ref()).cooldownUntil()));
        ready.addAll(resting);
        return ready;
    }

    /**
     * 기본 설정·같은 회사의 모델 미지정 키는 호출마다 고른 모델(가벼운/고성능)을 그대로 쓰고,
     * 다른 회사 키나 모델을 정해 둔 키는 그 키의 모델로 보낸다 (claude 모델 이름을 Gemini 에 보내면 안 되니까).
     */
    static Prompt adapt(Prompt prompt, ChatModel model, Entry e, String override) {
        ChatOptions defaults = model.getOptions();
        ChatOptions options;
        if (e.inheritsRouting() && override != null && !override.isBlank()) {
            options = defaults.mutate().model(override).build();
        } else {
            options = defaults.mutate().build();
        }
        // 최신 Claude 는 temperature 를 받지 않는다(400). 로컬 모델에만 넘긴다
        Double temperature = prompt.getOptions() == null ? null : prompt.getOptions().getTemperature();
        if (model instanceof OllamaChatModel && temperature != null) {
            options = options.mutate().temperature(temperature).build();
        }
        return new Prompt(prompt.getInstructions(), options);
    }

    private void record(Entry e, boolean ok, boolean limited, long in, long out) {
        try {
            keys.record(e.ref(), ok, limited, in, out);
        } catch (RuntimeException ex) {
            log.debug("사용량 기록 실패 {}: {}", e.ref(), ex.toString());
        }
    }

    static final String PRIMARY_LABEL = "기본 설정";

    /** 이 스레드에서 성공한 호출을 키별로 세기 시작한다. */
    public static void startTracking() {
        TRACK.set(new java.util.LinkedHashMap<>());
    }

    /** 센 것을 돌려주고 멈춘다. 예비 키로 넘어간 적이 없으면 빈 문자열, 있으면 "기본 설정 3회, 로컬 Ollama (qwen2.5-coder:7b) 18회". */
    public static String stopTracking() {
        Map<String, Integer> m = TRACK.get();
        TRACK.remove();
        if (m == null || m.isEmpty() || m.size() == 1 && m.containsKey(PRIMARY_LABEL)) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        m.forEach((k, v) -> sb.append(sb.isEmpty() ? "" : ", ").append(k).append(' ').append(v).append("회"));
        return sb.toString();
    }

    /** Gemini 는 생각에 쓴 토큰을 답 토큰에서 빼고 준다. 요금은 둘 다 내니 전체에서 입력을 뺀 값과 비교해 큰 쪽을 쓴다 */
    static long outputTokens(Usage u) {
        return Math.max(nz(u.getCompletionTokens()), nz(u.getTotalTokens()) - nz(u.getPromptTokens()));
    }

    private static long nz(Integer v) {
        return v == null ? 0 : v;
    }

    public Duration remaining(String ref) {
        State st = states.get(ref);
        if (st == null || st.cooldownUntil() == null) {
            return Duration.ZERO;
        }
        Duration d = Duration.between(clock.instant(), st.cooldownUntil());
        return d.isNegative() ? Duration.ZERO : d;
    }
}
