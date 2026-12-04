package io.github.iamheonil.reviewagent.ai;

import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;

/** 키 줄(KeyPool)로 보내는 ChatModel. 호출부(판정·재확인·원인 분석)는 키가 몇 개인지 모른다. */
final class PooledChatModel implements ChatModel {

    private final KeyPool pool;

    PooledChatModel(KeyPool pool) {
        this.pool = pool;
    }

    @Override
    public ChatResponse call(Prompt prompt) {
        return pool.call(prompt);
    }

    /** ChatClient 가 이걸 바탕으로 호출 옵션을 만든다. 회사별 옵션은 실제로 보낼 키를 고른 뒤 붙인다. */
    @Override
    public ChatOptions getOptions() {
        return ChatOptions.builder().build();
    }
}
