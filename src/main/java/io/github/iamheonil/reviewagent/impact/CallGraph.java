package io.github.iamheonil.reviewagent.impact;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 메서드 노드와 "누가 누구를 부르는지" 간선. 영향도는 호출된 쪽에서 부른 쪽으로 거슬러 올라가며 찾는다. */
public class CallGraph {

    private final Map<String, MethodNode> nodes = new HashMap<>();
    private final Map<String, Set<String>> callers = new HashMap<>();
    private final Map<String, List<MethodNode>> nodesByPath = new HashMap<>();

    void addNode(MethodNode node) {
        nodes.putIfAbsent(node.key(), node);
        nodesByPath.computeIfAbsent(node.path(), p -> new ArrayList<>()).add(node);
    }

    void addCall(String caller, String callee) {
        if (!caller.equals(callee)) {
            callers.computeIfAbsent(callee, k -> new LinkedHashSet<>()).add(caller);
        }
    }

    public MethodNode node(String key) {
        return nodes.get(key);
    }

    public Collection<MethodNode> nodes() {
        return nodes.values();
    }

    public Set<String> callersOf(String key) {
        return callers.getOrDefault(key, Set.of());
    }

    /** 파일에서 바뀐 줄을 포함하는 메서드들. */
    public List<MethodNode> methodsTouching(String path, Set<Integer> lines) {
        return nodesByPath.getOrDefault(path, List.of()).stream()
                .filter(n -> lines.stream().anyMatch(l -> l >= n.beginLine() && l <= n.endLine()))
                .toList();
    }
}
