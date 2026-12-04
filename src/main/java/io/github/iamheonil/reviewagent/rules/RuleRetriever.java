package io.github.iamheonil.reviewagent.rules;

import java.util.List;
import java.util.Optional;

import io.github.iamheonil.reviewagent.diff.FileDiff;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.stereotype.Component;

/** 바뀐 코드와 비슷한 규칙을 벡터 검색으로 찾고, 계층이 맞지 않는 규칙은 뺀다. */
@Component
public class RuleRetriever {

    /** 임베딩 입력이 너무 길면 잘린다. 바뀐 줄 앞부분만 쓴다. */
    private static final int MAX_QUERY_CHARS = 2000;

    private final VectorStore vectorStore;
    private final RuleRepository rules;

    public RuleRetriever(VectorStore vectorStore, RuleRepository rules) {
        this.vectorStore = vectorStore;
        this.rules = rules;
    }

    public List<Rule> retrieve(String ruleset, FileDiff file, int topK) {
        String code = file.addedCode();
        String query = "계층: " + file.layer().key() + "\n파일: " + file.path() + "\n"
                + (code.length() > MAX_QUERY_CHARS ? code.substring(0, MAX_QUERY_CHARS) : code);

        List<Document> hits = vectorStore.similaritySearch(SearchRequest.builder()
                .query(query)
                .topK(topK * 2)
                .filterExpression("ruleset == '" + ruleset.replace("'", "") + "'")
                .build());

        return hits.stream()
                .map(d -> rules.find(ruleset, String.valueOf(d.getMetadata().get("ruleId"))))
                .flatMap(Optional::stream)
                .filter(r -> r.appliesTo(file.layer()))
                .distinct()
                .limit(topK)
                .toList();
    }
}
