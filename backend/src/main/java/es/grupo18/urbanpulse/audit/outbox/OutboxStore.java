package es.grupo18.urbanpulse.audit.outbox;

import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Reservas cortas con token de fencing; ninguna transacción abarca la publicación AMQP. */
@Repository
@Transactional(propagation = Propagation.REQUIRES_NEW)
public class OutboxStore {
    private final JdbcClient jdbc;
    public OutboxStore(JdbcClient jdbc) { this.jdbc = jdbc; }
    public record Delivery(UUID id, String payload, int version, long attempts, UUID lease) { }
    public record Metrics(long pending, double oldestSeconds, long confirmed, long retries, long failed) { }

    public Optional<Delivery> claim(Duration lease) {
        return jdbc.sql("""
                with candidate as (
                  select id from audit_outbox
                  where (state='PENDING' and next_attempt_at<=clock_timestamp())
                     or (state='IN_FLIGHT' and lease_until<=clock_timestamp())
                  order by next_attempt_at,recorded_at,id for update skip locked limit 1
                )
                update audit_outbox o set state='IN_FLIGHT',lease_token=?,
                  lease_until=clock_timestamp()+(? * interval '1 millisecond'),attempts=attempts+1
                from candidate c where o.id=c.id
                returning o.id,o.payload,o.schema_version,o.attempts,o.lease_token
                """).params(UUID.randomUUID(), lease.toMillis()).query((rs, row) -> new Delivery(
                        rs.getObject(1,UUID.class),rs.getString(2),rs.getInt(3),rs.getLong(4),rs.getObject(5,UUID.class))).optional();
    }

    public boolean published(Delivery d) {
        return jdbc.sql("""
                update audit_outbox set state='PUBLISHED',published_at=clock_timestamp(),
                lease_token=null,lease_until=null,failure_code=null where id=? and lease_token=? and state='IN_FLIGHT'
                """).params(d.id(), d.lease()).update() == 1;
    }

    public void retry(Delivery d, String failure, Duration delay) {
        jdbc.sql("""
                update audit_outbox set state='PENDING',failure_code=?,lease_token=null,lease_until=null,
                next_attempt_at=clock_timestamp()+(? * interval '1 millisecond')
                where id=? and lease_token=? and state='IN_FLIGHT'
                """).params(failure, delay.toMillis(), d.id(), d.lease()).update();
    }

    @Transactional(readOnly = true, propagation = Propagation.REQUIRES_NEW)
    public Metrics metrics() {
        return jdbc.sql("""
                select count(*) filter(where state<>'PUBLISHED'),
                  coalesce(extract(epoch from clock_timestamp()-min(recorded_at) filter(where state<>'PUBLISHED')),0),
                  count(*) filter(where state='PUBLISHED'),coalesce(sum(greatest(attempts-1,0)),0),
                  count(*) filter(where failure_code is not null) from audit_outbox
                """).query((rs,row) -> new Metrics(rs.getLong(1),rs.getDouble(2),rs.getLong(3),rs.getLong(4),rs.getLong(5))).single();
    }
}
