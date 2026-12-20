package es.grupo18.urbanpulse.urban_context.mappers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.geolatte.geom.jts.JTS;
import org.junit.jupiter.api.Test;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.Point;
import org.locationtech.jts.geom.PrecisionModel;

import es.grupo18.urbanpulse.urban_context.dto.UrbanAssetDTO;
import es.grupo18.urbanpulse.urban_context.model.UrbanAsset;
import es.grupo18.urbanpulse.urban_context.repository.UrbanAssetRow;

class UrbanAssetMapperTest {

    private static final GeometryFactory GF = new GeometryFactory(new PrecisionModel(), 25830);
    private final UrbanAssetMapper mapper = new UrbanAssetMapper();

    @Test
    void proyectaNegocioSinPublicarContactosNoAcreditados() {
        Point point = GF.createPoint(new Coordinate(439000.0, 4473000.0));
        UrbanAsset asset = UrbanAsset.create("Ferrocarriles", "Estación", "cat", "desc", "Av. de Andalucía 1",
                "+34954000000", "info@example.com", "https://example.com", point);

        UrbanAssetDTO dto = mapper.toDTO(row(asset));

        assertThat(dto.sourceTable()).isEqualTo("Ferrocarriles");
        assertThat(dto.name()).isEqualTo("Estación");
        assertThat(dto.category()).isEqualTo("cat");
        assertThat(dto.description()).isEqualTo("desc");
        assertThat(dto.address()).isNull();
        assertThat(dto.phone()).isNull();
        assertThat(dto.email()).isNull();
        assertThat(dto.url()).isNull();
    }

    @Test
    void serializesPointAsSingleLineWktWithoutSridPrefix() {
        Point point = GF.createPoint(new Coordinate(439000.0, 4473000.0));
        UrbanAsset asset = UrbanAsset.create("Ferrocarriles", null, null, null, null, null, null, null, point);

        String wkt = mapper.toDTO(row(asset)).geom();

        assertThat(wkt).startsWith("POINT (");
        assertThat(wkt).contains("439000");
        assertThat(wkt).contains("4473000");
        assertThat(wkt).doesNotContain("\n");
        assertThat(wkt).doesNotContain("SRID=");
    }

    @Test
    void geomIsAlwaysNonNullForPersistableAssets() {
        Point point = GF.createPoint(new Coordinate(439000.0, 4473000.0));
        UrbanAsset asset = UrbanAsset.create("Ferrocarriles", null, null, null, null, null, null, null, point);

        assertThat(mapper.toDTO(row(asset)).geom()).isNotNull();
    }

    @Test
    void createRejectsNullGeometry() {
        assertThatThrownBy(() -> UrbanAsset.create("Ferrocarriles", null, null, null, null, null, null, null, null))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("geom es obligatoria");
    }

    @Test
    void createRejectsEmptyGeometry() {
        Point empty = GF.createPoint();
        assertThatThrownBy(() -> UrbanAsset.create("Ferrocarriles", null, null, null, null, null, null, null, empty))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("geom es obligatoria");
    }

    @Test
    void createRejectsBlankSourceTable() {
        Point point = GF.createPoint(new Coordinate(439000.0, 4473000.0));
        assertThatThrownBy(() -> UrbanAsset.create("  ", null, null, null, null, null, null, null, point))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("sourceTable debe ser");
    }

    @Test
    void idIsNotYetAssignedForUnsavedEntity() {
        Point point = GF.createPoint(new Coordinate(439000.0, 4473000.0));
        UrbanAsset asset = UrbanAsset.create("Ferrocarriles", null, null, null, null, null, null, null, point);

        assertThat(mapper.toDTO(row(asset)).id()).isNull();
    }

    private UrbanAssetRow row(UrbanAsset asset) {
        return new UrbanAssetRow(asset.getId(), asset.getSourceTable(), asset.getName(), asset.getCategory(),
                asset.getDescription(), JTS.from(asset.getGeom()));
    }
}
