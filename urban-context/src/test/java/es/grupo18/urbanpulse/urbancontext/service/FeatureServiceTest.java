package es.grupo18.urbanpulse.urbancontext.service;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import static org.mockito.Mockito.when;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;

import es.grupo18.urbanpulse.urbancontext.dto.FeatureDTO;
import es.grupo18.urbanpulse.urbancontext.dto.PageDTO;
import es.grupo18.urbanpulse.urbancontext.exception.ApiException;
import es.grupo18.urbanpulse.urbancontext.model.Feature;
import es.grupo18.urbanpulse.urbancontext.repository.FeatureRepository;

@ExtendWith(MockitoExtension.class)
class FeatureServiceTest {

    @Mock
    private FeatureRepository featureRepository;

    @InjectMocks
    private FeatureService featureService;

    private Feature feature(String id) {
        Feature f = new Feature(id, "hidrantes", "Hidrante " + id, "agua");
        setField(f, "type", "hidrante");
        setField(f, "lat", 36.72);
        setField(f, "lon", -4.42);
        return f;
    }

    private static void setField(Object target, String fieldName, Object value) {
        try {
            java.lang.reflect.Field field = target.getClass().getDeclaredField(fieldName);
            field.setAccessible(true);
            field.set(target, value);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    @Test
    void getFeatureByFeatureId_found() {
        when(featureRepository.findByFeatureId("f-1")).thenReturn(Optional.of(feature("f-1")));

        FeatureDTO dto = featureService.getFeatureByFeatureId("f-1");

        assertThat(dto.getFeatureId()).isEqualTo("f-1");
        assertThat(dto.getName()).isEqualTo("Hidrante f-1");
    }

    @Test
    void getFeatureByFeatureId_not_found_throws_404() {
        when(featureRepository.findByFeatureId("missing")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> featureService.getFeatureByFeatureId("missing"))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getStatus().value()).isEqualTo(404));
    }

    @Test
    void getFeaturesByType_uses_repository_pagination() {
        Pageable pageable = PageRequest.of(0, 20);
        Page<Feature> page = new PageImpl<>(List.of(feature("f-1")), pageable, 1);
        when(featureRepository.findByType("hidrante", pageable)).thenReturn(page);

        PageDTO<FeatureDTO> result = featureService.getFeaturesByType("hidrante", 0, 20);

        assertThat(result.getTotal()).isEqualTo(1);
        assertThat(result.getContent()).hasSize(1);
        assertThat(result.getPage()).isZero();
    }

    @Test
    void getFeaturesByType_null_uses_findAll_paginated() {
        Pageable pageable = PageRequest.of(0, 20);
        Page<Feature> page = new PageImpl<>(List.of(feature("f-1")), pageable, 1);
        when(featureRepository.findAll(pageable)).thenReturn(page);

        PageDTO<FeatureDTO> result = featureService.getFeaturesByType(null, 0, 20);

        assertThat(result.getContent()).hasSize(1);
    }

    @Test
    void searchNearby_validates_radius() {
        assertThatThrownBy(() -> featureService.searchNearby(36.72, -4.42, 0, null, 0, 20))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getStatus().value()).isEqualTo(400));
    }

    @Test
    void searchNearby_validates_page_size() {
        assertThatThrownBy(() -> featureService.searchNearby(36.72, -4.42, 100, null, 0, 0))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getStatus().value()).isEqualTo(400));
    }

    @Test
    void searchNearby_delegates_to_repository() {
        Pageable pageable = PageRequest.of(0, 20);
        Page<Feature> page = new PageImpl<>(List.of(feature("f-1")), pageable, 1);
        when(featureRepository.searchNearby(eq(36.72), eq(-4.42), eq(500), any(), eq(pageable)))
                .thenReturn(page);

        PageDTO<FeatureDTO> result = featureService.searchNearby(36.72, -4.42, 500, null, 0, 20);

        assertThat(result.getTotal()).isEqualTo(1);
    }
}