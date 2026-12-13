package org.example.errorcollector.filter;

import org.example.errorcollector.dto.ErrorEvent;

import java.util.List;

public interface TraceErrorFilter {

    List<ErrorEvent> filter(List<ErrorEvent> events);

    List<TraceIncident> filterIncidents(List<ErrorEvent> events);
}
