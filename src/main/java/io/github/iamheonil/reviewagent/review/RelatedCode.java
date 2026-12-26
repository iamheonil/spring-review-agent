package io.github.iamheonil.reviewagent.review;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.body.BodyDeclaration;
import com.github.javaparser.ast.body.CallableDeclaration;
import com.github.javaparser.ast.body.ConstructorDeclaration;
import com.github.javaparser.ast.body.FieldDeclaration;
import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.body.TypeDeclaration;
import com.github.javaparser.ast.expr.MethodCallExpr;
import com.github.javaparser.ast.expr.MethodReferenceExpr;
import com.github.javaparser.ast.expr.NameExpr;
import com.github.javaparser.ast.type.ClassOrInterfaceType;

/**
 * 바뀐 코드가 부르는 다른 파일의 메서드와 필드를 찾아 준다. "이 값이 null 일 수 있나", "캐시 키가 무엇인가"는
 * 바뀐 파일만 봐서는 알 수 없기 때문이다. 타입 추론 없이 이름으로 찾는다: 바뀐 메서드에 나오는 타입 이름과 같은
 * 파일을 저장소에서 찾고, 그 안에서 바뀐 코드가 부르는 이름의 메서드·필드만 뽑는다.
 */
public class RelatedCode {

    private static final int MAX_LINES = 80;
    /** 이보다 긴 메서드는 선언 줄만 보여 준다. */
    private static final int MAX_BODY = 12;

    private final Map<String, List<Path>> filesByName = new HashMap<>();

