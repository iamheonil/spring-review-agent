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
 * @param removed 지워진 줄. 줄 번호는 지워진 자리 바로 뒤의 새 파일 줄 번호
 */
public record CodeView(FileDiff file, List<DiffLine> removed) {

    /** Java 로 읽지 못하는 파일(Mapper XML 등)은 바뀐 줄 앞뒤로 이만큼 보여 준다. */
    private static final int AROUND = 30;

    /** @param source 바뀐 뒤의 파일 전체. 코드를 못 받았으면 null 이고, 그때는 Diff 만 쓴다 */
    public static CodeView of(FileDiff file, String source, List<DiffLine> removed) {
        if (source == null) {
            return new CodeView(file, removed);
        }
        List<String> lines = source.lines().toList();
        Set<Integer> added = file.addedLineNumbers();
        Set<Integer> show = new TreeSet<>();
        file.lines().forEach(l -> show.add(l.lineNumber()));
        CompilationUnit unit = file.path().endsWith(".java") ? parse(source) : null;
        if (unit == null) {
            added.forEach(l -> addRange(show, l - AROUND, l + AROUND));
        } else {
            unit.findAll(TypeDeclaration.class).forEach(type -> showType(type, added, show));
        }
        List<DiffLine> wide = new ArrayList<>();
        for (int no : show) {
            if (no >= 1 && no <= lines.size()) {
                wide.add(new DiffLine(no, added.contains(no), lines.get(no - 1)));
            }
        }
        return new CodeView(new FileDiff(file.path(), file.layer(), wide), removed);
    }

    /** 바뀐 줄이 든 타입의 선언 줄, 필드 전부, 바뀐 줄이 든 메서드 전체. */
    private static void showType(TypeDeclaration<?> type, Set<Integer> added, Set<Integer> show) {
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
            }
        }
        addRange(show, line(type, false), line(type, false));
    }

    private static boolean touches(Node node, Set<Integer> added) {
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

    private static CompilationUnit parse(String source) {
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
