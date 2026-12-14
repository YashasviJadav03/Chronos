package io.chronos.core.model;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

public record WorkflowDefinition(
        String name,
        int version,
        List<WorkflowNode> nodes
) {
    public WorkflowDefinition {
        Objects.requireNonNull(name, "definition name is required");
        nodes = nodes == null ? List.of() : List.copyOf(nodes);
    }

    public Map<String, WorkflowNode> nodeMap() {
        return nodes.stream().collect(Collectors.toUnmodifiableMap(WorkflowNode::id, Function.identity()));
    }

    public Optional<WorkflowNode> findNode(String id) {
        return nodes.stream().filter(n -> n.id().equals(id)).findFirst();
    }
}
