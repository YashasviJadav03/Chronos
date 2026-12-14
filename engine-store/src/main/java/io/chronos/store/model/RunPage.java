package io.chronos.store.model;

import java.util.List;

public record RunPage(List<StoredRun> items, String nextCursor) {
}
