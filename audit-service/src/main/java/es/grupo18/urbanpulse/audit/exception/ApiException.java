package es.grupo18.urbanpulse.audit.exception;

/**
 * Rechazo HTTP con código estable y un mensaje apto para el cliente.
 */
public class ApiException extends RuntimeException {
    /** Estado de la respuesta HTTP sin detalles internos de la causa. */
    private final int status;
    /** Código de problema estable para consumidores. */
    private final String code;
    /**
     * Conserva únicamente los datos necesarios para construir el problema público.
     *
     * @param status estado HTTP
     * @param code motivo legible por el cliente
     * @param message explicación sin detalles de infraestructura
     */
    public ApiException(int status, String code, String message) { super(message); this.status = status; this.code = code; }
    /**
     * {@return estado HTTP del problema}
     */
    public int status() { return status; }
    /**
     * {@return identificador del motivo con independencia del texto}
     */
    public String code() { return code; }
    /**
     * {@return error común para filtros y cursores inválidos}
     */
    public static ApiException badRequest() { return new ApiException(400, "INVALID_QUERY", "Parámetros de consulta no válidos."); }
    /**
     * {@return el mismo error para un reporte inexistente o no visible}
     */
    public static ApiException notFound() { return new ApiException(404, "REPORT_NOT_FOUND", "Reporte no encontrado."); }
}
