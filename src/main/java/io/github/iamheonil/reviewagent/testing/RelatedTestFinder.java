package io.github.iamheonil.reviewagent.testing;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * 영향받는 클래스를 이름으로 참조하는 테스트 클래스를 찾는다.
 * 전체 테스트 대신 이것만 돌려서 리뷰 시간을 줄인다.
 */
public final class RelatedTestFinder {

    private static final Pattern PACKAGE = Pattern.compile("^\\s*package\\s+([\\w.]+)\\s*;", Pattern.MULTILINE);

    private RelatedTestFinder() {
    }

    /** @return 테스트 클래스의 전체 이름 (예: com.acme.order.OrderServiceTest) */
    public static List<String> find(Path root, Collection<String> affectedTypes) {
        if (affectedTypes.isEmpty()) {
            return List.of();
        }
        Pattern reference = Pattern.compile("\\b(" + String.join("|", affectedTypes.stream().map(Pattern::quote).toList()) + ")\\b");
        List<String> result = new ArrayList<>();
        try (Stream<Path> walk = Files.walk(root)) {
            for (Path file : walk.filter(Files::isRegularFile).sorted().toList()) {
                String rel = root.relativize(file).toString().replace('\\', '/');
                String name = file.getFileName().toString();
                if (!rel.contains("src/test/java/") || !name.endsWith(".java")
                        || !(name.endsWith("Test.java") || name.endsWith("Tests.java") || name.endsWith("IT.java"))) {
                    continue;
                }
                String source = Files.readString(file, StandardCharsets.UTF_8);
                if (reference.matcher(source).find()) {
                    Matcher pkg = PACKAGE.matcher(source);
                    String simple = name.substring(0, name.length() - 5);
                    result.add(pkg.find() ? pkg.group(1) + "." + simple : simple);
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return result;
    }
}
