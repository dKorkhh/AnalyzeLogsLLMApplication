package org.example.errorcollector.exception;

public class JaegerConnectionException extends RuntimeException {

    public JaegerConnectionException(String message, Throwable cause) {
        super(message, cause);
    }
}
