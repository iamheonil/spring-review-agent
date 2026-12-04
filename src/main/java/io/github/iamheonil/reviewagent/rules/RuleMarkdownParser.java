package io.github.iamheonil.reviewagent.rules;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 규칙 문서(Markdown)를 규칙 단위로 나눈다.
 *
 * <pre>
 * ## CTRL-001 컨트롤러에는 비즈니스 로직을 두지 않는다
 * - 적용: controller
 * - 출처: 개발표준 3.2절
 * - 단서: (?i)select\s+\*      (선택: 위반이면 그 줄에 꼭 보이는 코드 패턴)
 *
 * 본문 (설명, 좋은 예/나쁜 예)
 * </pre>
 *
 * "## ID 제목" 하나가 규칙 하나다. 팀 표준 문서를 이 형식으로 옮기면 그대로 규칙 세트가 된다.
 */
public final class RuleMarkdownParser {

    private static final Pattern HEADING = Pattern.compile("^##\\s+([A-Za-z][A-Za-z0-9_-]*)\\s+(.+?)\\s*$");
    private static final Pattern META = Pattern.compile("^-\\s*(적용|applies|출처|source|단서|cue)\\s*:\\s*(.+?)\\s*$", Pattern.CASE_INSENSITIVE);

    private RuleMarkdownParser() {
    }

    public static List<Rule> parse(String ruleset, String fileName, String markdown) {
        List<Rule> rules = new ArrayList<>();
        String id = null;
        String title = null;
        Set<String> applies = null;
        String source = null;
        String cue = null;
        StringBuilder body = null;
        boolean inFence = false;

        for (String line : markdown.split("\r?\n", -1)) {
            if (line.trim().startsWith("```")) {
                inFence = !inFence;
            }
            Matcher heading = inFence ? null : HEADING.matcher(line);
            if (heading != null && heading.matches()) {
                add(rules, ruleset, id, title, applies, body, source, cue, fileName);
                id = heading.group(1).toUpperCase(Locale.ROOT);
                title = heading.group(2);
                applies = new LinkedHashSet<>();
                source = null;
                cue = null;
                body = new StringBuilder();
                continue;
            }
            if (id == null) {
                continue;
            }
            if (!inFence && line.startsWith("# ")) {
                // 다음 대분류가 시작되면 현재 규칙을 닫는다
                add(rules, ruleset, id, title, applies, body, source, cue, fileName);
                id = null;
                continue;
            }
            Matcher meta = inFence ? null : META.matcher(line);
            if (meta != null && meta.matches()) {
                String key = meta.group(1).toLowerCase(Locale.ROOT);
                if (key.equals("적용") || key.equals("applies")) {
                    applies.addAll(Arrays.stream(meta.group(2).split(","))
                            .map(s -> s.trim().toLowerCase(Locale.ROOT))
                            .filter(s -> !s.isEmpty())
                            .collect(Collectors.toList()));
                } else if (key.equals("단서") || key.equals("cue")) {
                    cue = meta.group(2);
                    Pattern.compile(cue);   // 잘못된 정규식이면 시작할 때 바로 알 수 있게
                } else {
                    source = meta.group(2);
                }
                continue;
            }
            body.append(line).append('\n');
        }
        add(rules, ruleset, id, title, applies, body, source, cue, fileName);
        return rules;
    }

    private static void add(List<Rule> rules, String ruleset, String id, String title, Set<String> applies,
                            StringBuilder body, String source, String cue, String fileName) {
        if (id == null) {
            return;
        }
        Set<String> appliesTo = applies.isEmpty() ? Set.of("all") : Set.copyOf(applies);
        rules.add(new Rule(ruleset, id, title, appliesTo, body.toString().strip(),
                source == null ? fileName : source, cue));
    }
}
