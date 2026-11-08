package org.example.errorcollector.model.jaeger;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.Data;

import java.util.List;

@Data
@JsonIgnoreProperties(ignoreUnknown = true)
public class JaegerServicesResponse {
    @JsonAlias("data")
    private List<String> services;
}
