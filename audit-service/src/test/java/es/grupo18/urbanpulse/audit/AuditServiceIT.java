package es.grupo18.urbanpulse.audit;

import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.springframework.amqp.rabbit.listener.RabbitListenerEndpointRegistry;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.lifecycle.Startables;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.rabbitmq.RabbitMQContainer;

import com.rabbitmq.client.AMQP;
import com.rabbitmq.client.ConnectionFactory;
import com.zaxxer.hikari.HikariDataSource;

import es.grupo18.urbanpulse.audit.messaging.AuditMessage;
import es.grupo18.urbanpulse.audit.messaging.EventContract;
import es.grupo18.urbanpulse.audit.messaging.InvalidEventException;

import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Integración real con PostgreSQL 18, RabbitMQ y un doble HTTP; no depende del backend. */
@SpringBootTest(properties = { "audit.messaging.auto-startup=false", "audit.messaging.retry-delay-ms=100" })
@AutoConfigureMockMvc
class AuditServiceIT {
    static final PostgreSQLContainer AUDIT = new PostgreSQLContainer("postgres:18-alpine").withDatabaseName("audit");
    static final BackendFixture BACKEND = new BackendFixture();
    static final RabbitMQContainer RABBIT = new RabbitMQContainer("rabbitmq:4.2-management").withAdminUser("test_admin")
            .withAdminPassword("test_admin_password").withEnv("RABBITMQ_DEFAULT_VHOST", "urbanpulse");
    static final UUID OWNER = id(1), ADMIN = id(2), AUDITOR = id(3), OPERATOR = id(4), COORDINATOR = id(5),
            OTHER = id(6), TECHNICIAN = id(7);
    static final UUID DEPARTMENT = id(10), INCIDENT = id(20), REPORT = id(30);
    static final Instant SINCE = Instant.parse("2026-11-30T10:00:00Z");
    static DriverManagerDataSource auditAdmin;
    static {
        Startables.deepStart(AUDIT, RABBIT).join();
        auditAdmin = new DriverManagerDataSource(AUDIT.getJdbcUrl(), AUDIT.getUsername(), AUDIT.getPassword());
        new JdbcTemplate(auditAdmin).execute("CREATE ROLE audit_writer LOGIN PASSWORD 'test_writer' NOSUPERUSER");
        try {
            RABBIT.execInContainer("rabbitmqctl", "add_user", "consumer", "consumer_password");
            RABBIT.execInContainer("rabbitmqctl", "set_permissions", "-p", "urbanpulse", "consumer", "^$", "^$",
                    "^urbanpulse\\.audit\\.v[12]$");
            RABBIT.execInContainer("rabbitmqctl", "add_user", "producer", "producer_password");
            RABBIT.execInContainer("rabbitmqctl", "set_permissions", "-p", "urbanpulse", "producer", "^$",
                    "^urbanpulse\\.audit$", "^$");
            try (var connection = connection("test_admin", "test_admin_password");
                    var channel = connection.createChannel()) {
                channel.exchangeDeclare("urbanpulse.audit", "direct", true);
                channel.exchangeDeclare("urbanpulse.audit.dlx", "direct", true);
                channel.queueDeclare("urbanpulse.audit.v1", true, false, false, Map.of("x-queue-type", "quorum"));
                channel.queueDeclare("urbanpulse.audit.v2", true, false, false, Map.of("x-queue-type", "quorum"));
                channel.queueDeclare("urbanpulse.audit.dlq", true, false, false, Map.of("x-queue-type", "quorum"));
                channel.queueBind("urbanpulse.audit.v1", "urbanpulse.audit", "audit.v1");
                channel.queueBind("urbanpulse.audit.v2", "urbanpulse.audit", "audit.v2");
                channel.queueBind("urbanpulse.audit.dlq", "urbanpulse.audit.dlx", "audit.failed");
            }
            var policy = RABBIT.execInContainer("rabbitmqctl", "set_policy", "-p", "urbanpulse", "--apply-to",
                    "quorum_queues", "audit-dlx", "^urbanpulse\\.audit\\.v[12]$",
                    "{\"dead-letter-exchange\":\"urbanpulse.audit.dlx\",\"dead-letter-routing-key\":\"audit.failed\",\"dead-letter-strategy\":\"at-least-once\",\"overflow\":\"reject-publish\"}");
            if (policy.getExitCode() != 0)
                throw new IllegalStateException("Rabbit policy failed");
        } catch (Exception ex) {
            throw new ExceptionInInitializerError(ex);
        }
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry r) {
        r.add("AUDIT_DB_URL", AUDIT::getJdbcUrl);
        r.add("AUDIT_DB_USER", () -> "audit_writer");
        r.add("AUDIT_DB_PASSWORD", () -> "test_writer");
        r.add("AUDIT_MIGRATOR_USER", AUDIT::getUsername);
        r.add("AUDIT_MIGRATOR_PASSWORD", AUDIT::getPassword);
        r.add("BACKEND_BASE_URL", BACKEND::url);
        r.add("AUDIT_SERVICE_KEY", () -> BackendFixture.KEY);
        r.add("BACKEND_READ_TIMEOUT", () -> "200ms");
        r.add("RABBITMQ_HOST", RABBIT::getHost);
        r.add("RABBITMQ_PORT", RABBIT::getAmqpPort);
        r.add("RABBITMQ_CONSUMER_USER", () -> "consumer");
        r.add("RABBITMQ_CONSUMER_PASSWORD", () -> "consumer_password");
    }

