package io.github.iamheonil.reviewagent.ai;

/**
 * 예비 API 키 하나. apiKey 는 메모리에서만 평문이다.
 *
 * @param model 비우면 기본 설정의 그 회사 모델을 쓴다
 */
public record AiKey(long id, String label, AiProvider provider, String apiKey, String baseUrl, String model,
                    int priority, boolean enabled) {

    public String ref() {
        return "key:" + id;
    }

    /** 기본 설정을 바탕으로 이 키만 바꿔 끼운 설정. 같은 회사면 라우팅(가벼운/고성능) 설정도 이어받는다. */
    public AiSettings applyTo(AiSettings s) {
        String url = AiSettings.blank(baseUrl) ? null : baseUrl;
        String m = AiSettings.blank(model) ? null : model;
        return switch (provider) {
            case OLLAMA -> new AiSettings(provider, or(url, s.ollamaUrl()), or(m, s.ollamaModel()),
                    s.anthropicApiKey(), s.anthropicBaseUrl(), s.anthropicModel(), s.openaiApiKey(), s.openaiBaseUrl(), s.openaiModel(),
                    s.geminiApiKey(), s.geminiBaseUrl(), s.geminiModel(), s.lightModel(), s.heavyModel());
            case ANTHROPIC -> new AiSettings(provider, s.ollamaUrl(), s.ollamaModel(),
                    apiKey, or(url, ""), or(m, s.anthropicModel()), s.openaiApiKey(), s.openaiBaseUrl(), s.openaiModel(),
                    s.geminiApiKey(), s.geminiBaseUrl(), s.geminiModel(), s.lightModel(), s.heavyModel());
            case OPENAI -> new AiSettings(provider, s.ollamaUrl(), s.ollamaModel(),
                    s.anthropicApiKey(), s.anthropicBaseUrl(), s.anthropicModel(), apiKey, or(url, ""), or(m, s.openaiModel()),
                    s.geminiApiKey(), s.geminiBaseUrl(), s.geminiModel(), s.lightModel(), s.heavyModel());
            case GEMINI -> new AiSettings(provider, s.ollamaUrl(), s.ollamaModel(),
                    s.anthropicApiKey(), s.anthropicBaseUrl(), s.anthropicModel(), s.openaiApiKey(), s.openaiBaseUrl(), s.openaiModel(),
                    apiKey, or(url, ""), or(m, s.geminiModel()), s.lightModel(), s.heavyModel());
        };
    }

    private static String or(String a, String b) {
        return a != null ? a : b;
    }
}
