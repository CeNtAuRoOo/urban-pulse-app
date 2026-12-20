package es.grupo18.urbanpulse.organization.model;

import es.grupo18.urbanpulse.shared.validation.BusinessText;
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
        if (!BusinessText.representable(name) || !BusinessText.representable(code)
                || !BusinessText.representable(description)) {
            throw new IllegalArgumentException("Texto de catálogo no válido.");
        }
        String normalizedName = name == null ? null : name.trim();
        int nameLength = normalizedName == null ? 0 : normalizedName.codePointCount(0, normalizedName.length());
        if (normalizedName == null || nameLength < 2 || nameLength > 120 || normalizedName.isBlank()
                || code == null || !CODE.matcher(code.trim()).matches()
                || (description != null
                        && description.codePointCount(0, description.length()) > 500)) {
            throw new IllegalArgumentException("Nombre, código o descripción de catálogo no válidos.");
        }
        name = normalizedName;
        code = code.trim().toUpperCase(Locale.ROOT);
    }
}
