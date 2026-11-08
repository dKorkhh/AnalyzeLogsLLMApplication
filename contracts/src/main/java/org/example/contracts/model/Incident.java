package org.example.contracts.model;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class Incident {
    @NotBlank
    private String incidentId;

    @NotBlank
    private String fingerprint;

    @NotNull
    private IncidentStatus status;

    @NotNull
    private Instant detectedAt;

    @NotNull
    private Instant windowStartTime;

    @NotNull
    private Instant windowEndTime;

    @NotBlank
    private String primaryServiceName;

    private String summary;

    private List<ErrorEvent> errorEvents;
}
