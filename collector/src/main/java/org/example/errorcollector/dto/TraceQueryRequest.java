package org.example.errorcollector.dto;


import jakarta.validation.constraints.NotBlank;
import lombok.NonNull;

import java.time.Instant;

public record TraceQueryRequest(
        String service,
        @NonNull Instant from,
        @NonNull Instant to) {
}
