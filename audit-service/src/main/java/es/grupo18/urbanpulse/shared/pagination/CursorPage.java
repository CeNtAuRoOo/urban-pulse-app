package es.grupo18.urbanpulse.shared.pagination;

import java.util.List;
import java.util.function.Function;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * Tramo de una colección ordenada. Solo indica si existe una página siguiente en la lectura actual.
 *
 * @param data       filas entregadas, sin la fila adicional de comprobación
 * @param pagination tamaño solicitado y continuación
 * @param <T>        representación pública o proyección interna de cada fila
 */
public record CursorPage<T>(List<T> data, Metadata pagination) {

    /**
     * Indica si existe otra página en el orden de esta consulta.
     *
     * @param pageSize   tamaño máximo de la página
     * @param nextCursor continuación opaca o null al final, incluso con exclusión global de nulos
     */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Metadata(int pageSize, String nextCursor) {
    }

    /**
     * Aplica la proyección solo a las filas entregadas y conserva la posición de la última.
     *
     * @param projection transformación uno a uno
     * @param <R>        tipo resultante
     * @return página con el mismo orden y continuación
     */
    public <R> CursorPage<R> map(Function<T, R> projection) {
        return new CursorPage<>(data.stream().map(projection).toList(), pagination);
    }
}
