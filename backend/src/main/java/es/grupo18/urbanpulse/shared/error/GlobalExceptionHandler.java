package es.grupo18.urbanpulse.shared.error;

import java.util.List;

import jakarta.persistence.EntityNotFoundException;
import jakarta.servlet.http.HttpServletRequest;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import org.springframework.core.NestedExceptionUtils;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MultipartException;

import org.apache.tomcat.util.http.fileupload.FileUploadException;
import org.apache.tomcat.util.http.fileupload.InvalidFileNameException;
import org.apache.tomcat.util.http.fileupload.MultipartStream;
import org.apache.tomcat.util.http.fileupload.impl.FileCountLimitExceededException;
import org.apache.tomcat.util.http.fileupload.impl.InvalidContentTypeException;

import tools.jackson.databind.exc.UnrecognizedPropertyException;

/**
 * Gestiona globalmente las excepciones producidas durante las peticiones REST. Transforma los errores de negocio,
 * validación y acceso en respuestas HTTP uniformes mediante objetos ProblemDetail.
 */
@RestControllerAdvice
@RequiredArgsConstructor
@Slf4j
public class GlobalExceptionHandler {

    private final ProblemDetailFactory problems;

    /**
     * Convierte el rechazo multipart previo al controlador en un error estable.
     *
     * @param ex      exceso detectado por el contenedor
     * @param request petición rechazada
     * @return 413 sin detalles internos
     */
    @ExceptionHandler(org.springframework.web.multipart.MaxUploadSizeExceededException.class)
    public ResponseEntity<ProblemDetail> multipartTooLarge(
            org.springframework.web.multipart.MaxUploadSizeExceededException ex, HttpServletRequest request) {
        return response(HttpStatus.valueOf(413), "ATTACHMENT_TOO_LARGE",
                "Máximo de 10 MiB por fotografía y 11 MiB por petición multipart.", request);
    }

    /**
     * Trata identificadores o parámetros cuyo tipo no puede interpretarse, sin devolver el valor recibido ni convertir
     * un error de entrada en HTTP 500.
     *
     * @param ex      fallo de conversión de un parámetro MVC
     * @param request petición recibida
     * @return HTTP 400 con ProblemDetail genérico
     */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ProblemDetail> parameterType(MethodArgumentTypeMismatchException ex,
            HttpServletRequest request) {
        return response(HttpStatus.BAD_REQUEST, "INVALID_PARAMETER", "Parámetro no interpretable.", request);
    }

    /**
     * Gestiona las excepciones propias de la API.
     *
     * @param ex      excepción de la API
     * @param request petición HTTP que ha provocado el error
     * @return respuesta con el estado y los detalles de la excepción
     */
    @ExceptionHandler(ApiException.class)
    public ResponseEntity<ProblemDetail> api(ApiException ex, HttpServletRequest request) {
        return response(ex.status(), ex.code(), ex.getMessage(), request);
    }

    /**
     * Gestiona los errores de validación de los datos recibidos. Devuelve un estado HTTP 422 con los campos que
     * incumplen las restricciones.
     *
     * @param ex      excepción producida por la validación
     * @param request petición HTTP que ha provocado el error
     * @return respuesta con los errores de validación
     */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ProblemDetail> validation(MethodArgumentNotValidException ex, HttpServletRequest request) {
        if (ex.getParameter().hasParameterAnnotation(ModelAttribute.class)) {
            return response(HttpStatus.BAD_REQUEST, "INVALID_PARAMETER", "Parámetros de consulta no válidos.", request);
        }
        var problem = problems.create(HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_ERROR", "Los datos no son válidos.",
                request.getRequestURI());

        problem.setProperty("errors",
                ex.getBindingResult().getFieldErrors().stream()
                        .map(error -> new ProblemDetailFactory.FieldError(error.getField(),
                                error.getCode() == null ? "INVALID" : error.getCode(), "Valor no válido."))
                        .toList());

        return ResponseEntity.unprocessableContent().contentType(MediaType.APPLICATION_PROBLEM_JSON).body(problem);
    }

    /**
     * Gestiona los errores de lectura y deserialización del cuerpo HTTP. Devuelve 422 para propiedades JSON
     * desconocidas y 400 para el resto de errores de interpretación.
     *
     * @param ex      excepción producida al interpretar el cuerpo de la petición
     * @param request petición HTTP que ha provocado el error
     * @return respuesta con el error de entrada correspondiente
     */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ProblemDetail> unreadable(HttpMessageNotReadableException ex, HttpServletRequest request) {
        for (Throwable cause = ex; cause != null; cause = cause.getCause()) {
            if (cause instanceof ApiException validation && validation.status() == HttpStatus.UNPROCESSABLE_CONTENT) {
                return api(validation, request);
            }
            if (cause instanceof UnrecognizedPropertyException) {
                var problem = problems.create(HttpStatus.UNPROCESSABLE_CONTENT, "UNKNOWN_PROPERTY",
                        "La petición contiene campos no admitidos.", request.getRequestURI());

                problem.setProperty("errors",
                        List.of(new ProblemDetailFactory.FieldError("body", "UNKNOWN_PROPERTY", "Campo no admitido.")));

                return ResponseEntity.unprocessableContent().contentType(MediaType.APPLICATION_PROBLEM_JSON)
                        .body(problem);
            }
        }

        return response(HttpStatus.BAD_REQUEST, "INVALID_JSON", "JSON no interpretable.", request);
    }

