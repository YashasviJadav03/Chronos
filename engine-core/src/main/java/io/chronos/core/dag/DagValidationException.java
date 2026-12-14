package io.chronos.core.dag;

import java.util.List;

public class DagValidationException extends RuntimeException {
    private final List<String> errors;

    public DagValidationException(List<String> errors) {
        super("Invalid workflow definition: " + String.join("; ", errors));
        this.errors = List.copyOf(errors);
    }

    public List<String> getErrors() {
        return errors;
    }
}
