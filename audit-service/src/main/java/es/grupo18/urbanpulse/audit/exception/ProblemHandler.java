package es.grupo18.urbanpulse.audit.exception;

import java.io.IOException;
import java.net.URI;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.dao.DataAccessException;
import org.springframework.http.*;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import tools.jackson.databind.json.JsonMapper;

@RestControllerAdvice
public class ProblemHandler {
    private final JsonMapper mapper;
    public ProblemHandler(JsonMapper mapper) { this.mapper = mapper; }
    private ProblemDetail problem(int status, String code, String message, String path) {
        var problem = ProblemDetail.forStatusAndDetail(HttpStatus.valueOf(status), message);
        problem.setTitle(HttpStatus.valueOf(status).getReasonPhrase()); problem.setProperty("code", code);
        problem.setInstance(URI.create(path)); return problem;
    }
    public void write(HttpServletRequest request, HttpServletResponse response, int status, String code, String message) throws IOException {
        response.setStatus(status); response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.setHeader("Cache-Control", "no-store");
        if (status == 401) response.setHeader("WWW-Authenticate", "Bearer");
        mapper.writeValue(response.getOutputStream(), problem(status, code, message, request.getRequestURI()));
    }
    public void authentication(HttpServletRequest request, HttpServletResponse response, AuthenticationException error) throws IOException {
        write(request, response, 401, "UNAUTHORIZED", "Autenticación no válida.");
    }
    public void denied(HttpServletRequest request, HttpServletResponse response, AccessDeniedException error) throws IOException {
        write(request, response, 403, "FORBIDDEN", "Permisos insuficientes.");
    }
    @ExceptionHandler(ApiException.class)
    public ResponseEntity<ProblemDetail> api(ApiException error, HttpServletRequest request) {
        var response = ResponseEntity.status(error.status()).cacheControl(CacheControl.noStore());
        if (error.status() == 401) response.header("WWW-Authenticate", "Bearer");
        return response
            .body(problem(error.status(), error.code(), error.getMessage(), request.getRequestURI()));
    }
    @ExceptionHandler({MethodArgumentTypeMismatchException.class, MissingServletRequestParameterException.class,
        MethodArgumentNotValidException.class, HandlerMethodValidationException.class})
    public ResponseEntity<ProblemDetail> invalid(Exception error, HttpServletRequest request) { return api(ApiException.badRequest(), request); }
    @ExceptionHandler({DataAccessException.class, TransactionException.class})
    public ResponseEntity<ProblemDetail> unavailable(Exception error, HttpServletRequest request) {
        return api(new ApiException(503, "SERVICE_UNAVAILABLE", "Servicio temporalmente no disponible."), request);
    }
    @ExceptionHandler(Exception.class)
    public ResponseEntity<ProblemDetail> internal(Exception error, HttpServletRequest request) {
        org.slf4j.LoggerFactory.getLogger(ProblemHandler.class).error("event=AUDIT_QUERY_FAILED exceptionType={}", error.getClass().getSimpleName());
        return api(new ApiException(500, "INTERNAL_ERROR", "No se pudo completar la consulta."), request);
    }
}
