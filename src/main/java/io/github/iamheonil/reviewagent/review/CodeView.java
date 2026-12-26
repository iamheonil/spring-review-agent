package io.github.iamheonil.reviewagent.review;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import com.github.javaparser.JavaParser;
import com.github.javaparser.ParserConfiguration;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.Node;
import com.github.javaparser.ast.body.BodyDeclaration;
import com.github.javaparser.ast.body.CallableDeclaration;
import com.github.javaparser.ast.body.FieldDeclaration;
import com.github.javaparser.ast.body.InitializerDeclaration;
import com.github.javaparser.ast.body.TypeDeclaration;
import io.github.iamheonil.reviewagent.diff.DiffLine;
import io.github.iamheonil.reviewagent.diff.FileDiff;

/**
 * 버그를 찾을 때 모델에 보여 주는 코드. Diff 에는 바뀐 줄 앞뒤 3줄만 있어서 필드 타입이나 메서드 전체를 볼 수 없다.
 * 그래서 바뀐 줄이 든 메서드 전체와 필드 선언을 붙이고, 지워진 줄도 함께 준다 (고치다가 빠뜨린 조건을 비교할 수 있게).
 *
 * @param file    바뀐 줄이 든 메서드와 필드까지 넓힌 코드
 * @param methods 그중 바뀐 줄이 든 메서드의 {첫 줄, 끝 줄}. 코드가 길면 메서드 단위로 나눠 묻는다
 * @param removed 지워진 줄. 줄 번호는 지워진 자리 바로 뒤의 새 파일 줄 번호
 * @param related 바뀐 메서드가 부르는 다른 파일의 메서드·필드 ({@link RelatedCode})
 */
public record CodeView(FileDiff file, List<int[]> methods, List<DiffLine> removed, String related) {

    /** Java 로 읽지 못하는 파일(Mapper XML 등)은 바뀐 줄 앞뒤로 이만큼 보여 준다. */
    private static final int AROUND = 30;
    /** 한 번에 물을 때 메서드 줄 수의 합. 여러 메서드를 한꺼번에 주면 뒤쪽을 대충 보고, 답도 늦게 끝난다. */
    private static final int MAX_METHOD_LINES = 120;

    /** @param source 바뀐 뒤의 파일 전체. 코드를 못 받았으면 null 이고, 그때는 Diff 만 쓴다 */
    public static CodeView of(FileDiff file, String source, List<DiffLine> removed, String related) {
        if (source == null) {
            return new CodeView(file, List.of(), removed, related);
        }
        List<String> lines = source.lines().toList();
        Set<Integer> added = file.addedLineNumbers();
        Set<Integer> show = new TreeSet<>();
        file.lines().forEach(l -> show.add(l.lineNumber()));
        List<int[]> methods = new ArrayList<>();
        CompilationUnit unit = file.path().endsWith(".java") ? parse(source) : null;
        if (unit == null) {
            added.forEach(l -> addRange(show, l - AROUND, l + AROUND));
        } else {
            unit.findAll(TypeDeclaration.class).forEach(type -> showType(type, added, show, methods));
        }
        List<DiffLine> wide = new ArrayList<>();
        for (int no : show) {
            if (no >= 1 && no <= lines.size()) {
                wide.add(new DiffLine(no, added.contains(no), lines.get(no - 1)));
            }
        }
        return new CodeView(new FileDiff(file.path(), file.layer(), wide), methods, removed, related);
    }

    /** 한 번에 물을 조각들. 필드와 타입 선언은 조각마다 넣고, 메서드는 {@link #MAX_METHOD_LINES} 줄씩 나눠 담는다. */
    public List<FileDiff> parts() {
        List<List<int[]>> groups = new ArrayList<>();
        int size = 0;
        for (int[] m : methods) {
            int length = m[1] - m[0] + 1;
            if (groups.isEmpty() || size + length > MAX_METHOD_LINES) {
                groups.add(new ArrayList<>());
                size = 0;
            }
            groups.getLast().add(m);
            size += length;
        }
        if (groups.size() <= 1) {
            return LlmStandardsJudge.windows(file);
        }
        List<FileDiff> out = new ArrayList<>();
        for (List<int[]> group : groups) {
            List<DiffLine> part = file.lines().stream()
                    .filter(l -> in(group, l.lineNumber()) || !in(methods, l.lineNumber())).toList();
            out.addAll(LlmStandardsJudge.windows(new FileDiff(file.path(), file.layer(), part)));
        }
        return out;
    }

    private static boolean in(List<int[]> ranges, int line) {
        return ranges.stream().anyMatch(r -> line >= r[0] && line <= r[1]);
    }

    /** 바뀐 줄이 든 타입의 선언 줄, 필드 전부, 바뀐 줄이 든 메서드 전체. */
    private static void showType(TypeDeclaration<?> type, Set<Integer> added, Set<Integer> show, List<int[]> methods) {
        if (!touches(type, added)) {
            return;
        }
        int begin = line(type, true);
        int name = type.getName().getBegin().map(p -> p.line).orElse(begin);
        addRange(show, begin, name);
        for (Object o : type.getMembers()) {
            BodyDeclaration<?> member = (BodyDeclaration<?>) o;
            boolean body = member instanceof CallableDeclaration<?> || member instanceof InitializerDeclaration;
            if (member instanceof FieldDeclaration || body && touches(member, added)) {
                addRange(show, line(member, true), line(member, false));
                if (body) {
                    methods.add(new int[]{line(member, true), line(member, false)});
                }
            }
        }
        addRange(show, line(type, false), line(type, false));
    }

    static boolean touches(Node node, Set<Integer> added) {
        int begin = line(node, true);
        int end = line(node, false);
        return added.stream().anyMatch(l -> l >= begin && l <= end);
    }

    private static int line(Node node, boolean begin) {
        return (begin ? node.getBegin() : node.getEnd()).map(p -> p.line).orElse(0);
    }

    private static void addRange(Set<Integer> show, int from, int to) {
        for (int i = Math.max(1, from); i <= to; i++) {
            show.add(i);
        }
    }

    static CompilationUnit parse(String source) {
        return new JavaParser(new ParserConfiguration().setLanguageLevel(ParserConfiguration.LanguageLevel.JAVA_21))
                .parse(source).getResult().filter(u -> !u.getTypes().isEmpty()).orElse(null);
    }

    /** 줄 번호와 함께 보여 줄 형태. 중간에 건너뛴 곳은 "..." 로 표시하고, 지워진 줄은 원래 있던 자리에 "-" 로 끼워 넣는다. */
    static String render(FileDiff part, List<DiffLine> removed) {
        StringBuilder out = new StringBuilder();
        int previous = -1;
        for (DiffLine l : part.lines()) {
            if (previous > 0 && l.lineNumber() > previous + 1) {
                out.append("...\n");
            }
            for (DiffLine r : removed) {
                if (r.lineNumber() == l.lineNumber()) {
                    out.append("     - ").append(r.content()).append('\n');
                }
            }
            out.append('L').append(l.lineNumber()).append(l.added() ? " + " : "   ").append(l.content()).append('\n');
            previous = l.lineNumber();
        }
        return out.toString();
    }
}
