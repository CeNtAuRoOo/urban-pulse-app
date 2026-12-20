package es.grupo18.urbanpulse.audit;

import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.Executors;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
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
import es.grupo18.urbanpulse.identity.dto.AdminUpdateUserRequest;
import es.grupo18.urbanpulse.identity.service.UserService;
import es.grupo18.urbanpulse.organization.service.MunicipalOrganization;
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
@TestPropertySource("classpath:application-test.properties")
@Testcontainers
@DirtiesContext
class AuditOutboxPostgresIT {
    @Container static final PostgreSQLContainer DB=PostgisDePruebas.nuevo();
    @DynamicPropertySource static void properties(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url",DB::getJdbcUrl);r.add("spring.datasource.username",DB::getUsername);r.add("spring.datasource.password",DB::getPassword);
    }
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean JdbcTemplate jdbc;
    @Autowired UserService users;
    @Autowired MunicipalOrganization organization;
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

    @Test void testContextCannotStartAnInheritedPublisher(
            @Autowired org.springframework.context.ApplicationContext context) {
        assertThat(context.getBeansOfType(OutboxPublisher.class)).isEmpty();
        assertThat(context.getEnvironment().getProperty("spring.rabbitmq.addresses")).isEqualTo("127.0.0.1:9");
        create();
        assertThat(jdbc.queryForList("select state from audit_outbox", String.class))
                .containsExactly("PENDING", "PENDING");
    }

