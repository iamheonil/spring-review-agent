package io.github.iamheonil.reviewagent.diff;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

public record FileDiff(String path, Layer layer, List<DiffLine> lines) {

    public Set<Integer> addedLineNumbers() {
        return lines.stream().filter(DiffLine::added).map(DiffLine::lineNumber).collect(Collectors.toSet());
    }

    public String addedCode() {
        return lines.stream().filter(DiffLine::added).map(DiffLine::content).collect(Collectors.joining("\n"));
    }

    /** LLM에 줄 번호와 함께 보여 줄 형태. "+" 는 이번에 바뀐 줄. */
    public String numbered(int maxLines) {
        return lines.stream()
                .limit(maxLines)
                .map(l -> "L%d %s %s".formatted(l.lineNumber(), l.added() ? "+" : " ", l.content()))
                .collect(Collectors.joining("\n"));
    }
}
