package io.github.iamheonil.reviewagent.impact;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import com.github.javaparser.JavaParser;
import com.github.javaparser.ParseResult;
import com.github.javaparser.ParserConfiguration;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.body.ClassOrInterfaceDeclaration;
import com.github.javaparser.ast.body.FieldDeclaration;
import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.body.Parameter;
import com.github.javaparser.ast.body.VariableDeclarator;
import com.github.javaparser.ast.expr.AnnotationExpr;
import com.github.javaparser.ast.expr.Expression;
import com.github.javaparser.ast.expr.MethodCallExpr;
import com.github.javaparser.ast.expr.NameExpr;
import com.github.javaparser.ast.expr.NormalAnnotationExpr;
import com.github.javaparser.ast.expr.SingleMemberAnnotationExpr;
import com.github.javaparser.ast.expr.StringLiteralExpr;
import com.github.javaparser.ast.expr.ThisExpr;
import com.github.javaparser.ast.expr.FieldAccessExpr;
import com.github.javaparser.ast.expr.VariableDeclarationExpr;

/**
 * 소스 폴더를 읽어 호출 그래프를 만든다.
 * 타입 추론기(symbol solver) 없이 필드·파라미터·지역 변수의 선언 타입으로 호출 대상을 찾는다.
 * Spring 의 생성자 주입 구조(Controller → Service(인터페이스/구현) → Mapper)는 이것으로 충분히 따라간다.
 * Mapper XML 은 namespace 와 SQL id 로 Mapper 인터페이스 메서드와 이어 준다.
 */
public final class CallGraphBuilder {

    private static final Set<String> MAPPINGS = Set.of(
            "RequestMapping", "GetMapping", "PostMapping", "PutMapping", "DeleteMapping", "PatchMapping");
    private static final Pattern NAMESPACE = Pattern.compile("<mapper\\s+[^>]*namespace\\s*=\\s*\"([^\"]+)\"");
    private static final Pattern STATEMENT_OPEN = Pattern.compile("<(select|insert|update|delete)\\b[^>]*\\bid\\s*=\\s*\"([^\"]+)\"");
    private static final Pattern STATEMENT_CLOSE = Pattern.compile("</(select|insert|update|delete)>");

    private CallGraphBuilder() {
    }

    public static CallGraph build(Path root) {
        List<Path> files = sourceFiles(root);
        JavaParser parser = new JavaParser(new ParserConfiguration()
                .setLanguageLevel(ParserConfiguration.LanguageLevel.JAVA_21));

        Map<String, TypeInfo> types = new HashMap<>();
        // 파일을 두 번 읽는다 (타입 모으기 → 호출 찾기). 한 번에 읽어 모두 들고 있으면 파일이 수천 개인 저장소에서 메모리가 모자란다
        for (Path file : files) {
            String rel = root.relativize(file).toString().replace('\\', '/');
            if (rel.endsWith(".java") && !isTest(rel)) {
                parseJava(parser, file).ifPresent(cu -> cu.findAll(ClassOrInterfaceDeclaration.class)
                        .forEach(c -> types.put(c.getNameAsString(), new TypeInfo(c.getNameAsString(), c.isInterface(),
                                c.getImplementedTypes().stream().map(t -> t.getNameAsString()).toList()))));
            }
        }

        CallGraph graph = new CallGraph();
        Map<String, List<String>> implementors = new HashMap<>();
        types.values().forEach(t -> t.interfaces().forEach(i -> implementors.computeIfAbsent(i, k -> new ArrayList<>()).add(t.name())));

        for (Path file : files) {
            String rel = root.relativize(file).toString().replace('\\', '/');
            if (rel.endsWith(".java") && !isTest(rel)) {
                parseJava(parser, file).ifPresent(cu -> cu.findAll(ClassOrInterfaceDeclaration.class)
                        .forEach(cls -> addClass(graph, rel, cls, types, implementors)));
            }
        }
        for (Path file : files) {
            String rel = root.relativize(file).toString().replace('\\', '/');
            if (rel.endsWith(".xml") && !isTest(rel)) {
                addMapperXml(graph, rel, file);
            }
        }
        return graph;
    }

    private static void addClass(CallGraph graph, String path, ClassOrInterfaceDeclaration cls,
                                 Map<String, TypeInfo> types, Map<String, List<String>> implementors) {
        String className = cls.getNameAsString();
        String basePath = mappingPath(cls.getAnnotations()).orElse("");
        Map<String, String> fieldTypes = new HashMap<>();
        for (FieldDeclaration f : cls.getFields()) {
            for (VariableDeclarator v : f.getVariables()) {
                fieldTypes.put(v.getNameAsString(), v.getType().asString().replaceAll("<.*>", ""));
            }
        }

        for (MethodDeclaration m : cls.getMethods()) {
            if (m.findAncestor(ClassOrInterfaceDeclaration.class).orElse(null) != cls) {
                continue;   // 안쪽 클래스의 메서드는 그 클래스에서 처리
            }
            String key = className + "#" + m.getNameAsString();
            int begin = m.getBegin().map(b -> b.line).orElse(0);
            int end = m.getEnd().map(e -> e.line).orElse(begin);
            graph.addNode(new MethodNode(key, path, begin, end, endpoint(basePath, m)));

            Map<String, String> localTypes = new HashMap<>(fieldTypes);
            for (Parameter param : m.getParameters()) {
                localTypes.put(param.getNameAsString(), param.getType().asString().replaceAll("<.*>", ""));
            }
            m.findAll(VariableDeclarationExpr.class).forEach(v -> v.getVariables().forEach(d ->
                    localTypes.put(d.getNameAsString(), d.getType().asString().replaceAll("<.*>", ""))));

            for (MethodCallExpr call : m.findAll(MethodCallExpr.class)) {
                for (String target : targetTypes(call, className, localTypes, types, implementors)) {
                    graph.addCall(key, target + "#" + call.getNameAsString());
                }
            }
        }
    }

