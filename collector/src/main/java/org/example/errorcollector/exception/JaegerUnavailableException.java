package org.example.errorcollector.exception;

public class JaegerUnavailableException extends RuntimeException {
    public JaegerUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
