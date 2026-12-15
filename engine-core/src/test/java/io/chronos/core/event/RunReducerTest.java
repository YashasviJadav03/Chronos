package io.chronos.core.event;

import io.chronos.core.model.RunStatus;
import io.chronos.core.model.StepStatus;
import io.chronos.core.state.InvalidTransitionException;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class RunReducerTest {

    @Test
    void deterministicReplayProducesIdenticalState() {
        UUID runId = UUID.fromString("11111111-1111-1111-1111-111111111111");
        Instant t0 = Instant.parse("2026-12-14T10:00:00Z");

        RunProjection initial = RunProjection.empty(runId, List.of("reserve", "charge", "ship"), t0);
        List<WorkflowEvent> stream = List.of(
                new WorkflowEvent(runId, 1, WorkflowEventType.RUN_CREATED, t0, null, Map.of()),
                new WorkflowEvent(runId, 2, WorkflowEventType.RUN_STARTED, t0.plusSeconds(1), null, Map.of()),
                new WorkflowEvent(runId, 3, WorkflowEventType.STEP_READY, t0.plusSeconds(1), "reserve", Map.of()),
                new WorkflowEvent(runId, 4, WorkflowEventType.STEP_LEASED, t0.plusSeconds(2), "reserve", Map.of("workerId", "w-1", "fence", 1, "attempt", 1)),
                new WorkflowEvent(runId, 5, WorkflowEventType.STEP_SUCCEEDED, t0.plusSeconds(3), "reserve", Map.of("result", Map.of("reserved", true))),
                new WorkflowEvent(runId, 6, WorkflowEventType.STEP_READY, t0.plusSeconds(3), "charge", Map.of()),
                new WorkflowEvent(runId, 7, WorkflowEventType.STEP_LEASED, t0.plusSeconds(4), "charge", Map.of("workerId", "w-1", "fence", 1, "attempt", 1)),
                new WorkflowEvent(runId, 8, WorkflowEventType.STEP_RETRY_SCHEDULED, t0.plusSeconds(5), "charge", Map.of("errorCode", "TIMEOUT", "availableAt", t0.plusSeconds(6).toString())),
                new WorkflowEvent(runId, 9, WorkflowEventType.STEP_READY, t0.plusSeconds(6), "charge", Map.of()),
                new WorkflowEvent(runId, 10, WorkflowEventType.STEP_LEASED, t0.plusSeconds(7), "charge", Map.of("workerId", "w-2", "fence", 2, "attempt", 2)),
                new WorkflowEvent(runId, 11, WorkflowEventType.STEP_SUCCEEDED, t0.plusSeconds(8), "charge", Map.of("result", Map.of("txId", "tx-99"))),
                new WorkflowEvent(runId, 12, WorkflowEventType.STEP_READY, t0.plusSeconds(8), "ship", Map.of()),
                new WorkflowEvent(runId, 13, WorkflowEventType.STEP_LEASED, t0.plusSeconds(9), "ship", Map.of("workerId", "w-2", "fence", 1, "attempt", 1)),
                new WorkflowEvent(runId, 14, WorkflowEventType.STEP_FAILED, t0.plusSeconds(10), "ship", Map.of("errorCode", "CARRIER_DOWN")),
                new WorkflowEvent(runId, 15, WorkflowEventType.COMPENSATION_STARTED, t0.plusSeconds(10), null, Map.of()),
                new WorkflowEvent(runId, 16, WorkflowEventType.STEP_COMPENSATING, t0.plusSeconds(10), "charge", Map.of()),
                new WorkflowEvent(runId, 17, WorkflowEventType.STEP_COMPENSATED, t0.plusSeconds(11), "charge", Map.of()),
                new WorkflowEvent(runId, 18, WorkflowEventType.STEP_COMPENSATING, t0.plusSeconds(11), "reserve", Map.of()),
                new WorkflowEvent(runId, 19, WorkflowEventType.STEP_COMPENSATED, t0.plusSeconds(12), "reserve", Map.of()),
                new WorkflowEvent(runId, 20, WorkflowEventType.RUN_COMPENSATED, t0.plusSeconds(12), null, Map.of())
        );

        RunProjection replay1 = RunReducer.reduce(initial, stream);
        RunProjection replay2 = RunReducer.reduce(initial, stream);

        assertEquals(replay1, replay2);
        assertEquals(RunStatus.COMPENSATED, replay1.status());
        assertEquals(20L, replay1.lastSeq());
        assertEquals(StepStatus.COMPENSATED, replay1.steps().get("reserve").status());
        assertEquals(StepStatus.COMPENSATED, replay1.steps().get("charge").status());
        assertEquals(2, replay1.steps().get("charge").attempt());
        assertEquals(2L, replay1.steps().get("charge").fencingToken());
        assertEquals(StepStatus.FAILED, replay1.steps().get("ship").status());
    }

    @Test
    void rejectsNonContiguousSequenceAndIllegalTransition() {
        UUID runId = UUID.randomUUID();
        Instant t0 = Instant.parse("2026-12-14T10:00:00Z");
        RunProjection initial = RunProjection.empty(runId, List.of("a"), t0);

        assertThrows(IllegalStateException.class, () -> RunReducer.apply(
                initial, new WorkflowEvent(runId, 2, WorkflowEventType.RUN_CREATED, t0, null, Map.of())));

        assertThrows(InvalidTransitionException.class, () -> RunReducer.apply(
                initial, new WorkflowEvent(runId, 1, WorkflowEventType.RUN_SUCCEEDED, t0, null, Map.of())));
    }
}
