package es.grupo18.urbanpulse.urbancontext.api;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.when;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import es.grupo18.urbanpulse.urbancontext.dto.ObservationDTO;
import es.grupo18.urbanpulse.urbancontext.dto.PageDTO;
import es.grupo18.urbanpulse.urbancontext.exception.ApiException;
import es.grupo18.urbanpulse.urbancontext.service.ObservationFetchService;

@WebMvcTest(ObservationController.class)
class ObservationControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private ObservationFetchService observationFetchService;

    private ObservationDTO sample() {
        return new ObservationDTO(
                1, "29067", 1, Instant.parse("2026-12-01T10:00:00Z"),
                22.5, 65.0, 12.0, 180.0, 0.0, 1013.2,
                Instant.parse("2026-12-01T10:05:00Z"));
    }

    @Test
    void listObservations_returns_paginated() throws Exception {
        PageDTO<ObservationDTO> page = new PageDTO<>(List.of(sample()), 1, 20, 0);
        when(observationFetchService.listObservations(isNull(), isNull(), isNull(), eq(0), eq(20)))
                .thenReturn(page);

        mockMvc.perform(get("/api/v1/urban-context/observations"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.content[0].featureId").value("29067"))
                .andExpect(jsonPath("$.content[0].temperatureCelsius").value(22.5));
    }

    @Test
    void listObservations_with_featureId_triggers_fetch_service() throws Exception {
        PageDTO<ObservationDTO> page = new PageDTO<>(List.of(sample()), 1, 20, 0);
        when(observationFetchService.listObservations(
                eq("29067"), isNull(), isNull(), eq(0), eq(20))).thenReturn(page);

        mockMvc.perform(get("/api/v1/urban-context/observations")
                        .param("featureId", "29067"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].featureId").value("29067"));
    }

    @Test
    void listObservations_with_time_range() throws Exception {
        PageDTO<ObservationDTO> page = new PageDTO<>(List.of(sample()), 1, 20, 0);
        when(observationFetchService.listObservations(
                isNull(),
                eq(Instant.parse("2026-12-01T00:00:00Z")),
                eq(Instant.parse("2026-12-01T23:59:59Z")),
                eq(0), eq(20)))
                .thenReturn(page);

        mockMvc.perform(get("/api/v1/urban-context/observations")
                        .param("from", "2026-12-01T00:00:00Z")
                        .param("to", "2026-12-01T23:59:59Z"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].featureId").value("29067"));
    }

    @Test
    void listObservations_invalid_page_returns_400() throws Exception {
        when(observationFetchService.listObservations(isNull(), isNull(), isNull(), eq(-1), eq(20)))
                .thenThrow(new ApiException(400, "page debe ser >= 0"));

        mockMvc.perform(get("/api/v1/urban-context/observations").param("page", "-1"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void getLatestObservation_found() throws Exception {
        when(observationFetchService.getLatest("29067")).thenReturn(sample());

        mockMvc.perform(get("/api/v1/urban-context/observations/latest")
                        .param("featureId", "29067"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.featureId").value("29067"))
                .andExpect(jsonPath("$.temperatureCelsius").value(22.5));
    }

    @Test
    void getLatestObservation_not_found_returns_404() throws Exception {
        when(observationFetchService.getLatest("missing"))
                .thenThrow(new ApiException(404, "No hay observaciones para la estación: missing"));

        mockMvc.perform(get("/api/v1/urban-context/observations/latest")
                        .param("featureId", "missing"))
                .andExpect(status().isNotFound());
    }

    @Test
    void getObservationById_found() throws Exception {
        when(observationFetchService.getObservationById(42)).thenReturn(sample());

        mockMvc.perform(get("/api/v1/urban-context/observations/42"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(1))
                .andExpect(jsonPath("$.featureId").value("29067"));
    }

    @Test
    void getObservationById_not_found_returns_404() throws Exception {
        when(observationFetchService.getObservationById(999))
                .thenThrow(new ApiException(404, "Observation no encontrada: 999"));

        mockMvc.perform(get("/api/v1/urban-context/observations/999"))
                .andExpect(status().isNotFound());
    }
}