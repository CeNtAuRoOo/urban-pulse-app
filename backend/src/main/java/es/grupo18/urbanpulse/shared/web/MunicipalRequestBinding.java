package es.grupo18.urbanpulse.shared.web;

import java.beans.PropertyEditorSupport;
import java.util.Set;
import java.util.UUID;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.WebDataBinder;
import org.springframework.web.bind.annotation.InitBinder;

import es.grupo18.urbanpulse.shared.error.ApiException;

/** Reglas de conversión de identificadores y filtros del trabajo municipal. */
public interface MunicipalRequestBinding {

    /**
     * Exige la representación UUID completa en rutas y parámetros de consulta.
     *
     * @param binder conversor de argumentos de la petición
     */
    @InitBinder
    default void canonicalIds(WebDataBinder binder) {
        binder.registerCustomEditor(UUID.class, new PropertyEditorSupport() {
            @Override
            public void setAsText(String raw) {
                setValue(parseUuid(raw));
            }
        });
    }

    /**
     * Interpreta un UUID con sus cinco grupos completos y sin espacios.
     *
     * @param raw valor recibido
     * @return identificador interpretado
     * @throws IllegalArgumentException si el valor incumple el formato
     */
    static UUID parseUuid(String raw) {
        UUID id = UUID.fromString(raw);
        if (!id.toString().equalsIgnoreCase(raw)) {
            throw new IllegalArgumentException("UUID no válido.");
        }
        return id;
    }

    /**
     * Comprueba que cada filtro pertenece a la ruta y contiene un único valor explícito.
     *
     * @param request petición antes de aplicar valores predeterminados
     * @param names   nombres admitidos por la operación
     */
    static void requireParameters(HttpServletRequest request, String... names) {
        var allowed = Set.of(names);
        request.getParameterMap().forEach((name, values) -> {
            if (!allowed.contains(name) || values.length != 1 || values[0].isBlank()) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_PARAMETER", "Parámetro no admitido.");
            }
        });
    }
}
