package es.grupo18.urbanpulse.attachment.service;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import lombok.extern.slf4j.Slf4j;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import es.grupo18.urbanpulse.attachment.dto.WorkEvidence;
import es.grupo18.urbanpulse.incidents.model.IncidentStatus;
import es.grupo18.urbanpulse.incidents.repository.IncidentRepository;
import es.grupo18.urbanpulse.processing.model.Assignment;
import es.grupo18.urbanpulse.processing.repository.WorkHistoryRepository;
import es.grupo18.urbanpulse.processing.service.MunicipalContext;
import es.grupo18.urbanpulse.processing.service.WorkService.Scope;
import es.grupo18.urbanpulse.shared.error.ApiException;
import es.grupo18.urbanpulse.shared.time.BusinessTime;

/** Mantiene los bytes en el almacén y confirma su referencia bajo el bloqueo del expediente. */
@Service
@Slf4j
@Transactional(propagation = Propagation.NOT_SUPPORTED)
public class WorkEvidenceService {
    private final JdbcClient sql;
    private final WorkHistoryRepository jobs;
    private final MunicipalContext context;
    private final IncidentRepository incidents;
    private final ObjectStorageService storage;
    private final ImageSanitizer images;
    private final Clock clock;
    private final es.grupo18.urbanpulse.audit.outbox.AuditRecorder recorder;
    private final TransactionTemplate read;
    private final TransactionTemplate write;
    private static final String ACTIVE = " from work_evidence where assignment_id=? and deleted_at is null";
    private static final String FIELDS = "select id,assignment_id,uploaded_by,file_name,content_type,size_bytes,description,created_at";

