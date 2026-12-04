package io.github.iamheonil.reviewagent.rules;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * 시작할 때 규칙 세트를 벡터 DB 와 맞춘다. 내용이 바뀐 규칙만 다시 임베딩하고, 지워진 규칙은 뺀다.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)   // 측정(EvalRunner) 등 다른 시작 작업보다 먼저 색인해야 검색이 된다
@ConditionalOnProperty(prefix = "review.index", name = "on-startup", havingValue = "true", matchIfMissing = true)
public class RuleIndexer implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(RuleIndexer.class);

    private final RuleRepository rules;
    private final VectorStore vectorStore;
    private final JdbcClient jdbc;

    public RuleIndexer(RuleRepository rules, VectorStore vectorStore, JdbcClient jdbc) {
        this.rules = rules;
        this.vectorStore = vectorStore;
        this.jdbc = jdbc;
    }

    @Override
    public void run(ApplicationArguments args) {
        for (String ruleset : rules.rulesetNames()) {
            sync(ruleset);
        }
    }

    public int indexedCount(String ruleset) {
        return jdbc.sql("SELECT count(*) FROM rule_index WHERE ruleset = :ruleset")
                .param("ruleset", ruleset).query(Integer.class).single();
    }

    public void sync(String ruleset) {
        Map<String, String> indexed = new HashMap<>();
        jdbc.sql("SELECT rule_id, content_hash FROM rule_index WHERE ruleset = :ruleset")
                .param("ruleset", ruleset)
                .query((rs, n) -> indexed.put(rs.getString("rule_id"), rs.getString("content_hash")))
                .list();

        List<Rule> current = rules.rules(ruleset);
        List<Rule> changed = current.stream()
                .filter(r -> !r.contentHash().equals(indexed.get(r.id())))
                .toList();
        Set<String> currentIds = current.stream().map(Rule::id).collect(Collectors.toSet());
        List<String> removed = indexed.keySet().stream().filter(id -> !currentIds.contains(id)).toList();

        if (!changed.isEmpty()) {
            List<Document> docs = new ArrayList<>();
            for (Rule rule : changed) {
                docs.add(new Document(rule.documentId().toString(), rule.embeddingText(), Map.of(
                        "ruleset", rule.ruleset(),
                        "ruleId", rule.id(),
                        "title", rule.title(),
                        "source", rule.source())));
            }
            vectorStore.delete(docs.stream().map(Document::getId).toList());
            vectorStore.add(docs);
            for (Rule rule : changed) {
                jdbc.sql("""
                                INSERT INTO rule_index (ruleset, rule_id, document_id, content_hash)
                                VALUES (:ruleset, :ruleId, :documentId, :hash)
                                ON CONFLICT (ruleset, rule_id)
                                DO UPDATE SET content_hash = EXCLUDED.content_hash, indexed_at = now()
                                """)
                        .param("ruleset", ruleset)
                        .param("ruleId", rule.id())
                        .param("documentId", rule.documentId())
                        .param("hash", rule.contentHash())
                        .update();
            }
        }
        if (!removed.isEmpty()) {
            vectorStore.delete(removed.stream()
                    .map(id -> new Rule(ruleset, id, "", Set.of(), "", "").documentId().toString())
                    .toList());
            jdbc.sql("DELETE FROM rule_index WHERE ruleset = :ruleset AND rule_id IN (:ids)")
                    .param("ruleset", ruleset)
                    .param("ids", removed)
                    .update();
        }
        log.info("규칙 세트 {}: 전체 {}건, 새로 임베딩 {}건, 삭제 {}건", ruleset, current.size(), changed.size(), removed.size());
    }
}
