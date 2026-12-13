package org.example.errorcollector.service;

import org.example.errorcollector.dto.ErrorIncidentMessage;

public interface ErrorIncidentPublisher {

    boolean isEnabled();

    void publish(ErrorIncidentMessage incident);
}