    @Test void disabledTransportStillExposesARealBacklogAndKeepsHistory() {
        assertThat(store.metrics()).isEqualTo(new OutboxStore.Metrics(0, 0, 0));
        jdbc.update("""
                INSERT INTO audit_outbox (id, schema_version, payload, occurred_at, recorded_at, state, published_at)
                VALUES (uuidv7(),2,'{}',now(),now()-interval '1 day','PUBLISHED',now()),
                       (uuidv7(),2,'{}',now(),now()-interval '2 minutes','PENDING',null)
                """);
        var delivery = store.claim(Duration.ofSeconds(30)).orElseThrow();
        var sample = store.metrics();
        assertThat(sample.pending()).isOne();
        assertThat(sample.oldestSeconds()).isBetween(120d, 150d);
        assertThat(sample.failed()).isZero();
        assertThat(store.published(delivery)).isTrue();
        assertThat(store.metrics()).isEqualTo(new OutboxStore.Metrics(0, 0, 0));
        assertThat(count()).isEqualTo(2);
    }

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
        try {
            assertThatThrownBy(this::create)
                    .satisfies(es.grupo18.urbanpulse.support.PostgresAssertions.sqlFailure("23514", "injected_failure"));
        }
        finally { jdbc.execute("alter table audit_outbox drop constraint injected_failure"); }
        assertThat(count()).isZero();
        assertThat(jdbc.queryForObject("select count(*) from reports",Long.class)).isEqualTo(before);
        create();
        assertThat(count()).isEqualTo(2);
        assertThat(jdbc.queryForObject("select count(*) from reports",Long.class)).isEqualTo(before + 1);
    }
    @Test void noOpAndRejectedChangeDoNotRecordFalseEvents() {
        var report=create();
        var patch=new UpdateReportRequest();patch.setTitle(report.title());
        reports.patch(actor,0,report.reportId(),ReportETags.format(json,report),patch);
        assertThat(count()).isEqualTo(2);
        assertThatThrownBy(()->reports.patch(actor,0,report.reportId(),"stale",patch))
                .isInstanceOfSatisfying(es.grupo18.urbanpulse.shared.error.ApiException.class,
                        ex -> assertThat(ex.status().value()).isEqualTo(412));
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
            assertThat(store.retry(first, "NACK", Duration.ofSeconds(1))).isFalse();
            assertThat(store.retry(second,"UNCERTAIN",Duration.ofSeconds(1))).isTrue();
            assertThat(store.metrics().failed()).isOne();
            assertThat(store.metrics().pending()).isEqualTo(1);
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 51})
    void withdrawalsAndTeamClosuresUseBoundedBatchesInTheBusinessTransaction(int jobs) {
        UUID target = auth.register(new RegisterRequest("Técnico de prueba", UUID.randomUUID() + "@example.org",
                "password-123")).user().id();
        jdbc.update("update users set email_verified=true where id=?", target);
        jdbc.update("insert into user_roles values (?, 'ADMIN')", actor);
        String code = "D" + actor.toString().substring(24).toUpperCase(java.util.Locale.ROOT);
        UUID department = jdbc.queryForObject("insert into departments(name,code) values (?,?) returning id",
                UUID.class, code, code);
        UUID category = jdbc.queryForObject("insert into categories(name) values (?) returning id", UUID.class, code);
        UUID episode = jdbc.queryForObject("""
                insert into department_memberships(id,user_id,department_id,role_code,joined_at)
                values(uuidv7(),?,?,'TECHNICIAN',now()) returning id
                """, UUID.class, target, department);
        jdbc.update("""
                with parents as (
                    insert into incidents(id,category_id,assigned_department_id,latitude,longitude,status,priority,
                                         created_at,updated_at)
                    select uuidv7(),?,?,36.7,-4.4,'WORK_ASSIGNED','HIGH',now(),now() from generate_series(1,?)
                    returning id
                )
                insert into assignments(incident_id,department_id,department_membership_id,assigned_by,reason,assigned_at)
                select id,?,?,?,'Encargo de prueba',now() from parents
                """, category, department, jobs, department, episode, actor);
        int teams = jobs == 51 ? 101 : jobs;
        jdbc.update("""
                with added as (
                    insert into teams(department_id,name,code,active,created_at,updated_at)
                    select ?,'Equipo '||n,'TE'||n,true,now(),now() from generate_series(1,?) n returning id
                )
                insert into team_memberships(team_id,department_id,department_membership_id,joined_at,joined_by)
                select id,?,?,now(),? from added
                """, department, teams, department, episode, actor);
        Runnable deactivate = () -> users.updateUser(actor, 0, target, new AdminUpdateUserRequest(false));
        Runnable end = () -> organization.end(new MunicipalOrganization.Scope(actor, 0, department), episode);
        if (jobs == 51) {
            failSecondBlock(deactivate);
            assertThat(jdbc.queryForObject("select active from users where id=?", Boolean.class, target)).isTrue();
            assertThat(jdbc.queryForObject("""
                    select count(*) from assignments where department_membership_id=? and ended_at is null
                    """, Integer.class, episode)).isEqualTo(jobs);
        }
        checkBatches(deactivate, jobs * 2);
        assertThat(jdbc.queryForObject("""
                select count(*) from assignments where department_membership_id=? and outcome='WITHDRAWN'
                """, Integer.class, episode)).isEqualTo(jobs);
        jdbc.execute("truncate audit_outbox");
        if (teams == 101) {
            failSecondBlock(end);
            assertThat(jdbc.queryForObject("""
                    select count(*) from team_memberships where department_membership_id=? and left_at is null
                    """, Integer.class, episode)).isEqualTo(teams);
        }
        checkBatches(end, teams);
        assertThat(jdbc.queryForObject("""
                select count(*) from audit_outbox o join team_memberships m on m.id=(payload::jsonb->>'resourceId')::uuid
                where m.left_at=o.occurred_at and payload::jsonb->'details'->>'userId'=?
                  and payload::jsonb->'details'->>'teamId'=m.team_id::text
                  and payload::jsonb->'details'->>'technicianMembershipId'=? and m.department_id=?
                """, Integer.class, target.toString(), episode.toString(), department)).isEqualTo(teams);
    }

    private void failSecondBlock(Runnable command) {
        jdbc.execute("""
                create function fail_second_block() returns trigger language plpgsql as $$
                begin
                    if (select count(*) from audit_outbox) = 100 then
                        raise exception 'second block rejected' using errcode = '23514';
                    end if;
                    return new;
                end $$
                """);
        jdbc.execute("create trigger fail_batch before insert on audit_outbox for each row execute function fail_second_block()");
        try {
            assertThatThrownBy(command::run).hasStackTraceContaining("second block rejected");
            assertThat(count()).isZero();
        } finally {
            jdbc.execute("drop trigger fail_batch on audit_outbox");
            jdbc.execute("drop function fail_second_block()");
        }
    }

    private void checkBatches(Runnable command, int facts) {
        org.mockito.Mockito.clearInvocations(jdbc);
        long start = System.nanoTime();
        command.run();
        var calls = org.mockito.Mockito.mockingDetails(jdbc).getInvocations();
        var batches = calls.stream().filter(c -> c.getMethod().getName().equals("batchUpdate")
                && c.getMethod().getParameterCount() == 2 && c.getArgument(1) instanceof java.util.List<?>).toList();
        var idBlocks = calls.stream().filter(c -> c.getMethod().getName().equals("queryForList")
                && c.getArgument(0).toString().startsWith("select uuidv7() from generate_series")).count();
        System.out.printf("Outbox facts=%d uuidQueries=%d batchUpdates=%d elapsedMs=%.1f%n",
                facts, idBlocks, batches.size(), (System.nanoTime() - start) / 1e6);
        assertThat(idBlocks).isEqualTo((facts + 99) / 100);
        assertThat(batches).hasSize((facts + 99) / 100);
        assertThat(count()).isEqualTo(facts + 1);
        assertThat(jdbc.queryForObject("select count(distinct payload::jsonb->>'requestId') from audit_outbox",
                Integer.class)).isOne();
        assertThat(jdbc.queryForObject("select count(distinct occurred_at) from audit_outbox", Integer.class)).isOne();
        assertThat(jdbc.queryForObject("""
                select count(*) from audit_outbox
                where id=(payload::jsonb->>'id')::uuid and occurred_at=(payload::jsonb->>'occurredAt')::timestamptz
                """, Integer.class)).isEqualTo(facts + 1);
    }
}
