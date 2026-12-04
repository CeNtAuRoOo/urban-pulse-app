package es.grupo18.urbanpulse.organization.model;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Datos normalizados comunes a departamentos y equipos.
 *
 * @param name        nombre recortado
 * @param code        código municipal ASCII
 * @param description descripción opcional
 */
public record CatalogFields(String name, String code, String description) {
    private static final Pattern CODE = Pattern.compile("[A-Za-z0-9_-]{2,20}");

    /**
     * Valida las longitudes Unicode y normaliza el código sin depender del idioma del servidor.
     *
     * @param name        nombre original
     * @param code        código original
     * @param description descripción opcional
     */
    public CatalogFields {
        String normalizedName = name == null ? null : name.trim();
        int nameLength = normalizedName == null ? 0 : normalizedName.codePointCount(0, normalizedName.length());
        if (normalizedName == null || nameLength < 2 || nameLength > 120 || normalizedName.isBlank()
                || invalidText(normalizedName) || code == null || !CODE.matcher(code.trim()).matches()
                || (description != null
                        && (description.codePointCount(0, description.length()) > 500 || invalidText(description)))) {
            throw new IllegalArgumentException("Nombre, código o descripción de catálogo no válidos.");
        }
        name = normalizedName;
        code = code.trim().toUpperCase(Locale.ROOT);
    }

    /** PostgreSQL admite texto Unicode válido y excluye el carácter nulo. */
    private static boolean invalidText(String value) {
        return value.codePoints().anyMatch(c -> c == 0 || Character.getType(c) == Character.SURROGATE);
    }
}
