package es.grupo18.urbanpulse.urbancontext.repository;

import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import es.grupo18.urbanpulse.urbancontext.model.Feature;

/**
 * Repositorio de features (catálogo `contexto_urbano`).
 *
 * Las geometrías se almacenan en EPSG:25830 (ver DD-005 §2 y §7.3).
 * Las consultas por lat/lon (EPSG:4326) transforman el punto de entrada
 * a 25830 antes de comparar, tal como exige RF-04/RC-01.
 */
@Repository
public interface FeatureRepository extends JpaRepository<Feature, Integer>,
        JpaSpecificationExecutor<Feature> {

    Optional<Feature> findByFeatureId(String featureId);

    Page<Feature> findByType(String type, Pageable pageable);

    Page<Feature> findBySourceTable(String sourceTable, Pageable pageable);

    long countByType(String type);

    long countBySourceTable(String sourceTable);

    /**
     * Features dentro de un radio (metros) alrededor de una coordenada
     * EPSG:4326. Transforma el punto a EPSG:25830 para comparar con `geom`.
     */
    @Query(value = """
            SELECT f.* FROM contexto_urbano f
            WHERE ST_DWithin(
                f.geom,
                ST_Transform(ST_SetSRID(ST_MakePoint(:lon, :lat), 4326), 25830),
                :radiusMeters
            )
            """, nativeQuery = true)
    List<Feature> findNearbyFeatures(@Param("lat") Double lat,
                                     @Param("lon") Double lon,
                                     @Param("radiusMeters") Integer radiusMeters);

    @Query(value = """
            SELECT COUNT(*) FROM contexto_urbano f
            WHERE ST_DWithin(
                f.geom,
                ST_Transform(ST_SetSRID(ST_MakePoint(:lon, :lat), 4326), 25830),
                :radiusMeters
            )
            """, nativeQuery = true)
    long countNearbyFeatures(@Param("lat") Double lat,
                             @Param("lon") Double lon,
                             @Param("radiusMeters") Integer radiusMeters);

    /**
     * Búsqueda paginada por proximidad con filtro opcional de tipo.
     * Usada por `GET /features?lat=..&lon=..&radiusMeters=..`.
     */
    @Query(value = """
            SELECT f.* FROM contexto_urbano f
            WHERE ST_DWithin(
                f.geom,
                ST_Transform(ST_SetSRID(ST_MakePoint(:lon, :lat), 4326), 25830),
                :radiusMeters
            )
            AND (:type IS NULL OR f.type = :type)
            """, countQuery = """
            SELECT COUNT(*) FROM contexto_urbano f
            WHERE ST_DWithin(
                f.geom,
                ST_Transform(ST_SetSRID(ST_MakePoint(:lon, :lat), 4326), 25830),
                :radiusMeters
            )
            AND (:type IS NULL OR f.type = :type)
            """, nativeQuery = true)
    Page<Feature> searchNearby(@Param("lat") Double lat,
                               @Param("lon") Double lon,
                               @Param("radiusMeters") Integer radiusMeters,
                               @Param("type") String type,
                               Pageable pageable);

    /**
     * Features cuyo polígono contiene el punto indicado. Se usa para
     * `/areas/lookup` y `LookupAdministrativeArea` (barrios/distritos).
     */
    @Query(value = """
            SELECT f.* FROM contexto_urbano f
            WHERE ST_Contains(
                f.geom,
                ST_Transform(ST_SetSRID(ST_MakePoint(:lon, :lat), 4326), 25830)
            )
            AND (:type IS NULL OR f.type = :type)
            """, nativeQuery = true)
    List<Feature> findContaining(@Param("lat") double lat,
                                 @Param("lon") double lon,
                                 @Param("type") String type);
}