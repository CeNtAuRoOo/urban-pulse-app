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
        if (org.springframework.core.NestedExceptionUtils
                .getMostSpecificCause(failure) instanceof java.sql.SQLException sql) {
            String state = sql.getSQLState();
            return state != null && (state.startsWith("23") || state.equals("P0001") || state.equals("40001")
                    || state.equals("40P01"));
        }
        return false;
    }

    @Override
    public void afterCompletion(int status) {
        outcome = status;
    }

    /**
     * Almacena fuera de SQL y observa la finalización de la transacción de metadatos. Los dos servicios suspenden la
     * transacción del llamador. El diagnóstico se ejecuta después de salir de la plantilla, con otra lectura.
     */
    static <T> T save(ObjectStorageService storage, String key, PreparedPhoto photo, TransactionTemplate write,
            Supplier<T> persist, BooleanSupplier referenced) {
        try {
            storage.upload(key, photo.bytes(), photo.type().getMimeType());
        } catch (RuntimeException failure) {
            log.atWarn().addKeyValue("event", "PHOTO_PUT_UNKNOWN").addKeyValue("objectId", objectId(key))
                    .addKeyValue("exceptionType", failure.getClass().getSimpleName()).log("PUT sin confirmar");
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
                    log.atError().addKeyValue("event", "PHOTO_COMPENSATION_FAILED")
                            .addKeyValue("objectId", objectId(key))
                            .addKeyValue("primaryType", failure.getClass().getSimpleName())
                            .addKeyValue("cleanupType", cleanup.getClass().getSimpleName())
                            .log("Compensación de fotografía fallida");
                }
                throw failure;
            }
            if (completion.outcome != STATUS_COMMITTED) {
                // La ausencia inmediata de una referencia no demuestra rollback.
                try {
                    log.atWarn().addKeyValue("event", "PHOTO_COMMIT_UNKNOWN").addKeyValue("objectId", objectId(key))
                            .addKeyValue("referenced", referenced.getAsBoolean()).log("Commit sin confirmar");
                } catch (RuntimeException diagnostic) {
                    if (diagnostic != failure)
                        failure.addSuppressed(diagnostic);
                    log.atWarn().addKeyValue("event", "PHOTO_COMMIT_UNKNOWN").addKeyValue("objectId", objectId(key))
                            .addKeyValue("verification", "unavailable").log("Commit y referencia sin confirmar");
                }
            }
            throw unavailable(failure);
        }
    }

    // Solo el UUID v4 generado por los dos servicios, sin rutas ni nombres de cliente.
    private static String objectId(String key) {
        String id = key.substring(key.lastIndexOf('/') + 1);
        return id.matches("[a-f0-9]{8}-[a-f0-9]{4}-4[a-f0-9]{3}-[89ab][a-f0-9]{3}-[a-f0-9]{12}") ? id : null;
    }

    private static ApiException unavailable(RuntimeException cause) {
        var problem = new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "ATTACHMENT_STORAGE_ERROR",
                "No se pudo confirmar la subida. Consulte la colección antes de repetirla.");
        problem.initCause(cause);
        return problem;
    }
}
