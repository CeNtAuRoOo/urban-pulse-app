package es.grupo18.urbanpulse.audit;

import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import es.grupo18.urbanpulse.audit.messaging.EventContract;
import es.grupo18.urbanpulse.audit.outbox.*;
import es.grupo18.urbanpulse.auth.dto.RegisterRequest;
import es.grupo18.urbanpulse.auth.service.AuthService;
import es.grupo18.urbanpulse.incidents.dto.CoordinatesDTO;
import es.grupo18.urbanpulse.reports.api.ReportETags;
import es.grupo18.urbanpulse.reports.dto.*;
import es.grupo18.urbanpulse.reports.service.ReportService;
import es.grupo18.urbanpulse.shared.mail.EmailSender;
import es.grupo18.urbanpulse.support.PostgisDePruebas;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.*;

/** Base real: comprueba el commit conjunto, errores en ambos sentidos y reservas con fencing. */
@SpringBootTest
@TestPropertySource("classpath:auth-test.properties")
@Testcontainers
class AuditOutboxPostgresIT {
    @Container static final PostgreSQLContainer DB=PostgisDePruebas.nuevo();
    @DynamicPropertySource static void properties(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url",DB::getJdbcUrl);r.add("spring.datasource.username",DB::getUsername);r.add("spring.datasource.password",DB::getPassword);
    }
    @Autowired JdbcTemplate jdbc;
    @Autowired ReportService reports;
    @Autowired AuthService auth;
    @Autowired EventContract contract;
    @Autowired PlatformTransactionManager transactions;
    @Autowired OutboxStore store;
    @Autowired AuditRecorder recorder;
    @Autowired JsonMapper json;
    @MockitoBean EmailSender mail;
    UUID actor;
    @BeforeEach void setup() {
        jdbc.execute("truncate audit_outbox");
        actor=auth.register(new RegisterRequest("Persona sintética",UUID.randomUUID()+"@example.org","password-123")).user().id();
        jdbc.update("update users set email_verified=true where id=?",actor);
    }
    ReportDTO create() { return reports.create(actor,0,new CreateReportRequest("Bache grande","Texto privado nunca transportado",new CoordinatesDTO(36.7,-4.4,null),null)); }
    long count() { return jdbc.queryForObject("select count(*) from audit_outbox",Long.class); }

    @Test void confirmedBusinessCreatesValidatedCorrelatedImmutablePayloads() {
        var report=create();
        var events=jdbc.queryForList("select payload from audit_outbox order by payload::jsonb->>'action'",String.class)
                .stream().map(s->contract.decode(s.getBytes(java.nio.charset.StandardCharsets.UTF_8))).toList();
        assertThat(events).hasSize(2);
        assertThat(events).extracting(e->e.action()).containsExactly("INCIDENT_CREATED","REPORT_CREATED");
        assertThat(events).allSatisfy(e->{assertThat(e.id().version()).isEqualTo(7);assertThat(e.actorUserId()).isEqualTo(actor);});
        assertThat(events.get(0).requestId()).isEqualTo(events.get(1).requestId());
        assertThat(events.get(1).reportId()).isEqualTo(report.reportId());
        assertThat(events.get(1).occurredAt()).isEqualTo(report.createdAt());
        assertThat(jdbc.queryForList("select payload from audit_outbox",String.class)).allSatisfy(s->assertThat(s).doesNotContain("Texto privado","password","example.org"));
        assertThatThrownBy(()->jdbc.update("update audit_outbox set payload='{}' where id=?",events.getFirst().id())).isInstanceOf(org.springframework.dao.DataAccessException.class);
    }
    @Test void businessRollbackAlsoRollsBackOutbox() {
        UUID[] id=new UUID[1];
        new TransactionTemplate(transactions).executeWithoutResult(tx->{id[0]=create().reportId();tx.setRollbackOnly();});
        assertThat(count()).isZero();
        assertThat(jdbc.queryForObject("select count(*) from reports where id=?",Long.class,id[0])).isZero();
    }
    @Test void failedOutboxRollsBackJpaBusiness() {
        long before=jdbc.queryForObject("select count(*) from reports",Long.class);
        jdbc.execute("alter table audit_outbox add constraint injected_failure check(false) not valid");
        try { assertThatThrownBy(this::create).isInstanceOf(RuntimeException.class); }
        finally { jdbc.execute("alter table audit_outbox drop constraint injected_failure"); }
        assertThat(count()).isZero();
        assertThat(jdbc.queryForObject("select count(*) from reports",Long.class)).isEqualTo(before);
    }
    @Test void noOpAndRejectedChangeDoNotRecordFalseEvents() {
        var report=create();
        var patch=new UpdateReportRequest();patch.setTitle(report.title());
        reports.patch(actor,0,report.reportId(),ReportETags.format(json,report),patch);
        assertThat(count()).isEqualTo(2);
        assertThatThrownBy(()->reports.patch(actor,0,report.reportId(),"stale",patch)).isInstanceOf(RuntimeException.class);
        assertThat(count()).isEqualTo(2);
    }
    @Test void registrationRequiresBusinessTransaction() {
        assertThatThrownBy(()->recorder.record("USER_ACTIVATED","USER",actor,actor,null,null,java.time.Instant.now(),java.util.Map.of()))
                .isInstanceOf(org.springframework.transaction.IllegalTransactionStateException.class);
    }
    @Test void concurrentPublishersClaimDifferentRowsAndExpiredLeaseIsFenced() throws Exception {
        create();
        try(var pool=Executors.newFixedThreadPool(2)) {
            var a=pool.submit(()->store.claim(Duration.ofSeconds(30)).orElseThrow());
            var b=pool.submit(()->store.claim(Duration.ofSeconds(30)).orElseThrow());
            var first=a.get();var second=b.get();assertThat(first.id()).isNotEqualTo(second.id());
            jdbc.update("update audit_outbox set lease_until=clock_timestamp()-interval '1 second' where id=?",first.id());
            var recovered=store.claim(Duration.ofSeconds(30)).orElseThrow();
            assertThat(recovered.id()).isEqualTo(first.id());assertThat(recovered.payload()).isEqualTo(first.payload());
            assertThat(store.published(first)).isFalse();assertThat(store.published(recovered)).isTrue();
            store.retry(second,"UNCERTAIN",Duration.ofSeconds(1));
            assertThat(store.metrics().pending()).isEqualTo(1);
        }
    }
}
