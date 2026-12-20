package es.grupo18.urbanpulse.shared.web;

import java.beans.PropertyEditorSupport;
import java.util.Set;
import java.util.UUID;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.bind.WebDataBinder;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.InitBinder;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.multipart.MultipartHttpServletRequest;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import es.grupo18.urbanpulse.shared.error.ApiException;

/** Reglas HTTP previas al binding y a los valores por defecto. Se aplican después de la cadena de seguridad. */
@Configuration(proxyBeanMethods = false)
@ControllerAdvice
public class HttpRequestPolicy implements WebMvcConfigurer, HandlerInterceptor {

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(this).addPathPatterns("/api/v1/**", "/internal/v1/**");
    }

    /** Evita también la conversión permisiva de reserva de los editores de Spring. */
    @InitBinder
    void strictScalars(WebDataBinder binder) {
        binder.registerCustomEditor(UUID.class, new PropertyEditorSupport() {
            @Override
            public void setAsText(String raw) {
                setValue(parseUuid(raw));
            }
        });
        binder.registerCustomEditor(Boolean.class, new PropertyEditorSupport() {
            @Override
            public void setAsText(String raw) {
                setValue(switch (raw) {
                case "true" -> Boolean.TRUE;
                case "false" -> Boolean.FALSE;
                default -> throw new IllegalArgumentException("Booleano no válido.");
                });
            }
        });
    }

    /**
     * Impide que un UUID abreviado se convierta en el de otra representación.
     *
     * @param raw identificador de ruta o parámetro escalar
     * @return UUID completo, sin imponer versión o caja hexadecimal
     * @throws IllegalArgumentException si la representación no es canónica
     */
    public static UUID parseUuid(String raw) {
        UUID id = UUID.fromString(raw);
        if (!id.toString().equalsIgnoreCase(raw))
            throw new IllegalArgumentException("UUID no válido.");
        return id;
    }

    private static ApiException invalid() {
        return new ApiException(HttpStatus.BAD_REQUEST, "INVALID_PARAMETER", "Parámetro no admitido.");
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
            throws HttpMediaTypeNotAcceptableException {
        if (!(handler instanceof HandlerMethod method))
            return true;
        HttpInputs.checkJsonQuality(request);

        if (request instanceof MultipartHttpServletRequest) {
            if (request.getQueryString() != null && !request.getQueryString().isEmpty())
                throw invalid();
            return true;
        }

        if (!HttpInputs.validQuery(request, method, Set.of("type")))
            throw invalid();
        return true;
    }
}
