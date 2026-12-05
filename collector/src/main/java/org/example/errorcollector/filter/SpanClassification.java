package org.example.errorcollector.filter;

public enum SpanClassification {
    INFO,
    TIMEOUT_NOISE,
    GATEWAY_NOISE,
    RETRY_NOISE,
    ERROR;

    public boolean isError() {
        return this == ERROR;
    }

    public boolean isFailure() {
        return this != INFO;
    }

    public boolean isTransportNoise() {
        return this == TIMEOUT_NOISE || this == GATEWAY_NOISE;
    }
}
