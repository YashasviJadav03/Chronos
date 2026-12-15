package io.chronos.core.dag;

import io.chronos.core.model.WorkflowDefinition;
import io.chronos.core.model.WorkflowNode;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Validates workflow definition structure, node contracts, and acyclic topology using Kahn's algorithm O(V+E).
 */
public final class DagValidator {

    public static final Set<String> DEFAULT_ALLOWED_TYPES = Set.of(
            "inventory.reserve",
            "inventory.release",
            "payment.charge",
            "payment.refund",
            "shipping.create",
            "email.send",
            "signal.wait",
            "timer.wait"
    );

    private final Set<String> allowedTypes;

    public DagValidator() {
        this(DEFAULT_ALLOWED_TYPES);
    }

    public DagValidator(Set<String> allowedTypes) {
        this.allowedTypes = Set.copyOf(allowedTypes);
    }

    /**
     * Validates the definition and returns node IDs in deterministic topological order.
     */
    public List<String> validateAndSort(WorkflowDefinition definition) {
        List<String> errors = new ArrayList<>();
        if (definition == null) {
            throw new DagValidationException(List.of("workflow definition must not be null"));
        }
        if (definition.name().isBlank()) {
            errors.add("definition name must not be blank");
        }
        if (definition.version() < 1) {
            errors.add("definition version must be >= 1");
        }
        if (definition.nodes().isEmpty()) {
            errors.add("workflow must contain at least one node");
        }

        Map<String, WorkflowNode> nodesById = new LinkedHashMap<>();
        for (WorkflowNode node : definition.nodes()) {
            if (node.id().isBlank()) {
                errors.add("node id must not be blank");
                continue;
            }
            if (nodesById.putIfAbsent(node.id(), node) != null) {
                errors.add("duplicate node id: " + node.id());
            }
            if (node.type().isBlank()) {
                errors.add("node " + node.id() + " has blank type");
            } else if (!allowedTypes.contains(node.type())) {
                errors.add("node " + node.id() + " has unsupported type: " + node.type());
            }
            if (node.isSignalWait() && (node.signal() == null || node.signal().isBlank())) {
                errors.add("signal.wait node " + node.id() + " requires non-blank signal name");
            }
            if (node.isTimerWait() && (node.timerSeconds() == null || node.timerSeconds() < 1)) {
                errors.add("timer.wait node " + node.id() + " requires timerSeconds >= 1");
            }
            if (node.timeoutSeconds() != null && node.timeoutSeconds() < 1) {
                errors.add("node " + node.id() + " timeoutSeconds must be >= 1");
            }
            if (node.compensate() != null && !node.compensate().isBlank() && !allowedTypes.contains(node.compensate())) {
                errors.add("node " + node.id() + " has unsupported compensation handler: " + node.compensate());
            }
            for (Map.Entry<String, String> entry : node.inputMapping().entrySet()) {
                if (entry.getKey() == null || entry.getKey().isBlank()
                        || entry.getValue() == null || !entry.getValue().startsWith("/")) {
                    errors.add("node " + node.id() + " has invalid JSON pointer inputMapping: " + entry.getKey());
                }
            }
        }

        // Validate dependencies and build Kahn's graph
        Map<String, Integer> inDegree = new LinkedHashMap<>();
        Map<String, List<String>> adjacency = new HashMap<>();
        for (String id : nodesById.keySet()) {
            inDegree.put(id, 0);
            adjacency.put(id, new ArrayList<>());
        }

        for (WorkflowNode node : nodesById.values()) {
            Set<String> seenDeps = new HashSet<>();
            for (String dep : node.dependsOn()) {
                if (dep.equals(node.id())) {
                    errors.add("node " + node.id() + " cannot depend on itself");
                    continue;
                }
                if (!nodesById.containsKey(dep)) {
                    errors.add("node " + node.id() + " references unknown dependency: " + dep);
                    continue;
                }
                if (seenDeps.add(dep)) {
                    adjacency.get(dep).add(node.id());
                    inDegree.compute(node.id(), (k, v) -> v + 1);
                }
            }
        }

        if (!errors.isEmpty()) {
            throw new DagValidationException(errors);
        }

        // Kahn's topological sort O(V + E)
        Deque<String> queue = new ArrayDeque<>();
        for (Map.Entry<String, Integer> entry : inDegree.entrySet()) {
            if (entry.getValue() == 0) {
                queue.addLast(entry.getKey());
            }
        }

        List<String> topoOrder = new ArrayList<>(nodesById.size());
        while (!queue.isEmpty()) {
            String current = queue.removeFirst();
            topoOrder.add(current);
            for (String neighbor : adjacency.get(current)) {
                int updated = inDegree.compute(neighbor, (k, v) -> v - 1);
                if (updated == 0) {
                    queue.addLast(neighbor);
                }
            }
        }

        if (topoOrder.size() != nodesById.size()) {
            throw new DagValidationException(List.of("workflow graph contains a cycle"));
        }

        return List.copyOf(topoOrder);
    }
}
