package es.grupo18.urbanpulse.urban_context.mappers;

import org.geolatte.geom.jts.JTS;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.io.WKTWriter;
import org.springframework.stereotype.Component;

import es.grupo18.urbanpulse.urban_context.dto.UrbanAssetDTO;
import es.grupo18.urbanpulse.urban_context.model.UrbanAsset;
import es.grupo18.urbanpulse.urban_context.repository.UrbanAssetRow;

/**
 * Proyección pública de un activo urbano unificado.
 *
 * <p>
 * {@link WKTWriter} no es thread-safe y mantiene estado interno (formato, precisión). Se instancia por llamada: es
 * barato y evita corrupción bajo concurrencia.
 * </p>
 *
 * <p>
 * {@code geom} es obligatorio por contrato: {@link UrbanAsset#create} rechaza activos sin geometría. El mapper no
 * contempla {@code null}.
 * </p>
 */
@Component
public class UrbanAssetMapper {

    /** Construye el componente sin estado compartido entre peticiones. */
    public UrbanAssetMapper() {
    }

    /**
     * Proyecta los campos públicos de un activo urbano almacenado en la tabla unificada.
     *
     * <p>
     * La geometría se serializa como WKT (SRID 25830). El SRID no se incluye en la cadena; se asume conocido por el
     * contrato del DTO.
     * </p>
     *
     * @param asset proyección pública con geometría no nula
     * @return metadatos públicos del asset con {@code geom} no nulo
     */
    public UrbanAssetDTO toDTO(UrbanAssetRow asset) {
        return new UrbanAssetDTO(asset.id(), asset.sourceTable(), asset.name(), asset.category(),
                asset.description(),
                // No hay procedencia pública acreditada para contactos o enlaces.
                null, null, null, null, toWkt(JTS.to(asset.geom())));
    }

    private static String toWkt(Geometry geom) {
        // Invariante: UrbanAsset.create rechaza geom == null.
        WKTWriter writer = new WKTWriter();
        writer.setFormatted(false);
        return writer.write(geom);
    }
}
