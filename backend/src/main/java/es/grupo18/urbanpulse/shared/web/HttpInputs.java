package es.grupo18.urbanpulse.shared.web;

import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerMapping;

/** Reglas de selección HTTP comunes a las dos API, aplicadas una vez resuelto el controlador. */
public final class HttpInputs {

    private HttpInputs() {
    }

    /**
     * Comprueba los parámetros escalares antes de que Spring sustituya blancos por valores predeterminados.
     *
     * @param request      petición sin multipart
     * @param method       operación de destino
     * @param blankAllowed parámetros para los que un blanco tiene significado explícito
     * @return true si cada parámetro se declara una sola vez y tiene un valor admisible
     */
    public static boolean validQuery(HttpServletRequest request, HandlerMethod method, Set<String> blankAllowed) {
        if (request.getParameterMap().isEmpty())
            return true;
        var allowed = new HashSet<String>();
        for (var parameter : method.getMethodParameters()) {
            var param = parameter.getParameterAnnotation(RequestParam.class);
            if (param != null) {
                allowed.add(param.name().isEmpty() ? parameter.getParameter().getName() : param.name());
            }

            if (parameter.hasParameterAnnotation(ModelAttribute.class) && parameter.getParameterType().isRecord()) {
                for (var field : parameter.getParameterType().getRecordComponents())
                    allowed.add(field.getName());
            }
        }
        for (var entry : request.getParameterMap().entrySet()) {
            String name = entry.getKey();
            String[] values = entry.getValue();
            if (!allowed.contains(name) || values.length != 1 || values[0] == null
                    || (values[0].isBlank() && !blankAllowed.contains(name)) || values[0].indexOf(0) >= 0) {
                return false;
            }
        }
        return true;
    }

    /**
     * Spring selecciona por compatibilidad incluso para q=0. Prevalece el rango más específico aplicable.
     *
     * @param request petición dirigida a un controlador de la API
     * @throws HttpMediaTypeNotAcceptableException si se excluye expresamente la representación JSON en UTF-8
     */
    public static void checkJsonQuality(HttpServletRequest request) throws HttpMediaTypeNotAcceptableException {
        Object produced = request.getAttribute(HandlerMapping.PRODUCIBLE_MEDIA_TYPES_ATTRIBUTE);
        if (!(produced instanceof Set<?> types) || types.stream().noneMatch(
                value -> value instanceof MediaType type && type.isCompatibleWith(MediaType.APPLICATION_JSON)))
            return;
        int specificity = -1;
        double quality = -1;
        for (var range : MediaType.parseMediaTypes(Collections.list(request.getHeaders(HttpHeaders.ACCEPT)))) {
            if (!range.includes(MediaType.APPLICATION_JSON)
                    || range.getCharset() != null && !StandardCharsets.UTF_8.equals(range.getCharset()))
                continue;
            int rank = range.isWildcardType() ? 0 : range.isWildcardSubtype() ? 2 : 4;
            if (range.getCharset() != null)
                rank += 1;
            if (rank > specificity)
                quality = -1;
            if (rank >= specificity) {
                specificity = rank;
                quality = Math.max(quality, range.getQualityValue());
            }
        }
        if (quality == 0)
            throw new HttpMediaTypeNotAcceptableException(List.of(MediaType.APPLICATION_JSON));
    }
}
