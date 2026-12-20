package es.grupo18.urbanpulse.urban_context.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

import org.geolatte.geom.jts.JTS;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.PrecisionModel;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.json.JsonMapper;

import es.grupo18.urbanpulse.shared.error.ApiException;
import es.grupo18.urbanpulse.shared.pagination.CursorCodec;
import es.grupo18.urbanpulse.urban_context.dto.UrbanAssetDTO;
import es.grupo18.urbanpulse.urban_context.mappers.UrbanAssetMapper;
import es.grupo18.urbanpulse.urban_context.repository.UrbanAssetRepository;
import es.grupo18.urbanpulse.urban_context.repository.UrbanAssetRow;

@ExtendWith(MockitoExtension.class)
class UrbanAssetServiceTest {

    private static final GeometryFactory GF = new GeometryFactory(new PrecisionModel(), 25830);

    @Mock
    private UrbanAssetRepository assets;

    @Mock
    private UrbanAssetMapper mapper;

    private final UUID subject = UUID.randomUUID();
    private UrbanAssetService service;

    @BeforeEach
    void configureCursors() {
        var cursors = new CursorCodec(Base64.getEncoder().encodeToString(new byte[32]), Clock.systemUTC(),
                JsonMapper.builder().build(), IllegalArgumentException::new);
        service = new UrbanAssetService(assets, mapper, cursors);
    }

    private static final UrbanAssetRow ENTITY = new UrbanAssetRow(1L, "Ferrocarriles", "Estación", null, null,
            JTS.from(GF.createPoint(new Coordinate(439000.0, 4473000.0))));

    private static final UrbanAssetDTO DTO = new UrbanAssetDTO(1L, "Ferrocarriles", "Estación", null, null, null, null,
            null, null, "POINT (439000 4473000)");

    // --- Sin proximidad ---------------------------------------------------

    @Test
    void nullTypeDelegatesWithoutFilter() {
        when(assets.searchBySourceTable(null, 0, 21)).thenReturn(List.of(ENTITY));
        when(mapper.toDTO(ENTITY)).thenReturn(DTO);

        assertThat(service.catalog(subject, null, null, 20).data()).containsExactly(DTO);
    }

    @Test
    void blankTypeIsTreatedAsAbsent() {
        when(assets.searchBySourceTable(null, 0, 21)).thenReturn(List.of());

        service.catalog(subject, "   ", null, 20).data();

        verify(assets).searchBySourceTable(null, 0, 21);
    }

    @Test
    void typeIsTrimmedBeforeFiltering() {
        when(assets.searchBySourceTable("Ferrocarriles", 0, 21)).thenReturn(List.of());

        service.catalog(subject, "  Ferrocarriles  ", null, 20).data();

        verify(assets).searchBySourceTable("Ferrocarriles", 0, 21);
    }

    @Test
    void emptyResultMapsToEmptyList() {
        when(assets.searchBySourceTable("Nada", 0, 21)).thenReturn(List.of());

        assertThat(service.catalog(subject, "Nada", null, 20).data()).isEmpty();
    }

    // --- Con proximidad ---------------------------------------------------

    @Test
    void proximityDelegatesWithCorrectArgumentOrder() {
        when(assets.searchByProximity(eq("Ferrocarriles"), eq(-5.9845), eq(37.3891), eq(1500.0), anyInt()))
                .thenReturn(List.of(ENTITY));
        when(mapper.toDTO(ENTITY)).thenReturn(DTO);

        List<UrbanAssetDTO> result = service.nearby("Ferrocarriles", 37.3891, -5.9845, 1500.0).data();

        assertThat(result).containsExactly(DTO);
        // Verifica el orden (sourceTable, lon, lat, radius): fácil de invertir
        verify(assets).searchByProximity("Ferrocarriles", -5.9845, 37.3891, 1500.0, UrbanAssetRepository.MAX_RESULTS + 1);
    }

    @Test
    void proximityWithoutTypeForwardsNullSourceTable() {
        when(assets.searchByProximity(isNull(), eq(-5.9845), eq(37.3891), eq(500.0), anyInt())).thenReturn(List.of());

        service.nearby(null, 37.3891, -5.9845, 500.0);

        verify(assets).searchByProximity(null, -5.9845, 37.3891, 500.0, UrbanAssetRepository.MAX_RESULTS + 1);
    }

