package es.grupo18.urbanpulse.urbancontext.api;

import java.util.List;

import org.junit.jupiter.api.Test;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.when;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import es.grupo18.urbanpulse.urbancontext.dto.DatasetDTO;
import es.grupo18.urbanpulse.urbancontext.dto.PageDTO;
import es.grupo18.urbanpulse.urbancontext.exception.ApiException;
import es.grupo18.urbanpulse.urbancontext.model.Dataset;
import es.grupo18.urbanpulse.urbancontext.service.DatasetService;

@WebMvcTest(DatasetController.class)
class DatasetControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private DatasetService datasetService;

    private DatasetDTO sample() {
        return new DatasetDTO(1, "hidrantes", "Hidrantes", "Hidrantes públicos",
                "ckan", "vectorial", true, "1.0", null, null);
    }

    @Test
    void listDatasets_returns_paginated() throws Exception {
        PageDTO<DatasetDTO> page = new PageDTO<>(List.of(sample()), 1, 20, 0);
        when(datasetService.listDatasets(0, 20)).thenReturn(page);

        mockMvc.perform(get("/api/v1/urban-context/datasets"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.content[0].datasetId").value("hidrantes"));
    }

    @Test
    void getDatasetById_by_string_datasetId() throws Exception {
        Dataset dataset = new Dataset("hidrantes", "Hidrantes", "ckan", "vectorial", true);
        when(datasetService.getDatasetById("hidrantes")).thenReturn(dataset);
        when(datasetService.toDTO(dataset)).thenReturn(sample());

        mockMvc.perform(get("/api/v1/urban-context/datasets/hidrantes"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.datasetId").value("hidrantes"));
    }

    @Test
    void getDatasetById_not_found_returns_404() throws Exception {
        when(datasetService.getDatasetById("missing"))
                .thenThrow(new ApiException(404, "Dataset no encontrado: missing"));

        mockMvc.perform(get("/api/v1/urban-context/datasets/missing"))
                .andExpect(status().isNotFound());
    }

    @Test
    void listDatasets_invalid_page_returns_400() throws Exception {
        when(datasetService.listDatasets(anyInt(), anyInt()))
                .thenThrow(new ApiException(400, "Página y tamaño inválidos"));

        mockMvc.perform(get("/api/v1/urban-context/datasets").param("page", "-5"))
                .andExpect(status().isBadRequest());
    }
}