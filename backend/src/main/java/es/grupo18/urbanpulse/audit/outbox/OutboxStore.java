package es.grupo18.urbanpulse.audit.outbox;

import java.time.Duration;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Cada operación abre una transacción independiente. El token protege una reserva frente a intentos anteriores. */
@Repository
@Transactional(propagation = Propagation.REQUIRES_NEW)
public class OutboxStore {
    private final JdbcClient jdbc;

    /**
     * Cada llamada abre y completa una transacción independiente.
     *
     * @param jdbc acceso a la base de dominio
     */
    public OutboxStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Identifica el intento que puede confirmar o reprogramar este hecho.
     *
     * @param id       UUIDv7 del hecho original
     * @param payload  JSON inmutable que se reenvía íntegro
     * @param version  versión que determina la ruta AMQP
     * @param attempts número de reservas, incluida esta
     * @param lease    token de la reserva actual, distinto en cada intento
     */
    public record Delivery(UUID id, String payload, int version, long attempts, UUID lease) {
    }

    /**
     * Describe la presión de publicación local en el instante de consulta.
     *
     * @param pending       filas pendientes o con reserva, incluso si el próximo intento es futuro
     * @param oldestSeconds edad desde el registro de la primera de esas filas, cero sin pendientes
     * @param failed        pendientes con fallo registrado en un intento anterior
     */
    public record Metrics(long pending, double oldestSeconds, long failed) {
    }

    /**
     * Reserva una única entrega elegible y confirma la reserva antes de volver al publicador.
     *
     * @param lease periodo de exclusión antes de que otro trabajador pueda recuperar la fila
     * @return entrega reservada, o vacío si no hay ninguna disponible y libre de bloqueo
     */
    public Optional<Delivery> claim(Duration lease) {
        return jdbc.sql("""
                with candidate as (
                  select id from audit_outbox
                  where state <> 'PUBLISHED'
                    and ((state='PENDING' and next_attempt_at<=statement_timestamp())
                      or (state='IN_FLIGHT' and lease_until<=statement_timestamp()))
                  order by next_attempt_at,recorded_at,id for update skip locked limit 1
                )
                update audit_outbox o set state='IN_FLIGHT',lease_token=?,
                  lease_until=clock_timestamp()+(? * interval '1 millisecond'),attempts=attempts+1
                from candidate c where o.id=c.id
                returning o.id,o.payload,o.schema_version,o.attempts,o.lease_token
                """).params(UUID.randomUUID(), lease.toMillis())
                .query((rs, row) -> new Delivery(rs.getObject(1, UUID.class), rs.getString(2), rs.getInt(3),
                        rs.getLong(4), rs.getObject(5, UUID.class)))
                .optional();
    }

    /**
     * Marca la confirmación de enrutamiento del broker, sin afirmar que el consumidor ya haya persistido.
     *
     * @param d entrega confirmada
     * @return si el token todavía correspondía a esta reserva
     */
    public boolean published(Delivery d) {
        return jdbc.sql("""
                update audit_outbox set state='PUBLISHED',published_at=clock_timestamp(),
                lease_token=null,lease_until=null,failure_code=null where id=? and lease_token=? and state='IN_FLIGHT'
                """).params(d.id(), d.lease()).update() == 1;
    }

    /**
     * Libera solo la reserva del intento que falló. Si fue sustituida, deja intacta la fila.
     *
     * @param d       entrega fallida o sin confirmación concluyente
     * @param failure diagnóstico de transporte sin contenido ni credenciales
     * @param delay   demora mínima del siguiente intento
     * @return si se pudo reprogramar bajo la misma reserva
     */
    public boolean retry(Delivery d, String failure, Duration delay) {
        return jdbc.sql("""
                update audit_outbox set state='PENDING',failure_code=?,lease_token=null,lease_until=null,
                next_attempt_at=clock_timestamp()+(? * interval '1 millisecond')
                where id=? and lease_token=? and state='IN_FLIGHT'
                """).params(failure, delay.toMillis(), d.id(), d.lease()).update() == 1;
    }

    /** {@return una muestra de la cola pendiente, sin agregar las publicaciones históricas} */
    @Transactional(readOnly = true, propagation = Propagation.REQUIRES_NEW)
    public Metrics metrics() {
        return jdbc.sql("""
                select count(*), coalesce(extract(epoch from statement_timestamp() - min(recorded_at)), 0),
                       count(failure_code)
                  from audit_outbox where state <> 'PUBLISHED'
                """).query((rs, row) -> new Metrics(rs.getLong(1), rs.getDouble(2), rs.getLong(3))).single();
    }
}
