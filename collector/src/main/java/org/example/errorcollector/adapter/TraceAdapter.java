package org.example.errorcollector.adapter;

import org.example.errorcollector.dto.ErrorEvent;

import java.time.Instant;
import java.util.List;

public interface TraceAdapter {

    List<String> fetchServices();

    List<ErrorEvent> fetchTraces(String service, Instant from, Instant to);

    List<ErrorEvent> fetchAllTraces(Instant from, Instant to);
}
