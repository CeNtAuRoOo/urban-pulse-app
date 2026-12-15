package es.grupo18.urbanpulse.attachment.service;

import java.time.Clock;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;

import org.junit.jupiter.api.Test;

import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Decisión de compensación independiente del resultado observado por el cliente. */
class WorkEvidenceServiceTest {
    private final ObjectStorageService storage = mock(ObjectStorageService.class);
    private final JdbcClient sql = mock(JdbcClient.class, RETURNS_DEEP_STUBS);
    private final WorkEvidenceService service = new WorkEvidenceService(sql, null, null, null, storage, null,
            Clock.systemUTC(), mock(PlatformTransactionManager.class), mock(es.grupo18.urbanpulse.audit.outbox.AuditRecorder.class));
    private final String key = "work/" + UUID.randomUUID();

    /** Ni una lectura posterior vacía ni un fallo de verificación acreditan rollback. */
    @Test
    void unknownCommitKeepsObjectWithOrWithoutVisibleReference() {
        var query = sql.sql("select exists(select from work_evidence where storage_key=?)").param(key)
                .query(Boolean.class);
        when(query.single()).thenReturn(true, false).thenThrow(new IllegalStateException("synthetic read"));
        for (int attempt = 0; attempt < 3; attempt++)
            service.compensate(key, TransactionSynchronization.STATUS_UNKNOWN, new IllegalStateException("commit"));
        verify(query, times(3)).single();
        verifyNoInteractions(storage);
    }

    /** Un fallo comunicado después del commit nunca retira el objeto confirmado. */
    @Test
    void onlyProvenRollbackDeletesTheNewKey() {
        var failure = new IllegalStateException("synthetic");
        service.compensate(key, TransactionSynchronization.STATUS_COMMITTED, failure);
        verifyNoInteractions(storage);
        service.compensate(key, TransactionSynchronization.STATUS_ROLLED_BACK, failure);
        verify(storage).delete(key);
    }
}
