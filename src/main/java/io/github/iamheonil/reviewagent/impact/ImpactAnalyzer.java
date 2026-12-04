package io.github.iamheonil.reviewagent.impact;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import io.github.iamheonil.reviewagent.diff.FileDiff;

/** 바뀐 메서드에서 호출한 쪽으로 거슬러 올라가 HTTP 진입점까지의 경로를 찾는다. */
public final class ImpactAnalyzer {

    static final int MAX_DEPTH = 8;
    static final int MAX_PATHS = 15;

    private ImpactAnalyzer() {
    }

    public static ImpactResult analyze(CallGraph graph, List<FileDiff> files) {
        Set<String> changed = new LinkedHashSet<>();
        Set<String> affectedTypes = new TreeSet<>();
        for (FileDiff file : files) {
            for (MethodNode m : graph.methodsTouching(file.path(), file.addedLineNumbers())) {
                changed.add(m.key());
            }
            String name = file.path().substring(file.path().lastIndexOf('/') + 1);
            if (name.endsWith(".java")) {
                affectedTypes.add(name.substring(0, name.length() - 5));
            }
        }

        List<String> paths = new ArrayList<>();
        for (String start : changed) {
            Deque<List<String>> queue = new ArrayDeque<>();
            queue.add(List.of(start));
            Set<String> visited = new LinkedHashSet<>(Set.of(start));
            while (!queue.isEmpty() && paths.size() < MAX_PATHS) {
                List<String> path = queue.poll();
                String head = path.getLast();
                affectedTypes.add(typeOf(head));
                Set<String> callers = graph.callersOf(head);
                MethodNode node = graph.node(head);
                if (node != null && node.endpoint() != null) {
                    paths.add(render(graph, path));
                    continue;
                }
                if (callers.isEmpty() || path.size() > MAX_DEPTH) {
                    if (path.size() > 1) {
                        paths.add(render(graph, path));
                    }
                    continue;
                }
                for (String caller : callers) {
                    if (visited.add(caller)) {
                        List<String> next = new ArrayList<>(path);
                        next.add(caller);
                        queue.add(next);
                    }
                }
            }
        }
        return new ImpactResult(List.copyOf(changed), List.copyOf(new LinkedHashSet<>(paths)), Set.copyOf(affectedTypes));
    }

    /** 진입점부터 바뀐 메서드 순으로 보여 준다. */
    private static String render(CallGraph graph, List<String> path) {
        List<String> reversed = new ArrayList<>(path.reversed());
        MethodNode entry = graph.node(reversed.getFirst());
        String prefix = entry != null && entry.endpoint() != null ? entry.endpoint() + " → " : "";
        return prefix + String.join(" → ", reversed.stream().map(k -> k.replace("@xml", " (SQL)")).toList());
    }

    private static String typeOf(String key) {
        return key.substring(0, key.indexOf('#'));
    }
}
