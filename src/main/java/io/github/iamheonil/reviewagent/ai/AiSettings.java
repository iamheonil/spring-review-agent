package io.github.iamheonil.reviewagent.ai;

/**
 * 판정 모델 설정. API 키는 메모리에서만 평문이고, DB 에는 암호화해서, 화면에는 가려서 보낸다.
 *
 * @param lightModel 비어 있지 않으면 heavyModel 과 함께 파일마다 모델을 골라 쓴다 (작은 변경은 가벼운 모델)
 */
public record AiSettings(
        AiProvider provider,
        String ollamaUrl,
        String ollamaModel,
        String anthropicApiKey,
        String anthropicBaseUrl,
        String anthropicModel,
        String openaiApiKey,
        String openaiBaseUrl,
        String openaiModel,
        String geminiApiKey,
        String geminiBaseUrl,
        String geminiModel,
        String lightModel,
        String heavyModel) {

    public String activeModel() {
        return switch (provider) {
            case OLLAMA -> ollamaModel;
            case ANTHROPIC -> anthropicModel;
            case OPENAI -> openaiModel;
            case GEMINI -> geminiModel;
        };
    }

    public boolean routingEnabled() {
        return !blank(lightModel) && !blank(heavyModel);
    }

    /** 리포트·측정표에 남기는 설명. 키는 넣지 않는다. */
    public String describe() {
        String base = provider.name().toLowerCase() + " / " + activeModel();
        return routingEnabled() ? base + " (가벼운 " + lightModel + ", 고성능 " + heavyModel + ")" : base;
    }

    /** 설정이 바뀌었는지 비교할 때 쓴다. 키 원문 대신 해시. */
    String fingerprint() {
        return String.join("|", provider.name(), ollamaUrl, ollamaModel, String.valueOf(hash(anthropicApiKey)),
                anthropicBaseUrl, anthropicModel, String.valueOf(hash(openaiApiKey)), openaiBaseUrl, openaiModel,
                String.valueOf(hash(geminiApiKey)), geminiBaseUrl, geminiModel);
    }

    private static int hash(String s) {
        return s == null ? 0 : s.hashCode();
    }

    static boolean blank(String s) {
        return s == null || s.isBlank();
    }
}
