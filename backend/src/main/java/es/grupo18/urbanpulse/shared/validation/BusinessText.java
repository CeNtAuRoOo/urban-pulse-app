package es.grupo18.urbanpulse.shared.validation;

import org.springframework.http.HttpStatus;

import es.grupo18.urbanpulse.shared.error.ApiException;

/** Reglas de representación comunes. Cada campo conserva su obligatoriedad y sus límites. */
public final class BusinessText {
    private BusinessText() {
    }

    /**
     * Verifica que los caracteres originales se pueden almacenar en PostgreSQL.
     *
     * @param value texto original, opcional
     * @return si no contiene NUL ni sustitutos UTF-16 aislados
     */
    public static boolean representable(String value) {
        return value == null
                || value.codePoints().noneMatch(cp -> cp == 0 || Character.getType(cp) == Character.SURROGATE);
    }

    /**
     * Rechaza texto irrepresentable antes de eliminar blancos en los extremos.
     *
     * @param value texto original antes de normalizar
     * @return valor sin caracteres de borde hasta U+0020 incluido, o null si se omitió
     * @throws ApiException si el valor original no es representable
     */
    public static String trim(String value) {
        if (!representable(value))
            throw invalid();
        return value == null ? null : value.trim();
    }

    /**
     * Exige texto significativo y mide el resultado por puntos de código.
     *
     * @param value texto obligatorio
     * @param min   mínimo de puntos de código después de recortar
     * @param max   máximo de puntos de código después de recortar
     * @return texto normalizado, conservando el formato interior
     * @throws ApiException ante texto nulo, blanco, no representable o fuera de los límites
     */
    public static String required(String value, int min, int max) {
        String text = trim(value);
        if (text == null || text.isBlank())
            throw invalid();
        int length = text.codePointCount(0, text.length());
        if (length < min || length > max)
            throw invalid();
        return text;
    }

    /**
     * Aplica el límite al valor presente y conserva la ausencia.
     *
     * @param value texto opcional que puede ser blanco
     * @param max   máximo de puntos de código del texto original
     * @return texto intacto, incluido null
     * @throws ApiException ante texto no representable o demasiado largo
     */
    public static String optional(String value, int max) {
        if (!representable(value) || value != null && value.codePointCount(0, value.length()) > max)
            throw invalid();
        return value;
    }

    private static ApiException invalid() {
        return new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_ERROR",
                "Texto fuera de los límites admitidos.");
    }
}
