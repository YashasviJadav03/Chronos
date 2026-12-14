package io.chronos.store.model;

import java.util.List;

public record RunDetail(StoredRun run, List<StoredStep> steps) {
}
