package es.grupo18.urbanpulse.urbancontext.api;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import es.grupo18.urbanpulse.urbancontext.dto.FeatureDTO;
import es.grupo18.urbanpulse.urbancontext.dto.PageDTO;
import es.grupo18.urbanpulse.urbancontext.exception.ApiException;
import es.grupo18.urbanpulse.urbancontext.service.FeatureService;

@WebMvcTest(FeatureController.class)
class FeatureControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private FeatureService featureService;

    private FeatureDTO sample(String featureId) {
        return new FeatureDTO(
                1, featureId, "hidrantes", "Hidrante 1", "hidrante", "agua",
                null, null, null, null, null,
                List.of(36.72), List.of(-4.42), "valid", Map.of("estado", "ok"));
    }

    @Test
    void listFeatures_without_filters_uses_type_query() throws Exception {
        PageDTO<FeatureDTO> page = new PageDTO<>(List.of(sample("f-1")), 1, 20, 0);
        when(featureService.getFeaturesByType(null, 0, 20)).thenReturn(page);

        mockMvc.perform(get("/api/v1/urban-context/features"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.content[0].featureId").value("f-1"));
    }

    @Test
    void listFeatures_with_type_filter() throws Exception {
        PageDTO<FeatureDTO> page = new PageDTO<>(List.of(sample("f-2")), 1, 20, 0);
        when(featureService.getFeaturesByType("hidrante", 0, 20)).thenReturn(page);

        mockMvc.perform(get("/api/v1/urban-context/features").param("type", "hidrante"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].featureId").value("f-2"));
    }

    @Test
    void listFeatures_with_source_filter() throws Exception {
        PageDTO<FeatureDTO> page = new PageDTO<>(List.of(sample("f-3")), 1, 20, 0);
        when(featureService.getFeaturesBySourceTable("hidrantes", 0, 20)).thenReturn(page);

        mockMvc.perform(get("/api/v1/urban-context/features").param("source", "hidrantes"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].featureId").value("f-3"));
    }

    @Test
    void listFeatures_with_proximity_uses_searchNearby() throws Exception {
        PageDTO<FeatureDTO> page = new PageDTO<>(List.of(sample("f-4")), 1, 20, 0);
        when(featureService.searchNearby(eq(36.72), eq(-4.42), eq(500), eq(null), eq(0), eq(20)))
                .thenReturn(page);

        mockMvc.perform(get("/api/v1/urban-context/features")
                        .param("lat", "36.72")
                        .param("lon", "-4.42")
                        .param("radiusMeters", "500"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].featureId").value("f-4"));
    }

    @Test
    void getFeatureById_found() throws Exception {
        when(featureService.getFeatureByFeatureId("f-9")).thenReturn(sample("f-9"));

        mockMvc.perform(get("/api/v1/urban-context/features/f-9"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.featureId").value("f-9"));
    }

    @Test
    void getFeatureById_not_found_returns_404() throws Exception {
        when(featureService.getFeatureByFeatureId("missing"))
                .thenThrow(new ApiException(404, "Feature no encontrada: missing"));

        mockMvc.perform(get("/api/v1/urban-context/features/missing"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("Feature no encontrada: missing"));
    }

    @Test
    void listFeatures_invalid_page_returns_400() throws Exception {
        when(featureService.getFeaturesByType(any(), anyInt(), anyInt()))
                .thenThrow(new ApiException(400, "page debe ser >= 0"));

        mockMvc.perform(get("/api/v1/urban-context/features").param("page", "-1"))
                .andExpect(status().isBadRequest());
    }
}