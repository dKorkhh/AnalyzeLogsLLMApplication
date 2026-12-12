package org.example.errorcollector.repository;

import org.example.errorcollector.model.ErrorEventEntity;
import org.springframework.data.mongodb.repository.MongoRepository;

import java.util.Collection;
import java.util.List;

public interface ErrorEventRepository extends MongoRepository<ErrorEventEntity, String> {

    List<ErrorEventEntity> findByTraceIdIn(Collection<String> traceIds);
}
