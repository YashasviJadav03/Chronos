package io.chronos.store.exception;

public class ConflictingStateException extends RuntimeException {
    public ConflictingStateException(String message) {
        super(message);
    }
}
