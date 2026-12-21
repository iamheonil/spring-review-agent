package io.github.iamheonil.reviewagent.rules;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

import io.github.iamheonil.reviewagent.diff.DiffLine;
import io.github.iamheonil.reviewagent.diff.FileDiff;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.stereotype.Component;

/**
 * 바뀐 코드에 맞는 규칙 후보를 고른다.
 * 1) 벡터 검색: 바뀐 코드와 뜻이 비슷한 규칙. 긴 변경은 조각마다 따로 찾아 합친다 (예전엔 앞 2,000자만 봐서 뒤쪽 위반의 규칙이 빠졌다).
 * 2) 단서 일치: 규칙의 단서(정규식)가 바뀐 줄에 실제로 보이면 검색 순위와 상관없이 넣는다. 예) `${` 가 있으면 SEC-001.
 * 그다음 계층이 맞지 않는 규칙은 뺀다.
 */
@Component
public class RuleRetriever {

    /** 임베딩 입력이 너무 길면 잘린다. 바뀐 코드를 이 길이씩 나눠 검색한다. */
    static final int MAX_QUERY_CHARS = 2000;
    /** 파일 하나에서 검색하는 최대 조각 수. 넘으면 처음부터 끝까지 고르게 골라 쓴다 (임베딩은 조각당 한 번) */
    static final int MAX_QUERIES = 10;

    private final VectorStore vectorStore;
    private final RuleRepository rules;

    public RuleRetriever(VectorStore vectorStore, RuleRepository rules) {
        this.vectorStore = vectorStore;
        this.rules = rules;
    }

    public List<Rule> retrieve(String ruleset, FileDiff file, int topK) {
        List<String> chunks = chunks(file.addedCode());
        List<List<Rule>> perChunk = new ArrayList<>();
        for (String code : chunks) {
            perChunk.add(search(ruleset, file, code, topK));
        }
        // 조각별 1등, 2등 ... 순서로 번갈아 합친다. 조각이 여러 개면 후보를 조금 더 받는다
        int limit = chunks.size() <= 1 ? topK : topK * 2;
        Set<Rule> picked = new LinkedHashSet<>();
        int longest = perChunk.stream().mapToInt(List::size).max().orElse(0);
        for (int rank = 0; rank < longest && picked.size() < limit; rank++) {
            for (List<Rule> l : perChunk) {
                if (rank < l.size() && picked.size() < limit) {
                    picked.add(l.get(rank));
                }
            }
        }
        picked.addAll(cueMatches(ruleset, file));
        return List.copyOf(picked);
    }

    private List<Rule> search(String ruleset, FileDiff file, String code, int topK) {
        String query = "계층: " + file.layer().key() + "\n파일: " + file.path() + "\n" + code;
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

    /** 단서가 바뀐 줄에 보이는 규칙. 단서는 위반이면 "반드시 보여야 하는" 패턴이라, 보이면 후보에서 빠지면 안 된다. */
    List<Rule> cueMatches(String ruleset, FileDiff file) {
        List<String> added = file.lines().stream().filter(DiffLine::added).map(DiffLine::content).toList();
        return rules.rules(ruleset).stream()
                .filter(Rule::hasCue)
                .filter(r -> r.appliesTo(file.layer()))
                .filter(r -> {
                    Pattern cue = Pattern.compile(r.cue());
                    return added.stream().anyMatch(line -> cue.matcher(line).find());
                })
                .toList();
    }

    /** 바뀐 코드를 줄 단위로 MAX_QUERY_CHARS 이하 조각으로 나눈다. MAX_QUERIES 개가 넘으면 앞·중간·끝에서 고르게 고른다. */
    static List<String> chunks(String code) {
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        for (String line : code.split("\n", -1)) {
            String l = line.length() > MAX_QUERY_CHARS ? line.substring(0, MAX_QUERY_CHARS) : line;
            if (cur.length() > 0 && cur.length() + 1 + l.length() > MAX_QUERY_CHARS) {
                out.add(cur.toString());
                cur.setLength(0);
            }
            if (cur.length() > 0) {
                cur.append('\n');
            }
            cur.append(l);
        }
        if (cur.length() > 0 || out.isEmpty()) {
            out.add(cur.toString());
        }
        if (out.size() <= MAX_QUERIES) {
            return out;
        }
        List<String> spread = new ArrayList<>();
        for (int i = 0; i < MAX_QUERIES; i++) {
            spread.add(out.get((int) Math.round(i * (out.size() - 1) / (double) (MAX_QUERIES - 1))));
        }
        return spread;
    }
}