    @Autowired
    MockMvc mvc;
    @Autowired
    JsonMapper mapper;
    @Autowired
    EventContract contract;
    @Autowired
    RabbitListenerEndpointRegistry registry;
    @Autowired
    @Qualifier("auditDataSource")
    HikariDataSource auditPool;
    @MockitoSpyBean
    es.grupo18.urbanpulse.audit.repository.EventRepository events;
    final JdbcTemplate database = new JdbcTemplate(auditAdmin);

    @BeforeEach
    void resetFixtures() throws Exception {
        registry.getListenerContainer("auditConsumer").stop();
        registry.getListenerContainer("auditConsumerV2").stop();
        reset(events);
        BACKEND.reset();
        database.execute("ALTER TABLE audit_events DISABLE TRIGGER USER");
        database.execute("TRUNCATE audit_events");
        database.execute("ALTER TABLE audit_events ENABLE TRIGGER USER");
        try (var connection = connection("test_admin", "test_admin_password");
                var channel = connection.createChannel()) {
            channel.queuePurge("urbanpulse.audit.v1");
            channel.queuePurge("urbanpulse.audit.v2");
            channel.queuePurge("urbanpulse.audit.dlq");
        }
    }

    @AfterEach
    void stopListener() {
        registry.getListenerContainer("auditConsumer").stop();
        registry.getListenerContainer("auditConsumerV2").stop();
    }

    @Test
    void storesJsonAndEquivalentDuplicatesButQuarantinesIntegrityConflict() {
        var e = event(100, "REPORT_CREATED", SINCE, Map.of("version", "0"));
        assertThat(events.insert(e)).isTrue();
        assertThat(events.insert(e)).isFalse();
        assertThat(events.find(e.id()).orElseThrow().content()).isEqualTo(e);
        assertThat(database.queryForObject("SELECT details->>'version' FROM audit_events", String.class))
                .isEqualTo("0");
        assertThatThrownBy(() -> events.insert(event(100, "REPORT_CREATED", SINCE, Map.of("version", "1"))))
                .isInstanceOf(InvalidEventException.class);
        assertThat(events.find(e.id()).orElseThrow().content().details()).containsEntry("version", "0");
        assertThatThrownBy(() -> new JdbcTemplate(auditPool).update("DELETE FROM audit_events"))
                .isInstanceOf(org.springframework.dao.DataAccessException.class);
        assertThatThrownBy(() -> database.update("UPDATE audit_events SET summary='overwrite'"))
                .isInstanceOf(org.springframework.dao.DataAccessException.class);
    }

