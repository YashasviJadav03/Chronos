package io.chronos.api.error;

import java.util.List;

public record ApiError(
        String code,
        String message,
        String requestId,
        List<String> details
) {
}