    private static List<String> targetTypes(MethodCallExpr call, String self, Map<String, String> localTypes,
                                            Map<String, TypeInfo> types, Map<String, List<String>> implementors) {
        Optional<Expression> scope = call.getScope();
        String type;
        if (scope.isEmpty() || scope.get() instanceof ThisExpr) {
            type = self;
        } else if (scope.get() instanceof NameExpr name) {
            type = localTypes.get(name.getNameAsString());
        } else if (scope.get() instanceof FieldAccessExpr fa && fa.getScope() instanceof ThisExpr) {
            type = localTypes.get(fa.getNameAsString());
        } else {
            return List.of();
        }
        if (type == null || !types.containsKey(type)) {
            return List.of();   // 라이브러리 타입이거나 모르는 타입
        }
        List<String> targets = new ArrayList<>();
        targets.add(type);
        targets.addAll(implementors.getOrDefault(type, List.of()));
        return targets;
    }

    private static String endpoint(String basePath, MethodDeclaration m) {
        for (AnnotationExpr a : m.getAnnotations()) {
            String name = a.getNameAsString();
            if (MAPPINGS.contains(name)) {
                String verb = name.equals("RequestMapping") ? "ANY" : name.replace("Mapping", "").toUpperCase();
                String path = mappingPath(List.of(a)).orElse("");
                return verb + " " + (basePath + path).replaceAll("//+", "/");
            }
        }
        return null;
    }

    private static Optional<String> mappingPath(List<AnnotationExpr> annotations) {
        for (AnnotationExpr a : annotations) {
            if (!MAPPINGS.contains(a.getNameAsString())) {
                continue;
            }
            if (a instanceof SingleMemberAnnotationExpr s && s.getMemberValue() instanceof StringLiteralExpr lit) {
                return Optional.of(lit.getValue());
            }
            if (a instanceof NormalAnnotationExpr n) {
                return n.getPairs().stream()
                        .filter(p -> p.getNameAsString().equals("value") || p.getNameAsString().equals("path"))
                        .map(p -> p.getValue())
                        .filter(v -> v instanceof StringLiteralExpr)
                        .map(v -> ((StringLiteralExpr) v).getValue())
                        .findFirst();
            }
            return Optional.of("");
        }
        return Optional.empty();
    }

    /** Mapper XML 문장 하나를 "Mapper인터페이스#id" 노드로 만들고, 인터페이스 메서드가 그 문장을 부르는 것으로 잇는다. */
    private static void addMapperXml(CallGraph graph, String path, Path file) {
        List<String> lines;
        try {
            lines = Files.readAllLines(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            return;
        }
        String namespace = null;
        String openId = null;
        int openLine = 0;
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            if (namespace == null) {
                Matcher ns = NAMESPACE.matcher(line);
                if (ns.find()) {
                    namespace = ns.group(1).substring(ns.group(1).lastIndexOf('.') + 1);
                }
            }
            Matcher open = STATEMENT_OPEN.matcher(line);
            if (namespace != null && open.find()) {
                openId = open.group(2);
                openLine = i + 1;
            }
            if (openId != null && STATEMENT_CLOSE.matcher(line).find()) {
                String key = namespace + "#" + openId + "@xml";
                graph.addNode(new MethodNode(key, path, openLine, i + 1, null));
                graph.addCall(namespace + "#" + openId, key);
                openId = null;
            }
        }
    }

    private static Optional<CompilationUnit> parseJava(JavaParser parser, Path file) {
        try {
            ParseResult<CompilationUnit> result = parser.parse(file);
            return result.getResult();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static List<Path> sourceFiles(Path root) {
        try (Stream<Path> walk = Files.walk(root)) {
            return walk.filter(Files::isRegularFile)
                    .filter(p -> {
                        String s = p.toString().replace('\\', '/');
                        return (s.endsWith(".java") || s.endsWith(".xml"))
                                && !s.contains("/build/") && !s.contains("/target/") && !s.contains("/.git/")
                                && !s.contains("/node_modules/");
                    })
                    .sorted()
                    .toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static boolean isTest(String rel) {
        return rel.contains("src/test/");
    }

    private record TypeInfo(String name, boolean isInterface, List<String> interfaces) {
    }

}
