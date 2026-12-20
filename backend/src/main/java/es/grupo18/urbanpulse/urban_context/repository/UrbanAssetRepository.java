package es.grupo18.urbanpulse.urban_context.repository;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import es.grupo18.urbanpulse.urban_context.model.UrbanAsset;

/** Selecciones acotadas del catálogo sin datos de contacto. */
public interface UrbanAssetRepository extends JpaRepository<UrbanAsset, Long> {

    /** Límite de entrega, sin contar la fila de comprobación de continuidad. */
    int MAX_RESULTS = 500;

    /** Proyección pública compartida por la paginación general y la búsqueda por distancia. */
    String COLUMNS = """
            select a.id, a.source_table, a.name, a.category, a.description, a.geom
            from cartografia.contexto_urbano a
            where (cast(:sourceTable as text) is null or a.source_table = :sourceTable)
            """;

    /** El radio y la distancia se evalúan en metros sobre la geometría 25830. */
    String NEARBY = COLUMNS + """
              and ST_DWithin(a.geom, ST_Transform(ST_SetSRID(ST_MakePoint(:lon, :lat), 4326), 25830), :radius)
            order by ST_Distance(a.geom, ST_Transform(ST_SetSRID(ST_MakePoint(:lon, :lat), 4326), 25830)), a.id
            limit :maxResults
            """;

    /**
     * Lee las claves posteriores al ancla con los campos que admite la proyección pública.
     *
     * @param sourceTable origen exacto o null
     * @param after última clave o cero al inicio, pues la tabla exige claves positivas
     * @param maxResults tamaño solicitado más uno
     * @return tramo ordenado por identificador ascendente
     */
    @Query(value = COLUMNS + " and a.id > :after order by a.id limit :maxResults", nativeQuery = true)
    List<UrbanAssetRow> searchBySourceTable(String sourceTable, long after, int maxResults);

    /**
     * Ordena por distancia e identificador dentro del radio en la proyección métrica.
     *
     * @param sourceTable origen exacto o null
     * @param lon longitud WGS84
     * @param lat latitud WGS84
     * @param radius radio inclusivo en metros
     * @param maxResults máximo de candidatos incluida la fila de comprobación
     * @return candidatos ordenados por distancia mínima a la geometría y por ID
     */
    @Query(value = NEARBY, nativeQuery = true)
    List<UrbanAssetRow> searchByProximity(String sourceTable, double lon, double lat, double radius, int maxResults);
}