    /** @param workspace 받아 둔 저장소 폴더. 없으면 아무것도 못 찾는 상태가 된다 */
    public RelatedCode(Path workspace) {
        if (!Files.isDirectory(workspace)) {
            return;
        }
        try {
            Files.walkFileTree(workspace, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                    String name = file.getFileName().toString();
                    if (attrs.isRegularFile() && name.endsWith(".java")) {
                        filesByName.computeIfAbsent(name.substring(0, name.length() - 5), k -> new ArrayList<>()).add(file);
                    }
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** @return 관련 코드. 못 찾으면 빈 문자열 */
    public String of(String source, Set<Integer> added) {
        CompilationUnit unit = source == null ? null : CodeView.parse(source);
        if (unit == null) {
            return "";
        }
        Set<String> types = new LinkedHashSet<>();
        Set<String> called = new LinkedHashSet<>();
        for (CallableDeclaration<?> m : callables(unit)) {
            if (!CodeView.touches(m, added)) {
                continue;
            }
            m.findAll(ClassOrInterfaceType.class).forEach(t -> types.add(t.getNameAsString()));
            m.findAll(NameExpr.class).forEach(n -> types.add(n.getNameAsString()));   // 정적 호출: DateTool.format(...)
            m.findAll(MethodCallExpr.class).forEach(c -> called.add(c.getNameAsString()));
            m.findAll(MethodReferenceExpr.class).forEach(c -> called.add(c.getIdentifier()));
        }
        // 필드로 들고 있는 것은 그 필드를 바뀐 메서드가 쓸 때만 본다
        for (FieldDeclaration f : unit.findAll(FieldDeclaration.class)) {
            if (f.getVariables().stream().anyMatch(v -> types.contains(v.getNameAsString()))) {
                f.findAll(ClassOrInterfaceType.class).forEach(t -> types.add(t.getNameAsString()));
            }
        }
        unit.getTypes().forEach(t -> types.remove(t.getNameAsString()));

        StringBuilder out = new StringBuilder();
        int left = MAX_LINES;
        for (String type : types) {
            Path file = locate(type, unit);
            if (file == null) {
                continue;
            }
            List<String> members = members(file, type, called);
            if (members.isEmpty() || members.size() + 1 > left) {
                continue;
            }
            left -= members.size() + 1;
            out.append("// ").append(type).append('\n');
            members.forEach(l -> out.append(l).append('\n'));
        }
        return out.toString();
    }

    private static List<CallableDeclaration<?>> callables(CompilationUnit unit) {
        List<CallableDeclaration<?>> out = new ArrayList<>(unit.findAll(MethodDeclaration.class));
        out.addAll(unit.findAll(ConstructorDeclaration.class));
        return out;
    }

    /** 이름이 같은 파일이 여럿이면 import 나 같은 패키지로 고르고, 그래도 모르면 쓰지 않는다. */
    private Path locate(String type, CompilationUnit unit) {
        List<Path> found = filesByName.getOrDefault(type, List.of());
        if (found.size() <= 1) {
            return found.isEmpty() ? null : found.getFirst();
        }
        String imported = unit.getImports().stream().filter(i -> !i.isAsterisk() && !i.isStatic())
                .map(i -> i.getNameAsString()).filter(n -> n.endsWith("." + type)).findFirst()
                .orElse(unit.getPackageDeclaration().map(p -> p.getNameAsString() + ".").orElse("") + type);
        List<Path> matched = found.stream().filter(p -> p.endsWith(Path.of(imported.replace('.', '/') + ".java"))).toList();
        return matched.size() == 1 ? matched.getFirst() : null;
    }

    private static List<String> members(Path file, String type, Set<String> called) {
        String source;
        try {
            source = Files.readString(file);
        } catch (IOException e) {
            return List.of();   // UTF-8 이 아닌 파일 등
        }
        CompilationUnit unit = CodeView.parse(source);
        if (unit == null) {
            return List.of();
        }
        List<String> lines = source.lines().toList();
        List<String> out = new ArrayList<>();
        for (TypeDeclaration<?> t : unit.getTypes()) {
            if (!t.getNameAsString().equals(type)) {
                continue;
            }
            for (BodyDeclaration<?> member : t.getMembers()) {
                if (member instanceof MethodDeclaration m && called.contains(m.getNameAsString()) && !plainAccessor(m)) {
                    out.addAll(code(m, lines));
                } else if (member instanceof FieldDeclaration f && f.getVariables().stream()
                        .anyMatch(v -> usedByAccessor(v.getNameAsString(), called))) {
                    out.add(field(f));
                }
            }
        }
        return out;
    }

    /** Lombok 처럼 getter 가 코드에 없을 수 있어서, getType() 을 부르면 type 필드를 보여 준다. */
    private static boolean usedByAccessor(String field, Set<String> called) {
        String cap = Character.toUpperCase(field.charAt(0)) + field.substring(1);
        return called.contains(field) || called.contains("get" + cap) || called.contains("is" + cap) || called.contains("set" + cap);
    }

    /** 값을 그대로 돌려주거나 넣기만 하는 getter·setter. 필드를 이미 보여 주므로 뺀다. */
    private static boolean plainAccessor(MethodDeclaration m) {
        return m.getNameAsString().matches("(get|is|set)[A-Z].*")
                && m.getBody().filter(b -> b.getStatements().size() == 1).map(b -> b.getStatement(0).toString())
                .filter(s -> s.matches("return (this\\.)?\\w+;|(this\\.)?\\w+ = \\w+;")).isPresent();
    }

    /** 설명용 애노테이션이 길어서, null 과 관계있는 것만 남기고 한 줄로 쓴다. */
    private static String field(FieldDeclaration f) {
        StringBuilder out = new StringBuilder("    ");
        f.getAnnotations().stream().filter(a -> a.getNameAsString().matches("NotNull|NonNull|NotBlank|NotEmpty|Nullable"))
                .forEach(a -> out.append('@').append(a.getNameAsString()).append(' '));
        f.getModifiers().forEach(out::append);
        return out.append(f.getCommonType()).append(' ')
                .append(f.getVariables().stream().map(Object::toString).collect(Collectors.joining(", "))).append(';').toString();
    }

    private static List<String> code(MethodDeclaration m, List<String> lines) {
        int begin = m.getBegin().orElseThrow().line;
        int end = m.getEnd().orElseThrow().line;
        if (end - begin + 1 > MAX_BODY) {
            return List.of("    " + m.getDeclarationAsString(true, true, true) + " { ... }");
        }
        return lines.subList(begin - 1, Math.min(end, lines.size()));
    }
}
