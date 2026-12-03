package es.grupo18.urbanpulse.audit.exception;

public class ApiException extends RuntimeException {
    private final int status;
    private final String code;
    public ApiException(int status, String code, String message) { super(message); this.status = status; this.code = code; }
    public int status() { return status; }
    public String code() { return code; }
    public static ApiException badRequest() { return new ApiException(400, "INVALID_QUERY", "Parámetros de consulta no válidos."); }
    public static ApiException notFound() { return new ApiException(404, "REPORT_NOT_FOUND", "Reporte no encontrado."); }
}
