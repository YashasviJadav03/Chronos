package io.chronos.core.dag;

import io.chronos.core.model.WorkflowDefinition;
import io.chronos.core.model.WorkflowNode;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DagValidatorTest {

    private final DagValidator validator = new DagValidator();

    @Test
    void validatesOrderWorkflowAndReturnsTopologicalOrder() {
        WorkflowDefinition def = new WorkflowDefinition("order", 1, List.of(
                new WorkflowNode("reserve", "inventory.reserve", List.of(), "inventory.release", null, null, 30, 0, null, Map.of("itemId", "/itemId")),
                new WorkflowNode("charge", "payment.charge", List.of("reserve"), "payment.refund", null, null, 30, 0, null, Map.of()),
                new WorkflowNode("approval", "signal.wait", List.of("charge"), null, "approve", null, null, 0, null, Map.of()),
                new WorkflowNode("ship", "shipping.create", List.of("approval"), null, null, null, 30, 0, null, Map.of()),
                new WorkflowNode("notify", "email.send", List.of("ship"), null, null, null, 30, 0, null, Map.of())
        ));

        List<String> order = validator.validateAndSort(def);
        assertEquals(List.of("reserve", "charge", "approval", "ship", "notify"), order);
    }

    @Test
    void validatesDiamondDagOrdering() {
        WorkflowDefinition diamond = new WorkflowDefinition("diamond", 1, List.of(
                new WorkflowNode("join", "email.send", List.of("left", "right"), null, null, null, null, 0, null, Map.of()),
                new WorkflowNode("left", "payment.charge", List.of("root"), null, null, null, null, 0, null, Map.of()),
                new WorkflowNode("right", "inventory.reserve", List.of("root"), null, null, null, null, 0, null, Map.of()),
                new WorkflowNode("root", "shipping.create", List.of(), null, null, null, null, 0, null, Map.of())
        ));

        List<String> order = validator.validateAndSort(diamond);
        assertEquals(4, order.size());
        assertEquals("root", order.get(0));
        assertEquals("join", order.get(3));
        assertTrue(order.indexOf("left") < order.indexOf("join"));
        assertTrue(order.indexOf("right") < order.indexOf("join"));
    }

    @Test
    void rejectsCycles() {
        WorkflowDefinition cyclic = new WorkflowDefinition("cyclic", 1, List.of(
                new WorkflowNode("a", "inventory.reserve", List.of("b"), null, null, null, null, 0, null, Map.of()),
                new WorkflowNode("b", "payment.charge", List.of("a"), null, null, null, null, 0, null, Map.of())
        ));

        DagValidationException ex = assertThrows(DagValidationException.class, () -> validator.validateAndSort(cyclic));
        assertTrue(ex.getMessage().contains("cycle"));
    }

    @Test
    void rejectsUnknownDependenciesAndDuplicates() {
        WorkflowDefinition invalid = new WorkflowDefinition("bad", 1, List.of(
                new WorkflowNode("a", "inventory.reserve", List.of("missing"), null, null, null, null, 0, null, Map.of()),
                new WorkflowNode("a", "payment.charge", List.of(), null, null, null, null, 0, null, Map.of())
        ));

        DagValidationException ex = assertThrows(DagValidationException.class, () -> validator.validateAndSort(invalid));
        assertTrue(ex.getErrors().stream().anyMatch(e -> e.contains("duplicate node id")));
        assertTrue(ex.getErrors().stream().anyMatch(e -> e.contains("unknown dependency")));
    }

    @Test
    void rejectsInvalidInputMappingPointer() {
        WorkflowDefinition invalid = new WorkflowDefinition("bad-pointer", 1, List.of(
                new WorkflowNode("a", "inventory.reserve", List.of(), null, null, null, null, 0, null, Map.of("x", "not-a-pointer"))
        ));

        DagValidationException ex = assertThrows(DagValidationException.class, () -> validator.validateAndSort(invalid));
        assertTrue(ex.getErrors().stream().anyMatch(e -> e.contains("JSON pointer")));
    }
}
