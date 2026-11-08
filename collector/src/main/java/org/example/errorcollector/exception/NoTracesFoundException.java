package org.example.errorcollector.exception;

public class NoTracesFoundException extends RuntimeException {
    public NoTracesFoundException(String message) {
        super(message);
    }
}
