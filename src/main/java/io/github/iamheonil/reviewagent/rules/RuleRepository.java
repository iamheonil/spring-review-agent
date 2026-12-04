package io.github.iamheonil.reviewagent.rules;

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
import java.util.stream.Stream;

import io.github.iamheonil.reviewagent.ReviewProperties;
import org.springframework.stereotype.Component;

/**
 * 규칙 세트 폴더(rulesets/&lt;이름&gt;/*.md)를 읽는다. 폴더 하나가 규칙 세트 하나다.
 * 프로젝트마다 자기 표준 문서 폴더를 넣고 저장소에 연결하면 된다.
 */
@Component
public class RuleRepository {

    private final Path root;
    private volatile Map<String, Map<String, Rule>> cache;

    public RuleRepository(ReviewProperties properties) {
        this.root = Path.of(properties.rulesetsDir());
    }

    public List<String> rulesetNames() {
        return List.copyOf(load().keySet());
    }

    public List<Rule> rules(String ruleset) {
        return List.copyOf(load().getOrDefault(ruleset, Map.of()).values());
    }

    public Optional<Rule> find(String ruleset, String ruleId) {
        return Optional.ofNullable(load().getOrDefault(ruleset, Map.of()).get(ruleId));
    }

    public synchronized void reload() {
        cache = null;
    }

    private Map<String, Map<String, Rule>> load() {
        Map<String, Map<String, Rule>> current = cache;
        if (current != null) {
            return current;
        }
        synchronized (this) {
            if (cache == null) {
                cache = readAll();
            }
            return cache;
        }
    }

    private Map<String, Map<String, Rule>> readAll() {
        Map<String, Map<String, Rule>> result = new HashMap<>();
        if (!Files.isDirectory(root)) {
            return result;
        }
        try (Stream<Path> dirs = Files.list(root)) {
            for (Path dir : dirs.filter(Files::isDirectory).sorted().toList()) {
                String ruleset = dir.getFileName().toString();
                Map<String, Rule> rules = new java.util.LinkedHashMap<>();
                for (Path file : markdownFiles(dir)) {
                    String name = dir.relativize(file).toString();
                    for (Rule rule : RuleMarkdownParser.parse(ruleset, name, Files.readString(file, StandardCharsets.UTF_8))) {
                        Rule previous = rules.putIfAbsent(rule.id(), rule);
                        if (previous != null) {
                            throw new IllegalStateException("규칙 ID 중복: " + ruleset + "/" + rule.id()
                                    + " (" + previous.source() + ", " + rule.source() + ")");
                        }
                    }
                }
                result.put(ruleset, rules);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return result;
    }

    private static List<Path> markdownFiles(Path dir) throws IOException {
        try (Stream<Path> files = Files.walk(dir)) {
            return new ArrayList<>(files.filter(f -> f.toString().endsWith(".md"))
                    .filter(f -> !f.getFileName().toString().equalsIgnoreCase("README.md"))
                    .sorted()
                    .toList());
        }
    }
}