    /** Configura confirmación independiente e instantáneas de lectura cortas. */
    WorkEvidenceService(JdbcClient sql, WorkHistoryRepository jobs, MunicipalContext context,
            IncidentRepository incidents, ObjectStorageService storage, ImageSanitizer images, Clock clock,
            PlatformTransactionManager manager, es.grupo18.urbanpulse.audit.outbox.AuditRecorder recorder) {
        this.recorder = recorder;
        this.sql = sql;
        this.jobs = jobs;
        this.context = context;
        this.incidents = incidents;
        this.storage = storage;
        this.images = images;
        this.clock = clock;
        read = new TransactionTemplate(manager);
        read.setReadOnly(true);
        read.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        write = new TransactionTemplate(manager);
        write.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /** Comprueba el padre y limita la vía técnica a su trabajo actual incluso si conoce otro UUID. */
    private Assignment visible(Scope s, UUID job, MunicipalContext.View access) {
        return jobs.assignment(s.incident(), job)
                .filter(assignment -> access.readsHistory() || assignment.endedAt() == null)
                .orElseThrow(WorkEvidenceService::missing);
    }

    /** Exige trabajo aceptado y vigente después de comprobar el ámbito del actor. */
    private static void writable(MunicipalContext.View access, Assignment job) {
        var state = access.parent().getStatus();
        if (job.endedAt() != null || job.acceptedAt() == null
                || state != IncidentStatus.WORK_ASSIGNED && state != IncidentStatus.IN_PROGRESS)
            throw new ApiException(HttpStatus.CONFLICT, "WORK_EVIDENCE_FROZEN", "El trabajo no admite fotografías.");
    }

    /** Revalida el ejecutor y la plaza. El bloqueo del padre serializa altas, bajas y fin del trabajo. */
    private void checkUpload(Scope s, UUID job, boolean lock) {
        var access = context.open(s, lock);
        Assignment work = visible(s, job, access);
        if (!incidents.executes(s.actor(), s.incident()))
            throw forbidden();
        writable(access, work);
        if (sql.sql("select count(*)" + ACTIVE).param(job).query(Integer.class).single() >= 5)
            throw new ApiException(HttpStatus.CONFLICT, "ATTACHMENT_LIMIT_REACHED", "El trabajo ya tiene cinco fotos.");
    }

    /**
     * Sanea, almacena y confirma en una transacción independiente.
     *
     * @param s           sesión y expediente
     * @param job         asignación de la ruta
     * @param file        archivo multipart
     * @param description pie opcional de foto
     * @return metadatos de la fotografía confirmada
     */
    public WorkEvidence upload(Scope s, UUID job, MultipartFile file, String description) {
        read.executeWithoutResult(tx -> checkUpload(s, job, false));
        var photo = PreparedPhoto.prepare(images, file, description);
        String declared = file.getContentType();
        if (declared != null && !declared.equalsIgnoreCase("application/octet-stream")
                && !declared.equalsIgnoreCase(photo.type().getMimeType()))
            throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "INVALID_IMAGE", "El tipo declarado no coincide.");
        String key = "work/" + UUID.randomUUID();
        try {
            storage.upload(key, photo.bytes(), photo.type().getMimeType());
        } catch (RuntimeException failure) {
            log.warn("event=WORK_EVIDENCE_PUT_FAILED key={} type={}", key, failure.getClass().getSimpleName());
            throw unavailable();
        }
        // Antes de entrar en el callback todavía no se ha intentado insertar la referencia.
        var completion = new AtomicInteger(TransactionSynchronization.STATUS_ROLLED_BACK);
        try {
            return write.execute(tx -> {
                completion.set(TransactionSynchronization.STATUS_UNKNOWN);
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override
                    public void afterCompletion(int status) {
                        completion.set(status);
                    }
                });
                checkUpload(s, job, true);
                Instant at = BusinessTime.after(clock.instant(), incidents.latestActorActivity(s.incident(), s.actor()));
                var evidence = sql
                        .sql("""
                                insert into work_evidence(assignment_id,uploaded_by,file_name,content_type,size_bytes,
                                    storage_key,description,created_at) values(?,?,?,?,?,?,?,?) returning *
                                """).params(job, s.actor(), photo.filename(), photo.type().getMimeType(),
                                photo.bytes().length, key, description, Timestamp.from(at))
                        .query(WorkEvidence.class).single();
                recorder.record("TECHNICAL_EVIDENCE_CREATED","TECHNICAL_EVIDENCE",evidence.id(),s.actor(),null,s.incident(),at,
                        java.util.Map.of("assignmentId",job.toString()));
                return evidence;
            });
        } catch (RuntimeException failure) {
            compensate(key, completion.get(), failure);
            throw failure;
        }
    }

    /** Un commit incierto conserva el objeto incluso si su fila aún no es visible desde otra conexión. */
    void compensate(String key, int status, RuntimeException original) {
        if (status == TransactionSynchronization.STATUS_COMMITTED)
            return;
        if (status == TransactionSynchronization.STATUS_UNKNOWN) {
            try {
                Boolean referenced = read
                        .execute(tx -> sql.sql("select exists(select from work_evidence where storage_key=?)")
                                .param(key).query(Boolean.class).single());
                log.warn("event=WORK_EVIDENCE_COMMIT_UNKNOWN key={} referenced={}", key, referenced);
            } catch (RuntimeException unavailable) {
                log.warn("event=WORK_EVIDENCE_COMMIT_UNKNOWN key={} verification=unavailable", key);
            }
            return;
        }
        try {
            storage.delete(key);
        } catch (RuntimeException cleanup) {
            log.error("event=WORK_EVIDENCE_COMPENSATION_FAILED key={} primaryType={} cleanupType={}", key,
                    original.getClass().getSimpleName(), cleanup.getClass().getSimpleName());
        }
    }

    /**
     * Lista activa de cardinalidad máxima cinco.
     *
     * @param s   sesión y expediente
     * @param job asignación de la ruta
     * @return colección autorizada
     */
    public List<WorkEvidence> list(Scope s, UUID job) {
        return read.execute(tx -> {
            visible(s, job, context.open(s, false));
            return sql.sql(FIELDS + ACTIVE + " order by created_at desc,id desc").param(job).query(WorkEvidence.class)
                    .list();
        });
    }

    /**
     * Lee una foto del trabajo autorizado.
     *
     * @param s   sesión y expediente
     * @param job asignación de la ruta
     * @param id  identificador del recurso solicitado
     * @return recurso autorizado bajo su padre
     */
    public WorkEvidence detail(Scope s, UUID job, UUID id) {
        return read.execute(tx -> {
            visible(s, job, context.open(s, false));
            return active(job, id);
        });
    }

    /**
     * Comprueba la referencia antes y después de descargar, sin transacción durante I/O.
     *
     * @param s   sesión y expediente
     * @param job asignación de la ruta
     * @param id  identificador del recurso solicitado
     * @return contenido saneado y datos de descarga
     */
    public AttachmentContent content(Scope s, UUID job, UUID id) {
        String key = read.execute(tx -> {
            visible(s, job, context.open(s, false));
            return sql.sql("select storage_key" + ACTIVE + " and id=?").params(job, id).query(String.class).optional()
                    .orElseThrow(WorkEvidenceService::missing);
        });
        byte[] bytes;
        try {
            bytes = storage.download(key);
        } catch (RuntimeException failure) {
            throw unavailable();
        }
        var photo = detail(s, job, id);
        if (bytes.length != photo.sizeBytes() || bytes.length > ImageSanitizer.MAX_BYTES)
            throw unavailable();
        return new AttachmentContent(photo.fileName(), photo.contentType(), bytes.length, bytes);
    }

    /**
     * Registra al responsable de la retirada y conserva la fila y el objeto.
     *
     * @param s   sesión y expediente
     * @param job asignación de la ruta
     * @param id  identificador del recurso solicitado
     */
    public void delete(Scope s, UUID job, UUID id) {
        write.executeWithoutResult(tx -> {
            var access = context.open(s, true);
            Assignment assignment = visible(s, job, access);
            var photo = active(job, id);
            boolean author = photo.uploadedBy().equals(s.actor()) && incidents.executes(s.actor(), s.incident())
                    && assignment.endedAt() == null;
            if (!author && (!access.supervises() || context.ownReport(s)))
                throw forbidden();
            writable(access, assignment);
            Instant at = BusinessTime.after(clock.instant(), incidents.latestActorActivity(s.incident(), s.actor()));
            sql.sql("update work_evidence set deleted_at=?,deleted_by=? where id=?")
                    .params(Timestamp.from(at), s.actor(), id).update();
            recorder.record("TECHNICAL_EVIDENCE_DELETED","TECHNICAL_EVIDENCE",id,s.actor(),null,s.incident(),at,
                    java.util.Map.of("assignmentId",job.toString()));
        });
    }

    /** Resuelve únicamente hijos activos del padre. */
    private WorkEvidence active(UUID job, UUID id) {
        return sql.sql(FIELDS + ACTIVE + " and id=?").params(job, id).query(WorkEvidence.class).optional()
                .orElseThrow(WorkEvidenceService::missing);
    }

    /** Recurso oculto, retirado o inexistente. */
    private static ApiException missing() {
        return new ApiException(HttpStatus.NOT_FOUND, "WORK_EVIDENCE_NOT_FOUND", "Recurso no encontrado.");
    }

    /** Cuenta visible que carece de competencia de escritura. */
    private static ApiException forbidden() {
        return new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN", "Operación no permitida.");
    }

    /** Error de transporte saneado. */
    private static ApiException unavailable() {
        return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "ATTACHMENT_STORAGE_ERROR",
                "Almacenamiento no disponible.");
    }
}