    /**
     * Gestiona los intentos de acceso a recursos sin permisos suficientes.
     *
     * @param ex      excepción de acceso denegado
     * @param request petición HTTP que ha provocado el error
     * @return respuesta HTTP 403 con los detalles del error
     */
    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ProblemDetail> denied(AccessDeniedException ex, HttpServletRequest request) {
        return response(HttpStatus.FORBIDDEN, "FORBIDDEN", "Permisos insuficientes.", request);
    }

    /**
     * Gestiona las excepciones no tratadas por otros manejadores. Conserva el estado de los errores HTTP de cliente
     * reconocidos y devuelve 503 para indisponibilidad de PostgreSQL o 500 para otros errores. Registra solo el tipo de
     * excepción, sin mensajes, causas ni datos de petición.
     *
     * @param ex      excepción producida durante la petición
     * @param request petición HTTP que ha provocado el error
     * @return respuesta HTTP con un mensaje de error genérico
     */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<ProblemDetail> unexpected(Exception ex, HttpServletRequest request) {
        if (ex instanceof MultipartException && malformedMultipart(ex, request)) {
            return response(HttpStatus.BAD_REQUEST, "INVALID_PARAMETER", "Cuerpo multipart no válido.", request);
        }
        if (ex instanceof ErrorResponse error && error.getStatusCode().is4xxClientError()) {
            HttpStatus status = HttpStatus.valueOf(error.getStatusCode().value());
            String code = status == HttpStatus.BAD_REQUEST ? "INVALID_PARAMETER" : "HTTP_ERROR";
            return ResponseEntity.status(status).headers(error.getHeaders())
                    .cacheControl(org.springframework.http.CacheControl.noStore())
                    .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                    .body(problems.create(status, code, "Petición no admitida.", request.getRequestURI()));
        }

        if (DatabaseFailure.classify(ex) != DatabaseFailure.OTHER) {
            log.atWarn().addKeyValue("event", "API_DATABASE_UNAVAILABLE")
                    .addKeyValue("exceptionType", ex.getClass().getName()).log("Base de datos no disponible");
            return response(HttpStatus.SERVICE_UNAVAILABLE, "SERVICE_UNAVAILABLE",
                    "Servicio temporalmente no disponible.", request);
        }

        log.atError().addKeyValue("event", "API_INTERNAL_ERROR").addKeyValue("exceptionType", ex.getClass().getName())
                .log("Fallo interno de la API");
        return response(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "Error interno.", request);
    }

    /**
     * Construye una respuesta HTTP de error utilizando ProblemDetail. Añade la cabecera WWW-Authenticate cuando el
     * estado es 401.
     *
     * @param status  estado HTTP de la respuesta
     * @param code    código identificador del error
     * @param detail  descripción del error
     * @param request petición HTTP que ha provocado el error
     * @return respuesta HTTP con los detalles del problema
     */
    /** Tomcat distingue un flujo truncado de un fallo de E/S local. El límite ausente no tiene subtipo propio. */
    private static boolean malformedMultipart(Exception ex, HttpServletRequest request) {
        Throwable cause = NestedExceptionUtils.getMostSpecificCause(ex);
        if (cause instanceof MultipartStream.MalformedStreamException
                || cause instanceof MultipartStream.IllegalBoundaryException
                || cause instanceof InvalidContentTypeException || cause instanceof InvalidFileNameException
                || cause instanceof FileCountLimitExceededException) {
            return true;
        }
        if (!(cause instanceof FileUploadException))
            return false;
        try {
            String boundary = MediaType.parseMediaType(request.getContentType()).getParameter("boundary");
            return boundary == null || boundary.isBlank() || boundary.equals("\"\"");
        } catch (IllegalArgumentException invalidType) {
            return true;
        }
    }

    private ResponseEntity<ProblemDetail> response(HttpStatus status, String code, String detail,
            HttpServletRequest request) {

        var response = ResponseEntity.status(status).contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .cacheControl(org.springframework.http.CacheControl.noStore());

        if (status == HttpStatus.UNAUTHORIZED) {
            response.header(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        }

        return response.body(problems.create(status, code, detail, request.getRequestURI()));
    }

    /**
     * Gestiona los intentos de acceder a recursos que no existen.
     *
     * @param ex      excepción de recurso no encontrado
     * @param request petición HTTP que ha provocado el error
     * @return respuesta HTTP 404
     */
    @ExceptionHandler(EntityNotFoundException.class)
    public ResponseEntity<ProblemDetail> notFound(EntityNotFoundException ex, HttpServletRequest request) {
        return response(HttpStatus.NOT_FOUND, "NOT_FOUND", "El recurso solicitado no existe.", request);
    }

}
