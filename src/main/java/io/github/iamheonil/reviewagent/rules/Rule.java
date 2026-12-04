package io.github.iamheonil.reviewagent.rules;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Set;
import java.util.UUID;

import io.github.iamheonil.reviewagent.diff.Layer;

/**
 * 표준 규칙 하나.
 *
 * @param appliesTo 적용 계층 (controller, service, repository, mapper-xml, dto, config, component, test, other), java 또는 all
 * @param source    근거 문서 위치 (예: "개발표준 3.2절", 파일명)
 * @param cue       위반이면 그 줄(앞뒤 한 줄 포함)에 반드시 보여야 하는 코드 패턴(정규식). 없으면 null.
 *                  예: SELECT * 규칙이면 "(?i)select\s+\*". 단서가 없는 규칙은 LLM 이 한 번 더 확인한다.
 */
public record Rule(String ruleset, String id, String title, Set<String> appliesTo, String body, String source, String cue) {

    public Rule(String ruleset, String id, String title, Set<String> appliesTo, String body, String source) {
        this(ruleset, id, title, appliesTo, body, source, null);
    }

    public boolean hasCue() {
        return cue != null && !cue.isBlank();
    }

    public boolean appliesTo(Layer layer) {
        return appliesTo.contains("all") || appliesTo.contains(layer.key())
                || (appliesTo.contains("java") && layer != Layer.MAPPER_XML && layer != Layer.OTHER);
    }

    /** 임베딩할 본문. 제목과 본문을 같이 넣어야 검색이 잘 된다. */
    public String embeddingText() {
        return "[" + id + "] " + title + "\n적용: " + String.join(", ", appliesTo) + "\n" + body;
    }

    /** 같은 규칙은 늘 같은 문서 ID 를 갖게 해서 다시 색인해도 중복이 안 생긴다. */
    public UUID documentId() {
        return UUID.nameUUIDFromBytes((ruleset + "/" + id).getBytes(StandardCharsets.UTF_8));
    }

    public String contentHash() {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest((embeddingText() + "\n" + source + "\n" + cue).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