    @ParameterizedTest(name = "lat={0}, lon={1}, radius={2} -> {3}")
    @CsvSource({ "NaN, -5.98, 1000, INVALID_PARAMETER", "Infinity, -5.98, 1000, INVALID_PARAMETER",
            "36.7, NaN, 1000, INVALID_PARAMETER", "36.7, -Infinity, 1000, INVALID_PARAMETER",
            "36.7, -4.4, NaN, INVALID_PARAMETER", "36.7, -4.4, Infinity, INVALID_PARAMETER",
            "91.0,     -5.98,  1000, INVALID_PARAMETER", "-90.1,    -5.98,  1000, INVALID_PARAMETER",
            "37.3891,  181.0,  1000, INVALID_PARAMETER", "37.3891, -180.1,  1000, INVALID_PARAMETER",
            "37.3891, -5.9845,  0.5, INVALID_PARAMETER", "37.3891, -5.9845, 5001, INVALID_PARAMETER", })
    void outOfRangeProximityIsRejectedBeforeHittingTheRepository(double lat, double lon, double radius, String code) {
        assertThatThrownBy(() -> service.nearby(null, lat, lon, radius)).isInstanceOf(ApiException.class)
                .extracting("status", "code").containsExactly(HttpStatus.BAD_REQUEST, code);
        verifyNoInteractions(assets, mapper);
    }

    @ParameterizedTest(name = "only {0} -> INVALID_PARAMETER")
    @CsvSource({ "37.3891, ,        ,", "        , -5.9845, ,", "        ,        , 1000", })
    void partiallySuppliedProximityIsRejected(Double lat, Double lon, Double radius) {
        assertThatThrownBy(() -> service.nearby(null, lat, lon, radius)).isInstanceOf(ApiException.class)
                .extracting("code").isEqualTo("INVALID_PARAMETER");
        verifyNoInteractions(assets, mapper);
    }

    @Test
    void radiusExactlyAtBoundsIsAccepted() {
        when(assets.searchByProximity(eq(null), anyDouble(), anyDouble(), eq(5000.0), anyInt())).thenReturn(List.of());

        service.nearby(null, 37.3891, -5.9845, 5000.0);

        verify(assets).searchByProximity(eq(null), eq(-5.9845), eq(37.3891), eq(5000.0),
                eq(UrbanAssetRepository.MAX_RESULTS + 1));
    }

    @Test
    void latitudeExactlyAtBoundsIsAccepted() {
        when(assets.searchByProximity(eq(null), anyDouble(), eq(90.0), anyDouble(), anyInt())).thenReturn(List.of());

        service.nearby(null, 90.0, 0.0, 100.0);

        verify(assets).searchByProximity(eq(null), eq(0.0), eq(90.0), eq(100.0), eq(UrbanAssetRepository.MAX_RESULTS + 1));
    }

    @Test
    void rechazaTipoExcesivoControlesYSustitutosAntesDeConsultar() {
        for (String type : List.of("x".repeat(65), "origen\u0000privado", "\ud800")) {
            assertThatThrownBy(() -> service.catalog(subject, type, null, 20).data()).isInstanceOf(ApiException.class)
                    .extracting("code").isEqualTo("INVALID_PARAMETER");
        }
        verifyNoInteractions(assets, mapper);
    }

    @Test
    void admiteOrigenUnicodeYRadioMinimo() {
        service.nearby("  Árboles 🌳  ", 36.72, -4.42, 1.0);
        verify(assets).searchByProximity("Árboles 🌳", -4.42, 36.72, 1.0, 501);
    }

    @Test
    void unexpectedProjectionErrorsAreNotEmptySelections() {
        var failure = new org.springframework.dao.DataAccessResourceFailureException("test",
                new org.postgresql.util.PSQLException("Projection failure", org.postgresql.util.PSQLState.UNEXPECTED_ERROR));
        when(assets.searchByProximity(null, -4.42, 36.72, 1.0, 501)).thenThrow(failure);
        assertThatThrownBy(() -> service.nearby(null, 36.72, -4.42, 1.0)).isSameAs(failure);
    }
}
