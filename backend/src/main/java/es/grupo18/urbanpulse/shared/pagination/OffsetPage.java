package es.grupo18.urbanpulse.shared.pagination;

import java.util.List;

import org.springframework.data.domain.Page;

/**
 * Página de una colección con salto por número y total exacto sobre el filtro autorizado.
 *
 * @param <T>        representación pública de cada elemento
 * @param data       filas ordenadas de la página, posiblemente ninguna
 * @param pagination posición desde uno y totales de la misma lectura
 */
public record OffsetPage<T>(List<T> data, PageMetadata pagination) {

    /**
     * Convierte la numeración interna desde cero a la numeración HTTP.
     *
     * @param <T>  tipo ya proyectado
     * @param page página obtenida en la base de datos
     * @return datos y metadatos sin consultas adicionales
     */
    public static <T> OffsetPage<T> from(Page<T> page) {
        return new OffsetPage<>(page.getContent(), PageMetadata.from(page));
    }
}
