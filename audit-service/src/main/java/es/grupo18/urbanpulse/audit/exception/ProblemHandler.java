package es.grupo18.urbanpulse.audit.exception;

import java.io.IOException;
import java.net.URI;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.dao.DataAccessException;
import org.springframework.http.*;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.transaction.TransactionException;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import tools.jackson.databind.json.JsonMapper;

import es.grupo18.urbanpulse.audit.security.RequestCorrelation;

/**
 * Unifica los rechazos del filtro y de MVC con correlación por petición y sin datos privados.
 */
@RestControllerAdvice
public class ProblemHandler {
    private final JsonMapper mapper;
    /**
     * Serializa los problemas también cuando el rechazo precede al controlador.
     *
     * @param mapper serializador configurado por la aplicación
     */
    public ProblemHandler(JsonMapper mapper) { this.mapper = mapper; }
    private ProblemDetail problem(int status, String code, String message, String path) {
        var problem = ProblemDetail.forStatusAndDetail(HttpStatus.valueOf(status), message);
        problem.setTitle(HttpStatus.valueOf(status).getReasonPhrase()); problem.setProperty("code", code);
        problem.setProperty("requestId", RequestCorrelation.id());
        if (path != null) problem.setInstance(URI.create(path));
        return problem;
    }

    /**
     * Escribe el rechazo previo a la autenticación con la correlación de la petición exterior.
     *
     * @param response canal del procesador CORS, sin acceso a la ruta de la petición
     * @throws IOException si se interrumpe la escritura de la respuesta
     */
    public void corsDenied(org.springframework.http.server.ServerHttpResponse response) throws IOException {
        response.setStatusCode(HttpStatus.FORBIDDEN);
        response.getHeaders().setContentType(MediaType.APPLICATION_PROBLEM_JSON);
        response.getHeaders().setCacheControl(CacheControl.noStore());
        mapper.writeValue(response.getBody(), problem(403, "FORBIDDEN", "Origen o cabeceras CORS no admitidos.", null));
    }

    /**
     * Finaliza un rechazo del filtro. Las respuestas de autenticación incluyen el reto Bearer.
     *
     * @param request petición de la que se toma la ruta sin parámetros
     * @param response canal al que se envía el problema sin almacenamiento en cachés
     * @param status estado HTTP
     * @param code código estable del problema
     * @param message explicación pública
     * @throws IOException si se interrumpe la entrega
     */
    public void write(HttpServletRequest request, HttpServletResponse response, int status, String code, String message) throws IOException {
        response.setStatus(status); response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.setHeader("Cache-Control", "no-store");
        if (status == 401) response.setHeader("WWW-Authenticate", "Bearer");
        mapper.writeValue(response.getOutputStream(), problem(status, code, message, request.getRequestURI()));
    }
    /**
     * Emite el mismo rechazo para credenciales ausentes e inválidas.
     *
     * @param request petición denegada
     * @param response respuesta HTTP
     * @param error causa original que se excluye del cuerpo
     * @throws IOException si se interrumpe la entrega
     */
    public void authentication(HttpServletRequest request, HttpServletResponse response, AuthenticationException error) throws IOException {
        write(request, response, 401, "UNAUTHORIZED", "Autenticación no válida.");
    }
    /**
     * Rechaza la operación sin describir los permisos del sujeto.
     *
     * @param request petición del sujeto autenticado
     * @param response respuesta HTTP
     * @param error causa interna
     * @throws IOException si se interrumpe la entrega
     */
    public void denied(HttpServletRequest request, HttpServletResponse response, AccessDeniedException error) throws IOException {
        write(request, response, 403, "FORBIDDEN", "Permisos insuficientes.");
    }
    /**
     * Respeta el estado y código de una denegación o un fallo de la aplicación.
     *
     * @param error motivo público
     * @param request petición que produjo el rechazo
     * @return problema correlacionado con la lectura
     */
    @ExceptionHandler(ApiException.class)
    public ResponseEntity<ProblemDetail> api(ApiException error, HttpServletRequest request) {
        var response = ResponseEntity.status(error.status()).cacheControl(CacheControl.noStore())
                .contentType(MediaType.APPLICATION_PROBLEM_JSON);
        if (error.status() == 401) response.header("WWW-Authenticate", "Bearer");
        return response
            .body(problem(error.status(), error.code(), error.getMessage(), request.getRequestURI()));
    }
    /**
     * Trata como inválidos los parámetros que MVC no pudo vincular o validar.
     *
     * @param error fallo de formato o de validación
     * @param request petición actual
     * @return problema INVALID_QUERY sin devolver los valores recibidos
     */
    @ExceptionHandler({MethodArgumentTypeMismatchException.class, MissingServletRequestParameterException.class,
        MethodArgumentNotValidException.class, HandlerMethodValidationException.class})
    public ResponseEntity<ProblemDetail> invalid(Exception error, HttpServletRequest request) { return api(ApiException.badRequest(), request); }
    /**
     * Impide entregar una lectura parcial cuando falla el acceso al registro.
     *
     * @param error fallo local de persistencia
     * @param request petición afectada
     * @return problema de servicio no disponible sin información de conexión
     */
    @ExceptionHandler({DataAccessException.class, TransactionException.class})
    public ResponseEntity<ProblemDetail> unavailable(Exception error, HttpServletRequest request) {
        return api(new ApiException(503, "SERVICE_UNAVAILABLE", "Servicio temporalmente no disponible."), request);
    }
    /**
     * Conserva las cabeceras de los rechazos HTTP de MVC y registra el tipo de error inesperado.
     *
     * @param error excepción que no resolvió otro manejador
     * @param request petición afectada
     * @return rechazo de cliente o error interno con identificador de diagnóstico
     */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<ProblemDetail> internal(Exception error, HttpServletRequest request) {
        if (error instanceof ErrorResponse mvc && mvc.getStatusCode().is4xxClientError()) {
            int status = mvc.getStatusCode().value();
            return ResponseEntity.status(status).headers(mvc.getHeaders()).cacheControl(CacheControl.noStore())
                    .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                    .body(problem(status, status == 400 ? "INVALID_QUERY" : "HTTP_ERROR",
                            "Petición no admitida.", request.getRequestURI()));
        }
        org.slf4j.LoggerFactory.getLogger(ProblemHandler.class).atError().addKeyValue("event", "AUDIT_QUERY_FAILED")
                .addKeyValue("exceptionType", error.getClass().getSimpleName())
                .log("Fallo interno de lectura");
        return api(new ApiException(500, "INTERNAL_ERROR", "No se pudo completar la consulta."), request);
    }
}
