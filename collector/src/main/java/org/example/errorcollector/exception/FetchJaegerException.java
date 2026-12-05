package org.example.errorcollector.exception;

public class FetchJaegerException extends RuntimeException {
    public FetchJaegerException(String message) {
        super(message);
    }

    public FetchJaegerException(String message, Throwable cause) {
        super(message, cause);
    }
}
