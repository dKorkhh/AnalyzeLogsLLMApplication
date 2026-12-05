package org.example.errorcollector.controller;

import org.example.errorcollector.adapter.TraceAdapter;
import org.example.errorcollector.dto.ErrorEvent;
import org.example.errorcollector.exception.GlobalExceptionHandler;
import org.example.errorcollector.exception.JaegerConnectionException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class TraceControllerTest {

    @Mock
    private TraceAdapter traceAdapter;

    @InjectMocks
    private TraceController traceController;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        LocalValidatorFactoryBean validator = new LocalValidatorFactoryBean();
        validator.afterPropertiesSet();

        mockMvc = MockMvcBuilders.standaloneSetup(traceController)
                .setControllerAdvice(new GlobalExceptionHandler())
                .setValidator(validator)
                .build();
    }

    @Test
    void getServices_shouldReturnServices() throws Exception {
        when(traceAdapter.fetchServices()).thenReturn(List.of("frontend", "cart"));

        mockMvc.perform(get("/api/traces/services"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0]").value("frontend"))
                .andExpect(jsonPath("$[1]").value("cart"));
    }

    @Test
    void getTraces_withoutParams_shouldDefaultToLastOneHourAndFetchAllTraces() throws Exception {
        when(traceAdapter.fetchAllTraces(any(), any())).thenReturn(List.of());

        mockMvc.perform(get("/api/traces"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isArray());

        ArgumentCaptor<Instant> fromCaptor = ArgumentCaptor.forClass(Instant.class);
        ArgumentCaptor<Instant> toCaptor = ArgumentCaptor.forClass(Instant.class);
        verify(traceAdapter).fetchAllTraces(fromCaptor.capture(), toCaptor.capture());

        assertThat(Duration.between(fromCaptor.getValue(), toCaptor.getValue()))
                .isEqualTo(Duration.ofHours(1));
    }

    @Test
    void getTraces_withServiceAndWindow_shouldFetchTracesForService() throws Exception {
        Instant from = Instant.parse("2026-12-03T18:00:00Z");
        Instant to = Instant.parse("2026-12-03T20:00:00Z");
        ErrorEvent event = new ErrorEvent("trace-1", null, List.of());

        when(traceAdapter.fetchTraces("frontend", from, to)).thenReturn(List.of(event));

        mockMvc.perform(get("/api/traces")
                        .param("service", "frontend")
                        .param("from", from.toString())
                        .param("to", to.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].traceId").value("trace-1"));

        verify(traceAdapter).fetchTraces("frontend", from, to);
    }

    @Test
    void getTraces_whenFromIsAfterTo_shouldReturnBadRequestFromValidation() throws Exception {
        mockMvc.perform(get("/api/traces")
                        .param("service", "frontend")
                        .param("from", "2026-12-03T20:00:00Z")
                        .param("to", "2026-12-03T18:00:00Z"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("'from' must not be after 'to'"));

        verifyNoInteractions(traceAdapter);
    }

    @Test
    void getServices_whenJaegerConnectionFails_shouldReturnServiceUnavailable() throws Exception {
        when(traceAdapter.fetchServices())
                .thenThrow(new JaegerConnectionException("Jaeger unreachable", new RuntimeException()));

        mockMvc.perform(get("/api/traces/services"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.detail").value("Jaeger unreachable"));
    }

    @Test
    void getTraces_whenIllegalArgumentThrown_shouldReturnBadRequest() throws Exception {
        when(traceAdapter.fetchAllTraces(any(), any()))
                .thenThrow(new IllegalArgumentException("Invalid query parameter"));

        mockMvc.perform(get("/api/traces"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("Invalid query parameter"));
    }
}
