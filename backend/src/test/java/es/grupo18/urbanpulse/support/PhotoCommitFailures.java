package es.grupo18.urbanpulse.support;

import jakarta.persistence.EntityManagerFactory;

import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Inyecta pérdida de confirmación justo después de la operación real en PostgreSQL, solo en el hilo del caso. */
public class PhotoCommitFailures extends JpaTransactionManager {
    public enum Failure {
        AFTER_COMMIT, LOST_CONFIRMATION, TRANSLATED_DISCONNECT, NO_REFERENCE, DIAGNOSTIC_UNAVAILABLE
    }

    private final ThreadLocal<Failure> next = new ThreadLocal<>();
    private final ThreadLocal<Boolean> diagnostic = new ThreadLocal<>();

    public PhotoCommitFailures(EntityManagerFactory factory) {
        super(factory);
    }

    public void failNextWrite(Failure failure) {
        next.set(failure);
    }

    public boolean diagnosticStarted() {
        return Boolean.TRUE.equals(diagnostic.get());
    }

    public void resetFailure() {
        next.remove();
        diagnostic.remove();
    }

    @Override
    protected void doBegin(Object transaction, TransactionDefinition definition) {
        if (diagnostic.get() != null) {
            diagnostic.set(true);
            if (next.get() == Failure.DIAGNOSTIC_UNAVAILABLE)
                throw new TransactionSystemException("diagnostic");
        }
        super.doBegin(transaction, definition);
    }

    @Override
    protected void doCommit(DefaultTransactionStatus status) {
        var failure = next.get();
        if (failure == null || status.isReadOnly()) {
            super.doCommit(status);
            return;
        }
        if (failure == Failure.AFTER_COMMIT) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    throw new IllegalStateException(failure.name());
                }
            });
            super.doCommit(status);
            return;
        }
        if (failure == Failure.NO_REFERENCE)
            super.doRollback(status);
        else
            super.doCommit(status);
        diagnostic.set(false);
        if (failure == Failure.TRANSLATED_DISCONNECT)
            throw new org.springframework.dao.DataAccessResourceFailureException(failure.name(),
                    new java.sql.SQLException("disconnected", "08006"));
        throw new TransactionSystemException(failure.name());
    }
}
