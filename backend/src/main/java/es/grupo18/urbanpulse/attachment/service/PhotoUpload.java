package es.grupo18.urbanpulse.attachment.service;

import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

import lombok.extern.slf4j.Slf4j;

import org.springframework.http.HttpStatus;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import es.grupo18.urbanpulse.shared.error.ApiException;

/** Una sincronización por subida. El almacén y la base de datos no comparten transacción. */
@Slf4j
final class PhotoUpload implements TransactionSynchronization {

    // Antes del callback no se ha intentado insertar nada.
    private int outcome = STATUS_ROLLED_BACK;
    private boolean committing;

    @Override
    public void beforeCommit(boolean readOnly) {
        committing = true;
    }

    private boolean canDelete(RuntimeException failure) {
        if (outcome != STATUS_ROLLED_BACK)
            return false;
        // JPA puede traducir un fallo de comunicación en commit y Spring intentar un rollback ya sin transacción.
        // Después de entrar en commit exigimos además un rechazo explícito, nunca una desconexión o un timeout.
        if (!committing || failure instanceof org.springframework.transaction.UnexpectedRollbackException)
            return true;
        if (org.springframework.core.NestedExceptionUtils.getMostSpecificCause(failure) instanceof java.sql.SQLException sql) {
            String state = sql.getSQLState();
            return state != null && (state.startsWith("23") || state.equals("P0001")
                    || state.equals("40001") || state.equals("40P01"));
        }
        return false;
    }

    @Override
    public void afterCompletion(int status) {
        outcome = status;
    }

    /**
     * Almacena fuera de SQL y observa la finalización de la transacción de metadatos. Los dos servicios suspenden
     * la transacción del llamador. El diagnóstico se ejecuta después de salir de la plantilla, con otra lectura.
     */
    static <T> T save(ObjectStorageService storage, String key, PreparedPhoto photo, TransactionTemplate write,
            Supplier<T> persist, BooleanSupplier referenced) {
        try {
            storage.upload(key, photo.bytes(), photo.type().getMimeType());
        } catch (RuntimeException failure) {
            // La clave aleatoria solo aparece en el registro restringido de conciliación.
            log.warn("event=PHOTO_PUT_UNKNOWN key={} type={}", key, failure.getClass().getSimpleName());
            throw unavailable(failure);
        }

        var completion = new PhotoUpload();
        try {
            return write.execute(tx -> {
                TransactionSynchronizationManager.registerSynchronization(completion);
                completion.outcome = STATUS_UNKNOWN;
                return persist.get();
            });
        } catch (RuntimeException failure) {
            if (completion.canDelete(failure)) {
                try {
                    storage.delete(key);
                } catch (RuntimeException cleanup) {
                    if (cleanup != failure)
                        failure.addSuppressed(cleanup);
                    log.error("event=PHOTO_COMPENSATION_FAILED key={} primaryType={} cleanupType={}", key,
                            failure.getClass().getSimpleName(), cleanup.getClass().getSimpleName());
                }
                throw failure;
            }
            if (completion.outcome != STATUS_COMMITTED) {
                // La ausencia inmediata de una referencia no demuestra rollback.
                try {
                    log.warn("event=PHOTO_COMMIT_UNKNOWN key={} referenced={}", key, referenced.getAsBoolean());
                } catch (RuntimeException diagnostic) {
                    if (diagnostic != failure)
                        failure.addSuppressed(diagnostic);
                    log.warn("event=PHOTO_COMMIT_UNKNOWN key={} verification=unavailable", key);
                }
            }
            throw unavailable(failure);
        }
    }

    private static ApiException unavailable(RuntimeException cause) {
        var problem = new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "ATTACHMENT_STORAGE_ERROR",
                "No se pudo confirmar la subida. Consulte la colección antes de repetirla.");
        problem.initCause(cause);
        return problem;
    }
}
