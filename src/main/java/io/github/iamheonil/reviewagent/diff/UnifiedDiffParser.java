package io.github.iamheonil.reviewagent.diff;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * git unified diff 를 파일별로 나누고, 새 파일 기준 줄 번호를 붙인다.
 * 삭제된 파일과 바이너리 파일은 점검할 코드가 없으므로 뺀다.
 */
public final class UnifiedDiffParser {

    private static final Pattern HUNK = Pattern.compile("^@@ -\\d+(?:,\\d+)? \\+(\\d+)(?:,\\d+)? @@.*");

    private UnifiedDiffParser() {
    }

    public static List<FileDiff> parse(String diff) {
        List<FileDiff> files = new ArrayList<>();
        String path = null;
        List<DiffLine> lines = null;
        int newLine = 0;
        boolean inHunk = false;

        for (String raw : diff.split("\n", -1)) {
            String line = raw.endsWith("\r") ? raw.substring(0, raw.length() - 1) : raw;

            if (line.startsWith("diff --git ")) {
                add(files, path, lines);
                path = null;
                lines = new ArrayList<>();
                inHunk = false;
                continue;
            }
            if (lines == null) {
                continue;
            }
            if (!inHunk && line.startsWith("+++ ")) {
                String target = line.substring(4).trim();
                path = "/dev/null".equals(target) ? null : stripPrefix(target);
                continue;
            }
            Matcher hunk = HUNK.matcher(line);
            if (hunk.matches()) {
                newLine = Integer.parseInt(hunk.group(1));
                inHunk = true;
                continue;
            }
            if (!inHunk || path == null) {
                continue;
            }
            if (line.startsWith("+")) {
                lines.add(new DiffLine(newLine++, true, line.substring(1)));
            } else if (line.startsWith(" ")) {
                lines.add(new DiffLine(newLine++, false, line.substring(1)));
            } else if (line.isEmpty()) {
                // 일부 도구는 빈 문맥 줄의 공백을 지운다
                lines.add(new DiffLine(newLine++, false, ""));
            }
            // "-" 줄(삭제)과 "\ No newline at end of file" 은 새 파일 줄 번호를 늘리지 않는다
        }
        add(files, path, lines);
        return files;
    }

    /** 파일별로 지워진 줄. 줄 번호는 지워진 자리 바로 뒤에 오는 새 파일 줄 번호. */
    public static Map<String, List<DiffLine>> removedLines(String diff) {
        Map<String, List<DiffLine>> out = new LinkedHashMap<>();
        String path = null;
        int newLine = 0;
        boolean inHunk = false;
        for (String raw : diff.split("\n", -1)) {
            String line = raw.endsWith("\r") ? raw.substring(0, raw.length() - 1) : raw;
            Matcher hunk = HUNK.matcher(line);
            if (line.startsWith("diff --git ")) {
                path = null;
                inHunk = false;
            } else if (!inHunk && line.startsWith("+++ ")) {
                path = stripPrefix(line.substring(4).trim());
            } else if (hunk.matches()) {
                newLine = Integer.parseInt(hunk.group(1));
                inHunk = true;
            } else if (inHunk && line.startsWith("-")) {
                out.computeIfAbsent(path, k -> new ArrayList<>()).add(new DiffLine(newLine, false, line.substring(1)));
            } else if (inHunk && !line.startsWith("\\")) {
                newLine++;
            }
        }
        return out;
    }

    private static void add(List<FileDiff> files, String path, List<DiffLine> lines) {
        if (path == null || lines == null || lines.stream().noneMatch(DiffLine::added)) {
            return;
        }
        while (!lines.isEmpty() && lines.getLast().content().isEmpty() && !lines.getLast().added()) {
            lines.removeLast();
        }
        files.add(new FileDiff(path, Layer.of(path), List.copyOf(lines)));
    }

    private static String stripPrefix(String target) {
        return target.startsWith("b/") ? target.substring(2) : target;
    }
}
