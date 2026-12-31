package es.grupo18.urbanpulse.shared.error;

import java.sql.SQLException;
import java.sql.SQLNonTransientConnectionException;
import java.sql.SQLRecoverableException;
import java.sql.SQLTimeoutException;
import java.sql.SQLTransientConnectionException;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.dao.RecoverableDataAccessException;
import org.springframework.dao.TransientDataAccessResourceException;
import org.springframework.transaction.TransactionTimedOutException;

/** Distingue plazos y fallos de conexión de errores SQL que requieren diagnóstico. */
public enum DatabaseFailure {
    /** Cancelación de sentencia, espera de un bloqueo o vencimiento de la transacción. */
    TIMEOUT,
    /** No se pudo obtener o mantener el recurso. */
    UNAVAILABLE,
    /** No hay evidencia de indisponibilidad. */
    OTHER;

    /**
     * Clasifica por tipo y SQLSTATE a través de los envoltorios de JDBC, Hibernate y Spring. El resultado no informa de
     * si se confirmó una transacción interrumpida.
     *
     * @param failure error de persistencia o de la transacción
     * @return categoría utilizable para decidir la respuesta HTTP
     */
    public static DatabaseFailure classify(Throwable failure) {
        Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        var result = OTHER;
        for (Throwable cause = failure; cause != null && visited.add(cause); cause = cause.getCause()) {
            if (cause instanceof QueryTimeoutException || cause instanceof SQLTimeoutException
                    || cause instanceof TransactionTimedOutException
                    || cause instanceof jakarta.persistence.QueryTimeoutException) {
                return TIMEOUT;
            }
            if (cause instanceof DataAccessResourceFailureException
                    || cause instanceof TransientDataAccessResourceException
                    || cause instanceof RecoverableDataAccessException
                    || cause instanceof SQLTransientConnectionException
                    || cause instanceof SQLNonTransientConnectionException
                    || cause instanceof SQLRecoverableException) {
                result = UNAVAILABLE;
            }
            if (cause instanceof SQLException sql && sql.getSQLState() != null) {
                String state = sql.getSQLState();
                if (Set.of("55P03", "57014", "25P04").contains(state))
                    return TIMEOUT;
                if (state.startsWith("08") || Set.of("53300", "57P01", "57P02", "57P03").contains(state)) {
                    result = UNAVAILABLE;
                }
            }
        }
        return result;
    }
}
