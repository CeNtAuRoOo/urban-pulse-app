package es.grupo18.urbanpulse.urbancontext.api;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;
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
import es.grupo18.urbanpulse.urbancontext.service.AdminAreaService;

@WebMvcTest(AdminAreaController.class)
class AdminAreaControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private AdminAreaService adminAreaService;

    private FeatureDTO area(String id, String type) {
        return new FeatureDTO(1, id, "barrios", "Área " + id, type, null,
                null, null, null, null, null,
                List.of(36.72), List.of(-4.42), "valid", Map.of());
    }

    @Test
    void listNeighborhoods_returns_paginated() throws Exception {
        PageDTO<FeatureDTO> page = new PageDTO<>(List.of(area("b-1", "barrio")), 1, 20, 0);
        when(adminAreaService.listNeighborhoods(0, 20)).thenReturn(page);

        mockMvc.perform(get("/api/v1/urban-context/neighborhoods"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].type").value("barrio"));
    }

    @Test
    void listDistricts_returns_paginated() throws Exception {
        PageDTO<FeatureDTO> page = new PageDTO<>(List.of(area("d-1", "distrito")), 1, 20, 0);
        when(adminAreaService.listDistricts(0, 20)).thenReturn(page);

        mockMvc.perform(get("/api/v1/urban-context/districts"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].type").value("distrito"));
    }

    @Test
    void lookupArea_found_returns_200() throws Exception {
        when(adminAreaService.lookupArea(eq(36.72), eq(-4.42), eq(null)))
                .thenReturn(Optional.of(area("b-1", "barrio")));

        mockMvc.perform(get("/api/v1/urban-context/areas/lookup")
                        .param("lat", "36.72")
                        .param("lon", "-4.42"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.featureId").value("b-1"));
    }

    @Test
    void lookupArea_not_found_returns_204() throws Exception {
        when(adminAreaService.lookupArea(eq(36.72), eq(-4.42), eq(null)))
                .thenReturn(Optional.empty());

        mockMvc.perform(get("/api/v1/urban-context/areas/lookup")
                        .param("lat", "36.72")
                        .param("lon", "-4.42"))
                .andExpect(status().isNoContent());
    }
}