    @Test
    void concurrentDeliveriesHaveOneWinner() throws Exception {
        var e = event(101, "REPORT_CREATED", SINCE, Map.of("version", "0"));
        var gate = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(8)) {
            var futures = new ArrayList<Future<Boolean>>();
            for (int i = 0; i < 8; i++)
                futures.add(pool.submit(() -> {
                    gate.await();
                    return events.insert(e);
                }));
            gate.countDown();
            int winners = 0;
            for (var future : futures)
                if (future.get(10, TimeUnit.SECONDS))
                    winners++;
            assertThat(winners).isEqualTo(1);
        }
    }

    @Test
    void filtersBeforePaginationAndAggregatesAllRows() throws Exception {
        events.insert(event(102, "REPORT_CREATED", SINCE, Map.of("version", "0")));
        events.insert(event(103, "REPORT_UPDATED", SINCE.plusSeconds(1), Map.of("version", "1")));
        mvc.perform(get("/api/v1/audit-events").header("Authorization", token(ADMIN)).param("pageSize", "1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.pagination.totalItems").value(2))
                .andExpect(jsonPath("$.pagination.totalPages").value(2))
                .andExpect(jsonPath("$.data[0].id").value(id(103).toString()));
        String filters = "?actorId=" + OWNER + "&resourceType=REPORT&resourceId=" + REPORT + "&reportId=" + REPORT
                + "&incidentId=" + INCIDENT + "&fromDate=2026-11-30T10:00:00Z&toDate=2026-11-30T10:00:01Z";
        mvc.perform(get("/api/v1/audit-statistics" + filters).header("Authorization", token(AUDITOR)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalEvents").value(2))
                .andExpect(jsonPath("$.byDay[0].count").value(2));
        mvc.perform(
                get("/api/v1/audit-events" + filters + "&action=REPORT_CREATED").header("Authorization", token(ADMIN)))
                .andExpect(jsonPath("$.pagination.totalItems").value(1));
        for (String filter : List.of("action=UNKNOWN", "resourceType=UNKNOWN", "resourceId=missing", "actorId=" + OTHER,
                "reportId=" + OTHER, "incidentId=" + OTHER, "fromDate=2026-12-01T00:00:00Z",
                "toDate=2026-11-01T00:00:00Z")) {
            mvc.perform(get("/api/v1/audit-events?" + filter).header("Authorization", token(ADMIN)))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.pagination.totalItems").value(0));
        }
    }

    @Test
    void detailsValidationAndReadOnlyApi() throws Exception {
        var e = event(104, "REPORT_CREATED", SINCE, Map.of("version", "0"));
        events.insert(e);
        mvc.perform(get("/api/v1/audit-events/" + e.id()).header("Authorization", token(AUDITOR)))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"));
        mvc.perform(get("/api/v1/audit-events/" + id(999)).header("Authorization", token(ADMIN)))
                .andExpect(status().isNotFound());
        for (String query : List.of("page=0", "pageSize=101", "pageSize=0", "page=2147483647&pageSize=100",
                "actorId=no", "actorId=1-1-1-1-1", "fromDate=no",
                "fromDate=2026-12-02T00:00:00Z&toDate=2026-12-01T00:00:00Z", "action=")) {
            mvc.perform(get("/api/v1/audit-events?" + query).header("Authorization", token(ADMIN)))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_QUERY"));
        }
        for (var request : List.of(post("/api/v1/audit-events"), put("/api/v1/audit-events/" + e.id()),
                patch("/api/v1/audit-events/" + e.id()), delete("/api/v1/audit-events/" + e.id())))
            mvc.perform(request.header("Authorization", token(ADMIN))).andExpect(status().isForbidden());
    }

    @Test
    void generalAccessUsesCurrentRolesNotJwtClaims() throws Exception {
        for (UUID user : List.of(OWNER, OPERATOR, COORDINATOR, OTHER, TECHNICIAN))
            mvc.perform(get("/api/v1/audit-events").header("Authorization", token(user)))
                    .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/audit-events")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/audit-events").header("Authorization", "Bearer invalid"))
                .andExpect(status().isUnauthorized());
        BACKEND.auditor = false;
        mvc.perform(get("/api/v1/audit-events").header("Authorization", token(AUDITOR)))
                .andExpect(status().isForbidden());
    }

    @Test
    void forwardsOriginalBearerAndTechnicalIdentityWithoutRedundantCalls() throws Exception {
        mvc.perform(get(history()).header("Authorization", token(OWNER))).andExpect(status().isOk());
        assertThat(BACKEND.lastAuthorization).isEqualTo(token(OWNER));
        assertThat(BACKEND.lastKey).isEqualTo(BackendFixture.KEY);
        assertThat(BACKEND.lastPath).endsWith("/history-context");
        assertThat(BACKEND.calls).hasValue(2);
    }

    @Test
    void rejectsInvalidIncompleteAndTimedOutResponsesWithoutCachedPermissions() throws Exception {
        mvc.perform(get("/api/v1/audit-events").header("Authorization", token(ADMIN))).andExpect(status().isOk());
        for (String mode : List.of("malformed", "timeout", "unavailable")) {
            BACKEND.mode = mode;
            mvc.perform(get("/api/v1/audit-events").header("Authorization", token(ADMIN)))
                    .andExpect(status().isServiceUnavailable());
        }
        BACKEND.mode = "unauthorized";
        mvc.perform(get("/api/v1/audit-events").header("Authorization", token(ADMIN)))
                .andExpect(status().isUnauthorized());
        BACKEND.mode = "unverified";
        mvc.perform(get("/api/v1/audit-events").header("Authorization", token(ADMIN))).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("EMAIL_NOT_VERIFIED"));
    }

    @Test
    void historyAccessIsContextualAndAuditorDoesNotGainFunctionalAccess() throws Exception {
        for (UUID user : List.of(OWNER, ADMIN, OPERATOR, COORDINATOR))
            mvc.perform(get(history()).header("Authorization", token(user))).andExpect(status().isOk());
        for (UUID user : List.of(AUDITOR, OTHER, TECHNICIAN))
            mvc.perform(get(history()).header("Authorization", token(user))).andExpect(status().isNotFound());
        for (String state : List.of("REPORTED", "AWAITING_INFORMATION", "REJECTED")) {
            BACKEND.status = state;
            mvc.perform(get(history()).header("Authorization", token(OWNER))).andExpect(status().isOk());
            mvc.perform(get(history()).header("Authorization", token(COORDINATOR))).andExpect(status().isNotFound());
        }
        mvc.perform(get("/api/v1/reports/" + id(999) + "/history").header("Authorization", token(OWNER)))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("REPORT_NOT_FOUND"));
    }

    @Test
    void historyFiltersAssociationRedactsDataAndDoesNotDuplicateCompositeFacts() throws Exception {
        events.insert(event(110, "REPORT_CREATED", SINCE.minusSeconds(30), Map.of("version", "0")));
        events.insert(event(111, "INCIDENT_PRIORITY_CHANGED", SINCE.minusSeconds(1),
                Map.of("decisionId", id(150).toString(), "priority", "LOW", "version", "1")));
        events.insert(event(112, "INCIDENT_PRIORITY_CHANGED", SINCE,
                Map.of("decisionId", id(151).toString(), "priority", "HIGH", "version", "2", "reason", "INTERNAL")));
        events.insert(event(113, "DEPARTMENT_REFERRED", SINCE,
                Map.of("toDepartmentId", DEPARTMENT.toString(), "reason", "INTERNAL")));
        events.insert(event(114, "INCIDENT_STATUS_CHANGED", SINCE, Map.of("fromStatus", "PENDING", "toStatus",
                "ASSIGNED_TO_DEPARTMENT", "causeEventId", id(113).toString())));
        events.insert(event(115, "REPORT_REVIEWED", SINCE.plusSeconds(1), Map.of("reviewId", id(152).toString(),
                "decision", "REJECT", "reason", "Motivo público", "version", "3", "status", "REJECTED")));
        var response = mvc.perform(get(history()).header("Authorization", token(OWNER))).andExpect(status().isOk())
                .andExpect(jsonPath("$.pagination.totalItems").value(4))
                .andExpect(jsonPath("$.data[0].actor.id").value(OWNER.toString()))
                .andExpect(jsonPath("$.data[1].eventType").value("PRIORITY_CHANGED"))
                .andExpect(jsonPath("$.data[1].actor").doesNotExist())
                .andExpect(jsonPath("$.data[1].details.reason").doesNotExist())
                .andExpect(jsonPath("$.data[2].details.departmentName").value("Vías públicas"))
                .andExpect(jsonPath("$.data[3].details.reason").value("Motivo público")).andReturn();
        assertThat(response.getResponse().getContentAsString()).doesNotContain("INTERNAL", "source", "actorUserId",
                "decisionId");
        mvc.perform(get(history()).header("Authorization", token(COORDINATOR)))
                .andExpect(jsonPath("$.data[0].actor").doesNotExist());
        BACKEND.status = "REPORTED";
        mvc.perform(get(history()).header("Authorization", token(OWNER)))
                .andExpect(jsonPath("$.pagination.totalItems").value(2));
    }

    @Test
    void reassociationPreservesDeletedOriginAndQueriesBothHistoricalReferences() throws Exception {
        UUID origin = id(21);
        events.insert(event(120, "REPORT_REASSOCIATED", SINCE,
                Map.of("originIncidentId", origin.toString(), "destinationIncidentId", INCIDENT.toString())));
        for (UUID incident : List.of(origin, INCIDENT))
            mvc.perform(get("/api/v1/audit-events?incidentId=" + incident).header("Authorization", token(ADMIN)))
                    .andExpect(jsonPath("$.pagination.totalItems").value(1))
                    .andExpect(jsonPath("$.data[0].details.originIncidentId").value(origin.toString()));
    }

    @Test
    void revocationDuringReadDiscardsResults() throws Exception {
        doAnswer(call -> {
            Object result = call.callRealMethod();
            BACKEND.admin = false;
            return result;
        }).when(events).list(any(), anyInt(), anyInt());
        mvc.perform(get("/api/v1/audit-events").header("Authorization", token(ADMIN)))
                .andExpect(status().isForbidden());
    }

    @Test
    void departmentRevocationDuringHistoryReturns404() throws Exception {
        doAnswer(call -> {
            Object result = call.callRealMethod();
            BACKEND.coordinator = false;
            return result;
        }).when(events).history(any(), any(), any(), anyInt(), anyInt());
        mvc.perform(get(history()).header("Authorization", token(COORDINATOR))).andExpect(status().isNotFound());
    }

    @Test
    void associationChangeRetriesAndNeverReturnsOldIncidentEvents() throws Exception {
        UUID next = id(22);
        events.insert(event(121, "INCIDENT_PRIORITY_CHANGED", SINCE,
                Map.of("decisionId", id(160).toString(), "priority", "HIGH", "version", "1")));
        AtomicInteger calls = new AtomicInteger();
        doAnswer(call -> {
            Object result = call.callRealMethod();
            if (calls.getAndIncrement() == 0) {
                BACKEND.incident = next;
                BACKEND.version++;
            }
            return result;
        }).when(events).history(any(), any(), any(), anyInt(), anyInt());
        mvc.perform(get(history()).header("Authorization", token(OWNER))).andExpect(status().isOk())
                .andExpect(jsonPath("$.pagination.totalItems").value(0));
        assertThat(calls).hasValue(2);
    }

    @Test
    void repeatedContextChangesFailSafely() throws Exception {
        doAnswer(call -> {
            Object result = call.callRealMethod();
            BACKEND.version++;
            return result;
        }).when(events).history(any(), any(), any(), anyInt(), anyInt());
        mvc.perform(get(history()).header("Authorization", token(OWNER))).andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("AUTHORIZATION_CHANGED"));
    }

    @Test
    void projectionCapabilityChangeDiscardsPreviouslyIdentifiedActor() throws Exception {
        events.insert(event(122, "REPORT_CREATED", SINCE, Map.of("version", "0")));
        doAnswer(call -> {
            Object result = call.callRealMethod();
            BACKEND.identifyReporter = false;
            return result;
        }).when(events).history(any(), any(), any(), anyInt(), anyInt());
        mvc.perform(get(history()).header("Authorization", token(OWNER))).andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].actor").doesNotExist());
        assertThat(BACKEND.calls).hasValue(3);
    }

    @Test
    void validationStateChangeRemovesIncidentEventsBeforeReturning() throws Exception {
        events.insert(event(123, "INCIDENT_PRIORITY_CHANGED", SINCE,
                Map.of("decisionId", id(163).toString(), "priority", "HIGH", "version", "1")));
        doAnswer(call -> {
            Object result = call.callRealMethod();
            BACKEND.status = "REPORTED";
            return result;
        }).when(events).history(any(), any(), any(), anyInt(), anyInt());
        mvc.perform(get(history()).header("Authorization", token(OWNER))).andExpect(status().isOk())
                .andExpect(jsonPath("$.pagination.totalItems").value(0));
        assertThat(BACKEND.calls).hasValue(3);
    }

    @Autowired
    org.springframework.context.ApplicationContext context;

    @Test
    void onlyOneDatasourceAndWriterCannotReadMigrationOrFutureTables() throws Exception {
        assertThat(context.getBeansOfType(javax.sql.DataSource.class)).hasSize(1);
        assertThat(context.getBeansOfType(org.springframework.security.core.userdetails.UserDetailsService.class))
                .isEmpty();
        assertThat(context.getEnvironment().getProperty("JWT_SECRET")).isNull();
        database.execute("CREATE TABLE IF NOT EXISTS future_private(id int)");
        try (var connection = auditPool.getConnection(); var s = connection.createStatement()) {
            assertThatThrownBy(() -> s.executeQuery("SELECT * FROM flyway_schema_history"))
                    .isInstanceOf(SQLException.class);
            assertThatThrownBy(() -> s.executeQuery("SELECT * FROM future_private")).isInstanceOf(SQLException.class);
            assertThatThrownBy(() -> s.execute("CREATE TABLE forbidden(id int)")).isInstanceOf(SQLException.class);
        }
    }

    @Test
    void ingestionRequiresBothConsumersAndRecoversIndependentlyOfLiveness() throws Exception {
        var v1 = registry.getListenerContainer("auditConsumer");
        var v2 = registry.getListenerContainer("auditConsumerV2");
        v1.start();
        v2.start();
        for (var listener : java.util.List.of(v1, v2)) {
            awaitIngestion();
            listener.stop();
            mvc.perform(get("/actuator/health/ingestion")).andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.status").value("DOWN"));
            mvc.perform(get("/actuator/health/liveness")).andExpect(status().isOk());
            listener.start();
        }
        awaitIngestion();
    }

    private void awaitIngestion() {
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() ->
                mvc.perform(get("/actuator/health/ingestion")).andExpect(status().isOk())
                        .andExpect(jsonPath("$.status").value("UP")));
    }

    @Test
    void backendUnavailableRejectsQueriesButConsumptionContinues() throws Exception {
        BACKEND.mode = "unavailable";
        mvc.perform(get("/api/v1/audit-events").header("Authorization", token(ADMIN)))
                .andExpect(status().isServiceUnavailable());
        registry.getListenerContainer("auditConsumer").start();
        registry.getListenerContainer("auditConsumerV2").start();
        awaitIngestion();
        publish(event(130, "REPORT_CREATED", SINCE, Map.of("version", "0")));
        await().atMost(Duration.ofSeconds(15)).until(() -> events.find(id(130)).isPresent());
        mvc.perform(get("/actuator/health/liveness")).andExpect(status().isOk());
        mvc.perform(get("/actuator/health/queries")).andExpect(status().isServiceUnavailable());
        mvc.perform(get("/actuator/health/ingestion")).andExpect(status().isOk());
    }

    @Test
    void tokenRevocationDuringReadDiscardsResults() throws Exception {
        doAnswer(call -> {
            Object result = call.callRealMethod();
            BACKEND.mode = "unauthorized";
            return result;
        }).when(events).history(any(), any(), any(), anyInt(), anyInt());
        mvc.perform(get(history()).header("Authorization", token(OWNER))).andExpect(status().isUnauthorized());
    }

    @Test
    void realBrokerIsolatesInvalidVersionConflictsAndReplaysPendingMessages() throws Exception {
        publish(event(140, "REPORT_CREATED", SINCE.plusSeconds(1), Map.of("version", "0")));
        publish(event(141, "REPORT_CREATED", SINCE, Map.of("version", "0")));
        assertThat(events.find(id(140))).isEmpty();
        registry.getListenerContainer("auditConsumer").start();
        await().atMost(Duration.ofSeconds(15))
                .until(() -> events.find(id(140)).isPresent() && events.find(id(141)).isPresent());
        publish(event(140, "REPORT_CREATED", SINCE.plusSeconds(1), Map.of("version", "0")));
        publish(event(140, "REPORT_CREATED", SINCE.plusSeconds(1), Map.of("version", "9")));
        publishBytes("{}".getBytes(StandardCharsets.UTF_8));
        publishBytes(EventContractTest.VALID.replace("\"schemaVersion\":1", "\"schemaVersion\":2")
                .getBytes(StandardCharsets.UTF_8));
        await().atMost(Duration.ofSeconds(15)).until(() -> queueCount("urbanpulse.audit.dlq") == 3);
        assertThat(database.queryForObject("SELECT count(*) FROM audit_events", Integer.class)).isEqualTo(2);
        mvc.perform(get(history()).header("Authorization", token(OWNER)))
                .andExpect(jsonPath("$.data[0].id").value(id(141).toString()));
    }

    @Test
    void temporaryDatabaseFailureRecoversAndExhaustionIsReplayable() throws Exception {
        AtomicInteger attempts = new AtomicInteger();
        doAnswer(call -> {
            if (attempts.getAndIncrement() < 2)
                throw new org.springframework.dao.DataAccessResourceFailureException("temporary");
            return call.callRealMethod();
        }).when(events).insert(any());
        registry.getListenerContainer("auditConsumer").start();
        publish(event(142, "REPORT_CREATED", SINCE, Map.of("version", "0")));
        await().atMost(Duration.ofSeconds(15)).until(() -> events.find(id(142)).isPresent());
        assertThat(attempts.get()).isEqualTo(3);
        reset(events);
        BACKEND.reset();
        database.execute("ALTER ROLE audit_writer NOLOGIN");
        auditPool.getHikariPoolMXBean().softEvictConnections();
        try {
            publish(event(143, "REPORT_CREATED", SINCE, Map.of("version", "0")));
            await().atMost(Duration.ofSeconds(30)).until(() -> queueCount("urbanpulse.audit.dlq") == 1);
        } finally {
            database.execute("ALTER ROLE audit_writer LOGIN");
            auditPool.getHikariPoolMXBean().softEvictConnections();
        }
        try (var c = connection("test_admin", "test_admin_password"); var channel = c.createChannel()) {
            var isolated = channel.basicGet("urbanpulse.audit.dlq", false);
            assertThat(isolated).isNotNull();
            publishBytes(isolated.getBody());
            channel.basicAck(isolated.getEnvelope().getDeliveryTag(), false);
        }
        await().atMost(Duration.ofSeconds(15)).until(() -> events.find(id(143)).isPresent());
    }

    @Test
    void acknowledgementWaitsForCommitAndLostAckRedeliveryIsIdempotent() throws Exception {
        database.execute(
                "CREATE FUNCTION test_wait_commit() RETURNS trigger LANGUAGE plpgsql AS 'BEGIN PERFORM pg_advisory_xact_lock(1984); RETURN NEW; END'");
        database.execute(
                "CREATE CONSTRAINT TRIGGER test_wait AFTER INSERT ON audit_events DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION test_wait_commit()");
        try (var lock = auditAdmin.getConnection(); var statement = lock.createStatement()) {
            statement.execute("SELECT pg_advisory_lock(1984)");
            registry.getListenerContainer("auditConsumer").start();
            publish(event(144, "REPORT_CREATED", SINCE, Map.of("version", "0")));
            await().atMost(Duration.ofSeconds(15)).until(() -> database.queryForObject(
                    "SELECT count(*) FROM pg_stat_activity WHERE usename='audit_writer' AND wait_event='advisory'",
                    Integer.class) > 0);
            assertThat(database.queryForObject("SELECT count(*) FROM audit_events", Integer.class)).isZero();
            await().atMost(Duration.ofSeconds(15)).pollInterval(Duration.ofSeconds(1)).untilAsserted(() -> {
                var queues = RABBIT.execInContainer("rabbitmqctl", "list_queues", "-p", "urbanpulse", "name",
                        "messages_unacknowledged", "--formatter=json");

                assertThat(queues.getExitCode()).isZero();

                boolean unacknowledged = false;

                for (var queue : mapper.readTree(queues.getStdout())) {
                    if ("urbanpulse.audit.v1".equals(queue.path("name").asString())) {
                        unacknowledged = queue.path("messages_unacknowledged").asInt() == 1;
                    }
                }

                assertThat(unacknowledged).isTrue();

                assertThat(database.queryForObject("SELECT count(*) FROM audit_events", Integer.class)).isZero();
            });
            statement.execute("SELECT pg_advisory_unlock(1984)");
            await().atMost(Duration.ofSeconds(15)).until(() -> events.find(id(144)).isPresent());
        } finally {
            database.execute("DROP TRIGGER test_wait ON audit_events");
            database.execute("DROP FUNCTION test_wait_commit()");
        }
        // Simulación de pérdida de ACK: vuelve a entregarse exactamente el evento ya confirmado en SQL.
        publish(event(144, "REPORT_CREATED", SINCE, Map.of("version", "0")));
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> verify(events, times(2)).insert(any()));
        assertThat(database.queryForObject("SELECT count(*) FROM audit_events", Integer.class)).isEqualTo(1);
    }

    @Test
    void brokerRestartPreservesPersistentPendingMessages() throws Exception {
        publish(event(145, "REPORT_CREATED", SINCE, Map.of("version", "0")));
        assertThat(RABBIT.execInContainer("rabbitmqctl", "stop_app").getExitCode()).isZero();
        assertThat(RABBIT.execInContainer("rabbitmqctl", "start_app").getExitCode()).isZero();
        registry.getListenerContainer("auditConsumer").start();
        await().atMost(Duration.ofSeconds(30)).until(() -> events.find(id(145)).isPresent());
    }

    @Test
    void corsOnlyAllowsConfiguredOrigin() throws Exception {
        mvc.perform(options("/api/v1/audit-events").header("Origin", "http://localhost:8888")
                .header("Access-Control-Request-Method", "GET")
                .header("Access-Control-Request-Headers", "Authorization")).andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", "http://localhost:8888"));
        mvc.perform(options("/api/v1/audit-events").header("Origin", "https://untrusted.invalid")
                .header("Access-Control-Request-Method", "GET")).andExpect(status().isForbidden());
    }

    @Test
    void technicalRabbitAccountsHaveEffectiveLeastPrivileges() throws Exception {
        try (var c = connection("producer", "producer_password")) {
            var channel = c.createChannel();
            assertThatThrownBy(() -> channel.basicGet("urbanpulse.audit.v1", true))
                    .isInstanceOf(java.io.IOException.class);
        }
        try (var c = connection("consumer", "consumer_password")) {
            var channel = c.createChannel();
            assertThatThrownBy(() -> channel.queueDeclare("unauthorized", true, false, false, null))
                    .isInstanceOf(java.io.IOException.class);
        }
    }

    @Test
    void workHistoryV2OrdersBeforePagingAndSkipsInitialReferralTransition() throws Exception {
        var states = java.util.List.of("PENDING", "ASSIGNED_TO_DEPARTMENT", "WORK_ASSIGNED", "IN_PROGRESS",
                "ASSIGNED_TO_DEPARTMENT", "WORK_ASSIGNED", "IN_PROGRESS", "RESOLVED", "ASSIGNED_TO_DEPARTMENT",
                "WORK_ASSIGNED", "IN_PROGRESS", "RESOLVED", "CLOSED");
        for (int i = states.size() - 1; i > 0; i--) {
            var change = new AuditMessage(id(200+i), 2, "urbanpulse-backend", "INCIDENT_STATUS_CHANGED", "INCIDENT",
                    INCIDENT.toString(), OPERATOR, null, INCIDENT, SINCE.plusSeconds(i-2), id(300+i).toString(), null,
                    Map.of("fromStatus", states.get(i-1), "toStatus", states.get(i), "changeId", id(400+i).toString()));
            publish(change);
            if (i == 8) publish(change);
        }
        registry.getListenerContainer("auditConsumerV2").start();
        await().atMost(Duration.ofSeconds(15)).until(() -> events.find(id(201)).isPresent());
        var response = mvc.perform(get(history()).header("Authorization", token(OWNER)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.pagination.totalItems").value(11))
                .andExpect(jsonPath("$.data[0].eventType").value("WORK_ASSIGNED"))
                .andExpect(jsonPath("$.data[1].eventType").value("IN_PROGRESS"))
                .andExpect(jsonPath("$.data[2].eventType").value("ASSIGNED_TO_DEPARTMENT"))
                .andExpect(jsonPath("$.data[5].eventType").value("RESOLVED"))
                .andExpect(jsonPath("$.data[6].eventType").value("REOPENED"))
                .andExpect(jsonPath("$.data[10].eventType").value("CLOSED")).andReturn();
        assertThat(response.getResponse().getContentAsString()).doesNotContain("changeId", OPERATOR.toString());
        assertThat(database.queryForObject("SELECT count(*) FROM audit_events", Integer.class)).isEqualTo(12);
    }

    @Test
    void acceptsExistingV2CatalogAndOnlyKnownPositiveChangeFlags() {
        var details = new java.util.HashMap<>(Map.of("active", "true", "previousActive", "true"));
        var event = new AuditMessage(id(715), 2, "urbanpulse-backend", "CATEGORY_UPDATED", "CATEGORY",
                id(716).toString(), ADMIN, null, null, SINCE, id(717).toString(), null, details);
        contract.validate(event);
        for (String invalid : java.util.List.of("false", "nombre interno")) {
            var rejected = mapper.valueToTree(event);
            ((tools.jackson.databind.node.ObjectNode)rejected.get("details")).put("nameChanged", invalid);
            assertThatThrownBy(() -> contract.decode(mapper.writeValueAsBytes(rejected)))
                    .isInstanceOf(es.grupo18.urbanpulse.audit.messaging.InvalidEventException.class);
        }
        var changed = mapper.valueToTree(event);
        var flags = (tools.jackson.databind.node.ObjectNode)changed.get("details");
        flags.put("descriptionChanged", "true");
        contract.decode(mapper.writeValueAsBytes(changed));
        flags.put("codeChanged", "true");
        assertThatThrownBy(() -> contract.decode(mapper.writeValueAsBytes(changed)))
                .isInstanceOf(es.grupo18.urbanpulse.audit.messaging.InvalidEventException.class);
    }

    /** Referencia capturada antes del corte con ProcessingPostgresIT y PostgreSQL real. */
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"corrections","information","rejection","transfer","reassociation","work"})
    void matchesLegacyHistoryFromRealOperations(String name) throws Exception {
        try (var input = getClass().getResourceAsStream("/history/" + name + ".json")) {
            var fixture = mapper.readTree(input);
            var context = mapper.treeToValue(fixture.get("context"),
                    es.grupo18.urbanpulse.audit.security.AuthorizedContext.class);
            var h = context.history();
            context.validate(h.reportId());
            for (var message : fixture.get("messages")) {
                events.insert(contract.decode(mapper.writeValueAsBytes(message)));
            }
            var expected = fixture.get("expected").get("data");
            var projection = new es.grupo18.urbanpulse.audit.service.HistoryProjection();
            var actual = new java.util.ArrayList<tools.jackson.databind.JsonNode>();
            for (int page = 1; page <= (expected.size()+1)/2; page++) {
                var result = events.history(h.reportId(), h.includeIncidentEvents() ? h.incidentId() : null,
                        h.associatedAt(), page, 2);
                assertThat(result.pagination().totalItems()).isEqualTo(expected.size());
                assertThat(result.pagination().totalPages()).isEqualTo((expected.size()+1)/2);
                assertThat(result.pagination().page()).isEqualTo(page);
                for (var event : result.data()) {
                    var item = mapper.valueToTree(projection.project(event, context));
                    ((tools.jackson.databind.node.ObjectNode)item).remove("id");
                    actual.add(item);
                }
            }
            assertThat(actual).hasSize(expected.size());
            for (int i = 0; i < actual.size(); i++) {
                var legacy = (tools.jackson.databind.node.ObjectNode)expected.get(i);
                legacy.remove("id");
                assertThat(actual.get(i)).as("%s: posición %s", name, i).isEqualTo(legacy);
            }
        }
    }

    private AuditMessage event(int id, String action, Instant at, Map<String, String> details) {
        String resource = EventContract.RULES.get(action).resource();
        var message = new AuditMessage(id(id), 1, "urbanpulse-backend", action, resource,
                (resource.equals("INCIDENT") ? INCIDENT : REPORT).toString(),
                action.equals("REPORT_CREATED") || action.equals("REPORT_UPDATED") ? OWNER : OPERATOR,
                resource.equals("REPORT") ? REPORT : null, INCIDENT, at, null, "INTERNAL", details);
        contract.validate(message);
        return message;
    }

    private void publish(AuditMessage message) throws Exception {
        publishBytes(mapper.writeValueAsBytes(message), message.schemaVersion());
    }

    private void publishBytes(byte[] body) throws Exception {
        publishBytes(body, 1);
    }

    private void publishBytes(byte[] body, int version) throws Exception {
        try (var c = connection("producer", "producer_password"); var channel = c.createChannel()) {
            channel.confirmSelect();
            channel.basicPublish("urbanpulse.audit", "audit.v" + version, true,
                    new AMQP.BasicProperties.Builder().contentType("application/json").deliveryMode(2).build(), body);
            channel.waitForConfirmsOrDie(5000);
        }
    }

    private long queueCount(String queue) throws Exception {
        try (var c = connection("test_admin", "test_admin_password"); var channel = c.createChannel()) {
            return channel.queueDeclarePassive(queue).getMessageCount();
        }
    }

    private static com.rabbitmq.client.Connection connection(String user, String password) throws Exception {
        var factory = new ConnectionFactory();
        factory.setHost(RABBIT.getHost());
        factory.setPort(RABBIT.getAmqpPort());
        factory.setUsername(user);
        factory.setPassword(password);
        factory.setVirtualHost("urbanpulse");
        factory.setAutomaticRecoveryEnabled(false);
        return factory.newConnection();
    }

    private String history() {
        return "/api/v1/reports/" + REPORT + "/history";
    }

    private String token(UUID user) {
        return "Bearer fixture-" + Integer.parseInt(user.toString().substring(24));
    }

    private static UUID id(int value) {
        return UUID.fromString("019b0000-0000-7000-8000-" + String.format("%012d", value));
    }
}
