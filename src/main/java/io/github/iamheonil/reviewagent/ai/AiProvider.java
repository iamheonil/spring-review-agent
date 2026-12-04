package io.github.iamheonil.reviewagent.ai;

/** 판정에 쓸 AI. 임베딩(규칙 검색)은 늘 로컬 Ollama 를 쓴다. */
public enum AiProvider {
    /** PC·사내 서버의 Ollama. 인터넷이 없어도 동작 */
    OLLAMA,
    /** Claude API (Anthropic) */
    ANTHROPIC,
    /** OpenAI API (Responses API) */
    OPENAI,
    /** Google AI Studio (Gemini API) */
    GEMINI;

    public static AiProvider parse(String value) {
        if (value == null || value.isBlank()) {
            return OLLAMA;
        }
        return switch (value.trim().toLowerCase()) {
            case "anthropic", "claude" -> ANTHROPIC;
            case "openai", "codex", "gpt" -> OPENAI;
            case "gemini", "google", "google-ai-studio" -> GEMINI;
            default -> OLLAMA;
        };
    }
}
