package es.grupo18.urbanpulse.urbancontext.service;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import static org.mockito.Mockito.when;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

import es.grupo18.urbanpulse.urbancontext.dto.DatasetDTO;
import es.grupo18.urbanpulse.urbancontext.dto.PageDTO;
import es.grupo18.urbanpulse.urbancontext.exception.ApiException;
import es.grupo18.urbanpulse.urbancontext.model.Dataset;
import es.grupo18.urbanpulse.urbancontext.repository.DatasetRepository;

@ExtendWith(MockitoExtension.class)
class DatasetServiceTest {

    @Mock
    private DatasetRepository datasetRepository;

    @InjectMocks
    private DatasetService datasetService;

    @Test
    void getDatasetById_found_by_string() {
        Dataset d = new Dataset("hidrantes", "Hidrantes", "ckan", "vectorial", true);
        when(datasetRepository.findByDatasetId("hidrantes")).thenReturn(Optional.of(d));

        Dataset result = datasetService.getDatasetById("hidrantes");

        assertThat(result.getDatasetId()).isEqualTo("hidrantes");
        assertThat(result.getSourceType()).isEqualTo("ckan");
    }

    @Test
    void getDatasetById_not_found_throws_404() {
        when(datasetRepository.findByDatasetId("missing")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> datasetService.getDatasetById("missing"))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getStatus().value()).isEqualTo(404));
    }

    @Test
    void listDatasets_paginates_and_returns_metadata() {
        PageRequest pr = PageRequest.of(0, 20);
        Dataset d = new Dataset("hidrantes", "Hidrantes", "ckan", "vectorial", true);
        Page<Dataset> page = new PageImpl<>(List.of(d), pr, 1);
        when(datasetRepository.findAllByIsActiveTrue(pr)).thenReturn(page);

        PageDTO<DatasetDTO> result = datasetService.listDatasets(0, 20);

        assertThat(result.getTotal()).isEqualTo(1);
        assertThat(result.getPageSize()).isEqualTo(20);
        assertThat(result.getPage()).isZero();
        assertThat(result.getContent().get(0).getDatasetId()).isEqualTo("hidrantes");
    }

    @Test
    void listDatasets_invalid_page_throws_400() {
        assertThatThrownBy(() -> datasetService.listDatasets(-1, 20))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getStatus().value()).isEqualTo(400));
    }
}