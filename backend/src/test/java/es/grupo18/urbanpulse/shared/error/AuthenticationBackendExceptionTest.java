package es.grupo18.urbanpulse.shared.error;

import java.sql.SQLException;
import java.sql.SQLNonTransientConnectionException;
import java.sql.SQLRecoverableException;
import java.sql.SQLTimeoutException;
import java.sql.SQLTransientConnectionException;
import java.util.List;

import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.InvalidDataAccessApiUsageException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.dao.RecoverableDataAccessException;
import org.springframework.dao.TransientDataAccessResourceException;
import org.springframework.jdbc.BadSqlGrammarException;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.TransactionSystemException;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class AuthenticationBackendExceptionTest {

    @Test
    void recognizesTypedResourceFailuresAndWrappedPostgresConnectionStates() {
        for (Throwable failure : List.of(new DataAccessResourceFailureException("private"),
                new TransientDataAccessResourceException("private"), new RecoverableDataAccessException("private"),
                new QueryTimeoutException("private"), new SQLTransientConnectionException("private"),
                new SQLNonTransientConnectionException("private"), new SQLRecoverableException("private"),
                new SQLTimeoutException("private"))) {
            assertThat(DatabaseFailure.classify(failure))
                    .as(failure.getClass().getSimpleName()).isNotEqualTo(DatabaseFailure.OTHER);
            assertThat(DatabaseFailure.classify(new CannotCreateTransactionException("private transaction", failure)))
                            .isNotEqualTo(DatabaseFailure.OTHER);
        }
        for (String sqlState : List.of("08001", "08006", "53300", "57P01", "57P02", "57P03")) {
            var failure = new TransactionSystemException("private transaction",
                    new SQLException("private SQL", sqlState));
            var sanitized = new AuthenticationBackendException(failure);
            assertThat(sanitized.isUnavailable()).as(sqlState).isTrue();
            assertThat(sanitized.failureType()).isEqualTo(TransactionSystemException.class.getName());
            assertThat(sanitized).hasNoCause().hasMessage("Fallo del backend de autenticación.");
        }
    }

    @Test
    void distinguishesLockCancellationAndTransactionExpiryFromDisconnection() {
        for (var state : List.of("55P03", "57014", "25P04")) {
            var failure = new TransactionSystemException("private", new SQLException("private", state));
            assertThat(DatabaseFailure.classify(failure)).as(state).isEqualTo(DatabaseFailure.TIMEOUT);
            assertThat(new AuthenticationBackendException(failure).isUnavailable()).isTrue();
        }
        assertThat(DatabaseFailure.classify(new SQLException("private", "08006")))
                .isEqualTo(DatabaseFailure.UNAVAILABLE);
    }

    @Test
    void doesNotClassifySqlBugsIntegrityErrorsOrUnknownTransactionsAsOutages() {
        for (Throwable failure : List.of(
                new BadSqlGrammarException("private", "private", new SQLException("private", "42601")),
                new DataIntegrityViolationException("private", new SQLException("private", "23505")),
                new InvalidDataAccessApiUsageException("private"),
                new CannotCreateTransactionException("connection unavailable"),
                new IllegalStateException("connection refused"), new SQLException("connection refused"),
                new SQLException("private", "40001"), new SQLException("private", "40P01"))) {
            assertThat(DatabaseFailure.classify(failure))
                    .as(failure.getClass().getSimpleName()).isEqualTo(DatabaseFailure.OTHER);
        }
    }
}
