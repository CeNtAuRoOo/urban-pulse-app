package es.grupo18.urbanpulse.shared.web;

import java.io.IOException;
import java.util.regex.Pattern;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.http.HttpStatus;

import es.grupo18.urbanpulse.shared.error.ProblemDetailFactory;

/** Políticas de cuerpos JSON. Los formularios de fotos mantienen los límites multipart del contenedor. */
public enum JsonBodyLimits {
    /** Autenticación, verificación de correo, contraseñas e invitaciones. */
    IDENTITY(16_384),
    /** Resto de escrituras JSON y terminaciones municipales que prohíben el cuerpo. */
    GENERAL(65_536);

    private static final Pattern AUTH = Pattern
            .compile("/api/v1/(auth/(login|register|email-verifications/(confirm|resend))"
                    + "|users/me/(password-changes|staff-invitation-redemptions)|staff-invitations(/[^/]+/revocations)?)");
    private static final Pattern CREATE = Pattern.compile("/api/v1/(categories|departments|reports"
            + "|reports/[^/]+/(reviews|information-responses)"
            + "|incidents/[^/]+/(priority-decisions|status-changes|comments|assignments(/[^/]+/(acceptance|termination))?)"
            + "|departments/[^/]+/(teams(/[^/]+/members(/[^/]+/termination)?)?|memberships/[^/]+/termination))");
    private static final Pattern PATCH = Pattern
            .compile("/api/v1/((reports|users|categories|departments)/[^/]+" + "|departments/[^/]+/teams/[^/]+)");
    private static final Pattern PUT = Pattern.compile("/api/v1/(reports/[^/]+/incident|incidents/[^/]+/department)");

    private final int limit;

    JsonBodyLimits(int limit) {
        this.limit = limit;
    }

    /**
     * Ruta de aplicación que comparten los filtros de tamaño y cuota en el servlet raíz.
     *
     * @param request petición del contenedor
     * @return ruta resuelta, o la ruta sin contexto si el servlet no aporta un mapeo
     */
    public static String path(HttpServletRequest request) {
        String path = request.getServletPath();
        return path == null || path.isEmpty() ? request.getRequestURI().substring(request.getContextPath().length())
                : path;
    }

    /**
     * Determina qué escrituras quedan cubiertas por el presupuesto de bytes.
     *
     * @param request petición en el contexto de la aplicación
     * @return true solo para el método y recurso protegidos por esta política
     */
    public boolean applies(HttpServletRequest request) {
        String path = path(request);
        return switch (request.getMethod()) {
        case "POST" -> (this == IDENTITY ? AUTH : CREATE).matcher(path).matches();
        case "PATCH" -> this == GENERAL && PATCH.matcher(path).matches();
        case "PUT" -> this == GENERAL && PUT.matcher(path).matches();
        default -> false;
        };
    }

    /**
     * Lee hasta un byte adicional para detectar el exceso incluso sin Content-Length.
     *
     * @param request  petición original cuyo flujo solo se consume aquí
     * @param response destino del rechazo antes de continuar la cadena
     * @param problems emisor de errores HTTP
     * @return contenido íntegro, o null después de responder con 413
     * @throws IOException si falla la lectura o el envío
     */
    public byte[] read(HttpServletRequest request, HttpServletResponse response, ProblemDetailFactory problems)
            throws IOException {
        byte[] body = request.getInputStream().readNBytes(limit + 1);
        if (body.length <= limit)
            return body;
        problems.write(request, response, HttpStatus.valueOf(413), "PAYLOAD_TOO_LARGE",
                "El cuerpo JSON no puede superar " + limit + " bytes.");
        return null;
    }
}
