package es.grupo18.urbanpulse.shared.error;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

import org.hibernate.exception.ConstraintViolationException;
import org.postgresql.util.PSQLException;

/** Reconoce exclusivamente colisiones de las restricciones funcionales de cada escritura. */
public final class UniqueViolation {
    private UniqueViolation() {
    }

    /**
     * Consulta los metadatos estructurados de Hibernate y del controlador PostgreSQL sin interpretar mensajes SQL.
     *
     * @param failure     excepción original, que el invocador debe propagar si no hay coincidencia
     * @param constraints nombres de restricciones o índices únicos de la operación
     * @return true solo si coinciden el estado 23505 y un nombre admitido en la misma causa
     */
    public static boolean matches(Throwable failure, String... constraints) {
        Set<String> names = Set.of(constraints);
        Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Throwable cause = failure; cause != null && visited.add(cause); cause = cause.getCause()) {
            String name = switch (cause) {
            case ConstraintViolationException h when "23505".equals(h.getSQLState()) -> h.getConstraintName();
            case PSQLException p when "23505".equals(p.getSQLState()) && p.getServerErrorMessage() != null -> p
                    .getServerErrorMessage().getConstraint();
            default -> null;
            };
            if (name != null && names.contains(name))
                return true;
        }
        return false;
    }
}
