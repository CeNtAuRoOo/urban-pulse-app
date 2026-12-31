package es.grupo18.urbanpulse.audit;

import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.springframework.amqp.rabbit.listener.RabbitListenerEndpointRegistry;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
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
import org.junit.jupiter.api.extension.ExtendWith;
import org.testcontainers.lifecycle.Startables;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.rabbitmq.RabbitMQContainer;

import com.rabbitmq.client.AMQP;
import com.rabbitmq.client.ConnectionFactory;
import com.zaxxer.hikari.HikariDataSource;

import es.grupo18.urbanpulse.audit.messaging.AuditMessage;
import es.grupo18.urbanpulse.audit.messaging.EventContract;
import es.grupo18.urbanpulse.audit.messaging.InvalidEventException;
import es.grupo18.urbanpulse.shared.pagination.CursorCodec;

import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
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
@ExtendWith({AuditServiceIT.Resources.class, OutputCaptureExtension.class})
@org.springframework.test.annotation.DirtiesContext
@SpringBootTest
@org.springframework.test.context.TestPropertySource("classpath:application-test.properties")
@AutoConfigureMockMvc
class AuditServiceIT {
    static final PostgreSQLContainer AUDIT = new PostgreSQLContainer("postgres:18-alpine");
    static final RabbitMQContainer RABBIT = new RabbitMQContainer("rabbitmq:4.2-management");

    static {
        AUDIT.withDatabaseName("audit");

        RABBIT.withAdminUser("test_admin");
        RABBIT.withAdminPassword("test_admin_password");
        RABBIT.withEnv("RABBITMQ_DEFAULT_VHOST", "urbanpulse");
    }

    static BackendFixture BACKEND;
    static final UUID OWNER = id(1), ADMIN = id(2), AUDITOR = id(3), OPERATOR = id(4), COORDINATOR = id(5),
            OTHER = id(6), TECHNICIAN = id(7);
    static final UUID DEPARTMENT = id(10), INCIDENT = id(20), REPORT = id(30);
    static final Instant SINCE = Instant.parse("2026-11-30T10:00:00Z");
    static DriverManagerDataSource auditAdmin;

    // La extensión exterior libera los dobles una vez cerrado el contexto de Spring.
    static class Resources implements org.junit.jupiter.api.extension.BeforeAllCallback,
            org.junit.jupiter.api.extension.AfterAllCallback {
        @Override
        public void beforeAll(org.junit.jupiter.api.extension.ExtensionContext ignored) throws Exception {
            Startables.deepStart(AUDIT, RABBIT).join();
            auditAdmin = new DriverManagerDataSource(AUDIT.getJdbcUrl(), AUDIT.getUsername(), AUDIT.getPassword());
            new JdbcTemplate(auditAdmin).execute("CREATE ROLE audit_writer LOGIN PASSWORD 'test_writer' NOSUPERUSER");
            BACKEND = new BackendFixture();
            broker("add_user", "consumer", "consumer_password");
            broker("set_permissions", "-p", "urbanpulse", "consumer", "^$", "^$", "^urbanpulse\\.audit\\.v[12]$");
            broker("add_user", "producer", "producer_password");
            broker("set_permissions", "-p", "urbanpulse", "producer", "^$", "^urbanpulse\\.audit$", "^$");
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
            broker("set_policy", "-p", "urbanpulse", "--apply-to", "quorum_queues", "audit-dlx",
                    "^urbanpulse\\.audit\\.v[12]$",
                    "{\"dead-letter-exchange\":\"urbanpulse.audit.dlx\",\"dead-letter-routing-key\":\"audit.failed\","
                            + "\"dead-letter-strategy\":\"at-least-once\",\"overflow\":\"reject-publish\",\"delivery-limit\":20}");
            broker("set_policy", "-p", "urbanpulse", "--apply-to", "quorum_queues", "audit-quarantine",
                    "^urbanpulse\\.audit\\.dlq$", "{\"delivery-limit\":-1}");
        }

        private void broker(String... args) throws Exception {
            var command = new ArrayList<>(List.of("rabbitmqctl"));
            command.addAll(List.of(args));
            assertThat(RABBIT.execInContainer(command.toArray(String[]::new)).getExitCode()).isZero();
        }

        @Override
        public void afterAll(org.junit.jupiter.api.extension.ExtensionContext ignored) throws Exception {
            try (AUDIT; RABBIT; var _ = BACKEND) {
                // Se cierran también cuando falla la preparación.
            }
            if (BACKEND != null) {
                try (var port = new java.net.ServerSocket()) {
                    port.setReuseAddress(true);
                    port.bind(BACKEND.server.getAddress());
                }
            }
        }
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry r) {
        r.add("AUDIT_DB_URL", AUDIT::getJdbcUrl);
        r.add("AUDIT_MIGRATOR_USER", AUDIT::getUsername);
        r.add("AUDIT_MIGRATOR_PASSWORD", AUDIT::getPassword);
        r.add("BACKEND_BASE_URL", BACKEND::url);
        r.add("URBANPULSE_METRICS_TOKEN", () -> "0ab3".repeat(16));
        r.add("AUDIT_SERVICE_KEY", () -> BackendFixture.KEY);
        r.add("RABBITMQ_HOST", RABBIT::getHost);
        r.add("spring.rabbitmq.port", RABBIT::getAmqpPort);
    }

    @Autowired
    MockMvc mvc;
    @Autowired
    CursorCodec cursors;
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
    void scrapingIsIndependentOfBusinessIdentity() throws Exception {
        String path = "/actuator/prometheus";
        String scrape = "Scrape " + "0ab3".repeat(16);
        String bearer = token(ADMIN);
        mvc.perform(get(path)).andExpect(status().isForbidden());
        mvc.perform(get(path).header("Authorization", bearer)).andExpect(status().isForbidden());
        mvc.perform(get(path).header("Authorization", scrape, scrape)).andExpect(status().isForbidden());
        mvc.perform(get(path).header("Authorization", "Scrape invalid")).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/audit-events").header("Authorization", scrape)).andExpect(status().isUnauthorized());
        mvc.perform(get("/actuator/env").header("Authorization", scrape)).andExpect(status().is4xxClientError());
        mvc.perform(get("/actuator").header("Authorization", bearer)).andExpect(status().is4xxClientError());
        var response = mvc.perform(get(path).header("Authorization", scrape))
                .andExpect(status().isOk()).andReturn().getResponse();
        assertThat(response.getContentType()).startsWith("text/plain");
        assertThat(response.getContentAsString()).contains("jvm_memory_used_bytes", "hikaricp_connections")
                .contains("urbanpulse_audit_quarantined_total", "urbanpulse_audit_retries_total",
                        "urbanpulse_audit_context_changes_total", "urbanpulse_operation_seconds_bucket")
                .doesNotContain("http_server_requests_active", scrape.substring(7), bearer.substring(7));
    }

    @Test
    void upgradeFromV3PreservesFactsAndRejectsUuidsOutsideRfcV7() {
        database.execute("CREATE DATABASE audit_upgrade");
        var url = AUDIT.getJdbcUrl().replace("/audit?", "/audit_upgrade?");
        if (url.endsWith("/audit"))
            url += "_upgrade";
        assertThat(url).contains("/audit_upgrade");
        var source = new DriverManagerDataSource(url, AUDIT.getUsername(), AUDIT.getPassword());
        org.flywaydb.core.Flyway.configure().dataSource(source).target("3").load().migrate();
        var db = new JdbcTemplate(source);
        String insert = """
                INSERT INTO audit_events(id, schema_version, source, action, resource_type, resource_id, occurred_at, details)
                VALUES (?, 1, 'urbanpulse-backend', 'USER_ACTIVATED', 'USER', '019b0000-0000-7000-8000-000000000001', now(), '{}')
                """;
        db.update(insert, id(175));
        var before = db.queryForMap("SELECT * FROM audit_events");
        var current = org.flywaydb.core.Flyway.configure().dataSource(source).load();
        current.migrate();
        current.validate();
        assertThat(db.queryForMap("SELECT * FROM audit_events")).isEqualTo(before);
        for (UUID invalid : List.of(new UUID(0, 0), new UUID(0x7000, 9), UUID.randomUUID())) {
            assertThatThrownBy(() -> db.update(insert, invalid))
                    .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class)
                    .hasMessageContaining("audit_events_uuidv7");
        }
        db.update(insert, id(176));
        assertThatThrownBy(() -> db.update("DELETE FROM audit_events")).rootCause()
                .isInstanceOfSatisfying(SQLException.class, ex -> assertThat(ex.getSQLState()).isEqualTo("42501"))
                .hasMessageContaining("audit_events is append-only");
        assertThat(current.migrate().migrationsExecuted).isZero();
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
    void auditCursorsTraverseTiesInBothDirectionsAndRejectDifferentScope() throws Exception {
        String list = "/api/v1/audit-events";
        for (int n : List.of(204, 203, 202, 201, 205))
            events.insert(event(n, "REPORT_UPDATED", SINCE, Map.of("version", String.valueOf(n))));
        String first = cursorPage(list, ADMIN, null, 205, 204);
        String second = cursorPage(list, ADMIN, first, 203, 202);
        assertThat(cursorPage(list, ADMIN, second, 201)).isNull();
        String oldest = cursorPage(history(), OWNER, null, 201, 202);
        String more = cursorPage(history(), OWNER, oldest, 203, 204);
        assertThat(cursorPage(history(), OWNER, more, 205)).isNull();

        for (var call : List.of(
                get(list).param("pageSize", "2").param("cursor", first).param("action", "REPORT_UPDATED"),
                get(list).param("pageSize", "2").param("cursor", oldest), get(list).param("cursor", first),
                get(list).param("pageSize", "2").param("cursor", first + "x"), get(list).param("page", "1"))) {
            mvc.perform(call.header("Authorization", token(ADMIN))).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("INVALID_QUERY"));
        }
        mvc.perform(get(list).param("pageSize", "2").param("cursor", first).header("Authorization", token(AUDITOR)))
                .andExpect(status().isBadRequest());
        BACKEND.admin = false;
        mvc.perform(get(list).param("pageSize", "2").param("cursor", first).header("Authorization", token(ADMIN)))
                .andExpect(status().isForbidden());

        BACKEND.incident = id(23);
        mvc.perform(get(history()).param("pageSize", "2").param("cursor", oldest).header("Authorization", token(OWNER)))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_QUERY"));
        BACKEND.coordinator = false;
        mvc.perform(get(history()).param("pageSize", "2").param("cursor", oldest).header("Authorization",
                token(COORDINATOR))).andExpect(status().isNotFound());
    }

    @Test
    void lateEventsBehindTheAnchorRequireRefreshFromBeginning() throws Exception {
        for (int n : List.of(211, 212, 213))
            events.insert(event(n, "REPORT_UPDATED", SINCE.plusSeconds(n), Map.of("version", String.valueOf(n))));
        String start = cursorPage(history(), OWNER, null, 211, 212);
        events.insert(event(210, "REPORT_CREATED", SINCE, Map.of("version", "0")));
        events.insert(event(214, "REPORT_UPDATED", SINCE.plusSeconds(214), Map.of("version", "214")));
        assertThat(cursorPage(history(), OWNER, start, 213, 214)).isNull();
        assertThat(cursorPage(history(), OWNER, null, 210, 211)).isNotNull();
    }

    private String cursorPage(String route, UUID user, String cursor, int... ids) throws Exception {
        var request = get(route).param("pageSize", "2").header("Authorization", token(user));
        if (cursor != null)
            request.param("cursor", cursor);
        var body = mvc.perform(request).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.pagination.pageSize").value(2))
                .andExpect(jsonPath("$.pagination.totalItems").doesNotExist())
                .andExpect(jsonPath("$.data.length()").value(ids.length)).andReturn().getResponse()
                .getContentAsByteArray();
        var result = mapper.readTree(body);
        for (int i = 0; i < ids.length; i++)
            assertThat(result.get("data").get(i).get("id").asString()).isEqualTo(id(ids[i]).toString());
        var next = result.get("pagination").get("nextCursor");
        assertThat(next).isNotNull();
        return next.isNull() ? null : next.asString();
    }

    @Test
    void filtersBeforePaginationAndAggregatesAllRows() throws Exception {
        events.insert(event(102, "REPORT_CREATED", SINCE, Map.of("version", "0")));
        events.insert(event(103, "REPORT_UPDATED", SINCE.plusSeconds(1), Map.of("version", "1")));
        mvc.perform(get("/api/v1/audit-events").header("Authorization", token(ADMIN)).param("pageSize", "1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.pagination.pageSize").value(1))
                .andExpect(jsonPath("$.pagination.nextCursor").isNotEmpty())
                .andExpect(jsonPath("$.pagination.totalItems").doesNotExist())
                .andExpect(jsonPath("$.data[0].id").value(id(103).toString()));
        String filters = "?actorId=" + OWNER + "&resourceType=REPORT&resourceId=" + REPORT + "&reportId=" + REPORT
                + "&incidentId=" + INCIDENT + "&fromDate=2026-11-30T10:00:00Z&toDate=2026-11-30T10:00:01Z";
        mvc.perform(get("/api/v1/audit-statistics" + filters).header("Authorization", token(AUDITOR)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalEvents").value(2))
                .andExpect(jsonPath("$.byDay[0].count").value(2));
        mvc.perform(
                get("/api/v1/audit-events" + filters + "&action=REPORT_CREATED").header("Authorization", token(ADMIN)))
                .andExpect(jsonPath("$.data.length()").value(1));
        for (String filter : List.of("action=UNKNOWN", "resourceType=UNKNOWN", "resourceId=missing", "actorId=" + OTHER,
                "reportId=" + OTHER, "incidentId=" + OTHER, "fromDate=2026-12-01T00:00:00Z",
                "toDate=2026-11-01T00:00:00Z")) {
            mvc.perform(get("/api/v1/audit-events?" + filter).header("Authorization", token(ADMIN)))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.length()").value(0));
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
    void rejectsUnknownOrRepeatedScalarsBeforeDefaultsAndKeepsHttpHeaders() throws Exception {
        String events = "/api/v1/audit-events";
        for (String path : List.of(events, history())) {
            for (String query : List.of("pageSize=1&pageSize=1", "pageSize=2&pageSize=3", "unknown=a", "pageSize=",
                    "pageSize=0", "pageSize=101")) {
                mvc.perform(get(path + "?" + query).header("Authorization", token(ADMIN)))
                        .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_QUERY"))
                        .andExpect(jsonPath("$.requestId").isString());
            }
            mvc.perform(get(path).param("pageSize", "   ").header("Authorization", token(ADMIN)))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_QUERY"));
        }
        for (String accept : List.of("text/html", "application/json;q=0")) {
            mvc.perform(get(events).header("Authorization", token(ADMIN)).header("Accept", accept))
                    .andExpect(status().isNotAcceptable()).andExpect(jsonPath("$.status").value(406));
        }
        mvc.perform(get(events)).andExpect(status().isUnauthorized())
                .andExpect(header().string("WWW-Authenticate", "Bearer"));
        mvc.perform(get(events + "?pageSize=").header("Authorization", "Bearer invalid"))
                .andExpect(status().isUnauthorized()).andExpect(header().string("WWW-Authenticate", "Bearer"));
    }

    @Test
    void datePredicatesRoundInwardsForEventsAndAllStatistics() throws Exception {
        events.insert(event(102, "REPORT_CREATED", SINCE, Map.of("version", "0")));
        events.insert(event(103, "REPORT_UPDATED", SINCE.plusNanos(1_000), Map.of("version", "1")));
        interval(SINCE, SINCE, 1);
        interval(SINCE.plusNanos(1), SINCE.plusNanos(500), 0);
        interval(SINCE.plusNanos(1), SINCE.plusNanos(1_000), 1);
        interval(SINCE.minusNanos(1), SINCE.plusNanos(999), 1);
        interval(SINCE.minusNanos(1_000), SINCE.minusNanos(1), 0);
        interval(SINCE.minusNanos(999), SINCE.plusNanos(1_000), 2);
    }

    private void interval(Instant from, Instant to, int expected) throws Exception {
        for (String route : List.of("/api/v1/audit-events", "/api/v1/audit-statistics")) {
            var result = mvc
                    .perform(get(route)
                            .param("fromDate",
                                    java.time.format.DateTimeFormatter.ISO_OFFSET_DATE_TIME
                                            .format(from.atOffset(java.time.ZoneOffset.ofHours(2))))
                            .param("toDate", to.toString()).header("Authorization", token(ADMIN)))
                    .andExpect(status().isOk());
            if (route.endsWith("events"))
                result.andExpect(jsonPath("$.data.length()").value(expected));
            else
                result.andExpect(jsonPath("$.totalEvents").value(expected))
                        .andExpect(jsonPath("$.byDay.length()").value(expected > 0 ? 1 : 0));
        }
    }

    @Test
    void statisticsUseAtMost31UtcDatesWithExactGroupsAndGaps() throws Exception {
        String route = "/api/v1/audit-statistics";
        String start = "2026-03-01T00:00:00Z", end = "2026-03-31T23:59:59.999999Z";
        for (String query : List.of("", "?fromDate=" + start, "?toDate=" + end, "?fromDate=" + end + "&toDate=" + start,
                "?fromDate=" + start + "&toDate=2026-04-01T00:00:00Z",
                "?fromDate=" + start + "&toDate=" + end + "&page=1")) {
            mvc.perform(get(route + query).header("Authorization", token(AUDITOR))).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("INVALID_QUERY"));
        }
        events.insert(event(270, "REPORT_CREATED", Instant.parse(start), Map.of("version", "0")));
        events.insert(event(271, "REPORT_UPDATED", Instant.parse(end), Map.of("version", "1")));
        events.insert(event(272, "REPORT_UPDATED", Instant.parse(end).plusNanos(1_000), Map.of("version", "2")));
        events.insert(event(273, "REPORT_UPDATED", Instant.parse(start).minusNanos(1_000), Map.of("version", "3")));
        var response = mvc
                .perform(get(route).param("fromDate", "2026-02-28T19:00:00-05:00")
                        .param("toDate", "2026-04-01T01:59:59.999999+02:00").header("Authorization", token(AUDITOR)))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.fromDate").value(start)).andExpect(jsonPath("$.toDate").value(end))
                .andExpect(jsonPath("$.totalEvents").value(2)).andExpect(jsonPath("$.byDay.length()").value(2))
                .andExpect(jsonPath("$.byDay[0].key").value("2026-03-01"))
                .andExpect(jsonPath("$.byDay[1].key").value("2026-03-31"))
                .andExpect(jsonPath("$.byAction[0].key").value("REPORT_CREATED"))
                .andExpect(jsonPath("$.byAction[1].key").value("REPORT_UPDATED")).andReturn().getResponse();
        var content = mapper.readTree(response.getContentAsByteArray());
        for (String field : List.of("byDay", "byAction", "byResourceType")) {
            long sum = 0;
            for (var group : content.get(field))
                sum += group.get("count").asLong();
            assertThat(sum).isEqualTo(2);
        }
        mvc.perform(get(route).param("fromDate", start).param("toDate", end).param("action", "OTHER")
                .header("Authorization", token(AUDITOR))).andExpect(status().isOk())
                .andExpect(jsonPath("$.totalEvents").value(0)).andExpect(jsonPath("$.byDay").isEmpty())
                .andExpect(jsonPath("$.byAction").isEmpty()).andExpect(jsonPath("$.byResourceType").isEmpty());
    }

    @Test
    void revocationAfterAggregateDiscardsAllDimensions() throws Exception {
        doAnswer(call -> {
            Object value = call.callRealMethod();
            BACKEND.admin = false;
            return value;
        }).when(events).statistics(any());
        mvc.perform(get("/api/v1/audit-statistics").param("fromDate", SINCE.toString())
                .param("toDate", SINCE.toString()).header("Authorization", token(ADMIN)))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.totalEvents").doesNotExist());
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
        int calls = BACKEND.calls.get();
        var release = new CountDownLatch(1);
        BACKEND.holdResponse = release;
        try {
            mvc.perform(get("/api/v1/audit-events").header("Authorization", token(ADMIN)))
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.code").value("BACKEND_UNAVAILABLE"));
            assertThat(BACKEND.calls).hasValue(calls + 1);
        } finally {
            BACKEND.holdResponse = null;
            release.countDown();
        }
        for (String mode : List.of("malformed", "unavailable")) {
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
                .andExpect(jsonPath("$.data.length()").value(4))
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
                .andExpect(jsonPath("$.data.length()").value(2));
    }

    @Test
    void reassociationPreservesDeletedOriginAndQueriesBothHistoricalReferences() throws Exception {
        UUID origin = id(21);
        events.insert(event(120, "REPORT_REASSOCIATED", SINCE,
                Map.of("originIncidentId", origin.toString(), "destinationIncidentId", INCIDENT.toString())));
        for (UUID incident : List.of(origin, INCIDENT)) {
            mvc.perform(get("/api/v1/audit-statistics").param("incidentId", incident.toString())
                    .param("fromDate", SINCE.toString()).param("toDate", SINCE.toString())
                    .header("Authorization", token(ADMIN))).andExpect(status().isOk())
                    .andExpect(jsonPath("$.totalEvents").value(1));
            mvc.perform(get("/api/v1/audit-events?incidentId=" + incident).header("Authorization", token(ADMIN)))
                    .andExpect(jsonPath("$.data.length()").value(1))
                    .andExpect(jsonPath("$.data[0].details.originIncidentId").value(origin.toString()));
        }
    }

    @Test
    void revocationDuringReadDiscardsResults() throws Exception {
        doAnswer(call -> {
            Object result = call.callRealMethod();
            BACKEND.admin = false;
            return result;
        }).when(events).list(any(), any());
        mvc.perform(get("/api/v1/audit-events").header("Authorization", token(ADMIN)))
                .andExpect(status().isForbidden());
    }

    @Test
    void departmentRevocationDuringHistoryReturns404() throws Exception {
        doAnswer(call -> {
            Object result = call.callRealMethod();
            BACKEND.coordinator = false;
            return result;
        }).when(events).history(any(), any(), any(), any());
        mvc.perform(get(history()).header("Authorization", token(COORDINATOR)))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("REPORT_NOT_FOUND"));
        assertThat(BACKEND.calls).hasValue(2);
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
        }).when(events).history(any(), any(), any(), any());
        mvc.perform(get(history()).header("Authorization", token(OWNER))).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(0));
        assertThat(calls).hasValue(2);
    }

    @Test
    void repeatedContextChangesFailSafely() throws Exception {
        doAnswer(call -> {
            Object result = call.callRealMethod();
            BACKEND.version++;
            return result;
        }).when(events).history(any(), any(), any(), any());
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
        }).when(events).history(any(), any(), any(), any());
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
        }).when(events).history(any(), any(), any(), any());
        mvc.perform(get(history()).header("Authorization", token(OWNER))).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(0));
        assertThat(BACKEND.calls).hasValue(3);
    }

    @Autowired
    org.springframework.context.ApplicationContext context;

    @Test
    void onlyOneDatasourceAndWriterCannotReadMigrationOrFutureTables() throws Exception {
        assertThat(context.getBeansOfType(javax.sql.DataSource.class)).hasSize(1);
        assertThat(context.getBeansOfType(org.springframework.security.core.userdetails.UserDetailsService.class))
                .isEmpty();
        assertThat(context.getBeansOfType(es.grupo18.urbanpulse.audit.security.BackendIdentityClient.class)).hasSize(1);
        database.execute("CREATE TABLE IF NOT EXISTS future_private(id int)");
        try (var connection = auditPool.getConnection(); var s = connection.createStatement()) {
            assertThat(connection.getNetworkTimeout()).isEqualTo(15_000);
            try (var limits = s
                    .executeQuery("select current_setting('lock_timeout'), current_setting('statement_timeout'),"
                            + " current_setting('transaction_timeout')")) {
                assertThat(limits.next()).isTrue();
                assertThat(limits.getString(1)).isEqualTo("6s");
                assertThat(limits.getString(2)).isEqualTo("10s");
                assertThat(limits.getString(3)).isEqualTo("20s");
            }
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
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> mvc.perform(get("/actuator/health/ingestion"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("UP")));
    }

    @Test
    void ingestionRequiresWritableTransactionsAndInsertWithoutWritingProbeEvents(
            @Autowired org.springframework.transaction.PlatformTransactionManager transactions) throws Exception {
        registry.getListenerContainer("auditConsumer").start();
        registry.getListenerContainer("auditConsumerV2").start();
        awaitIngestion();
        try {
            database.execute("REVOKE INSERT ON audit_events FROM audit_writer");
            assertReadOnlyHealth();
        } finally {
            database.execute("GRANT INSERT ON audit_events TO audit_writer");
        }
        awaitIngestion();
        // La petición síncrona usa la misma conexión. No cambiar el modo de otras sesiones del pool.
        var readOnly = new org.springframework.transaction.support.TransactionTemplate(transactions);
        readOnly.setReadOnly(true);
        readOnly.executeWithoutResult(tx -> {
            assertThat(new JdbcTemplate(auditPool).queryForObject("show transaction_read_only", String.class))
                    .isEqualTo("on");
            org.assertj.core.api.Assertions.assertThatCode(this::assertReadOnlyHealth).doesNotThrowAnyException();
        });
        awaitIngestion();
        assertThat(database.queryForObject("SELECT count(*) FROM audit_events", Integer.class)).isZero();
        var recovered = event(189, "REPORT_CREATED", SINCE, Map.of("version", "0"));
        publish(recovered);
        publish(recovered);
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> verify(events, times(2)).insert(recovered));
        assertThat(events.find(recovered.id())).isPresent();
        assertThat(queueCount("urbanpulse.audit.dlq")).isZero();
    }

    private void assertReadOnlyHealth() throws Exception {
        mvc.perform(get("/actuator/health/ingestion")).andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.status").value("DOWN"));
        mvc.perform(get("/actuator/health/queries")).andExpect(status().isOk());
        mvc.perform(get("/actuator/health/liveness")).andExpect(status().isOk());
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
        }).when(events).history(any(), any(), any(), any());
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
        await().atMost(Duration.ofSeconds(15)).until(() -> queueCount("urbanpulse.audit.dlq") == 2);
        assertThat(database.queryForObject("SELECT count(*) FROM audit_events", Integer.class)).isEqualTo(2);
        mvc.perform(get(history()).header("Authorization", token(OWNER)))
                .andExpect(jsonPath("$.data[0].id").value(id(141).toString()));
    }

    @Test
    void crossedRoutesQuarantineTheExactValidBodiesAndCorrectRouteRestoresEachOnce(CapturedOutput output)
            throws Exception {
        registry.getListenerContainer("auditConsumer").start();
        registry.getListenerContainer("auditConsumerV2").start();
        awaitIngestion();
        for (String body : List.of(EventContractTest.VALID, EventContractTest.V2)) {
            byte[] original = body.getBytes(StandardCharsets.UTF_8);
            var expected = contract.decode(original);
            publishBytes(original, 3 - expected.schemaVersion());
            await().atMost(Duration.ofSeconds(15)).until(() -> queueCount("urbanpulse.audit.dlq") == 1);
            assertThat(events.find(expected.id())).isEmpty();
            try (var c = connection("test_admin", "test_admin_password"); var channel = c.createChannel()) {
                for (int attempt = 0; attempt <= 25; attempt++) {
                    var copy = channel.basicGet("urbanpulse.audit.dlq", false);
                    assertThat(copy).as("Entrega %s", attempt).isNotNull();
                    assertThat(copy.getBody()).isEqualTo(original);
                    if (attempt < 25) {
                        channel.basicReject(copy.getEnvelope().getDeliveryTag(), true);
                        await().atMost(Duration.ofSeconds(5)).pollDelay(Duration.ZERO)
                                .until(() -> channel.messageCount("urbanpulse.audit.dlq") == 1);
                    } else {
                        publishBytes(copy.getBody(), expected.schemaVersion());
                        channel.basicAck(copy.getEnvelope().getDeliveryTag(), false);
                    }
                }
            }
            publishBytes(original, expected.schemaVersion());
            await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> verify(events, times(2)).insert(expected));
            assertThat(events.find(expected.id())).isPresent();
        }
        assertThat(database.queryForObject("SELECT count(*) FROM audit_events", Integer.class)).isEqualTo(2);
        assertThat(queueCount("urbanpulse.audit.dlq")).isZero();
        assertThat(output.getAll()).doesNotContain("AUDIT_DELIVERY_FAILED", "AmqpRejectAndDontRequeueException");
        assertThat(output.getAll().lines().filter(line -> line.contains("AUDIT_QUARANTINED")))
                .hasSize(2).allSatisfy(line -> {
                    var entry = mapper.readTree(line);
                    assertThat(entry.get("level").asString()).isEqualTo("ERROR");
                    assertThat(entry.get("reason").asString()).isEqualTo("WRONG_QUEUE");
                    assertThat(entry.has("requestId")).isFalse();
                });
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
        var message = event(144, "REPORT_CREATED", SINCE, Map.of("version", "0"));
        // El bloqueo del ensayo puede provocar reintentos SQL. Solo cuentan las transacciones confirmadas.
        var commits = new CopyOnWriteArrayList<Boolean>();
        doAnswer(call -> {
            boolean inserted = (boolean) call.callRealMethod();
            commits.add(inserted);
            return inserted;
        }).when(events).insert(message);
        database.execute(
                "CREATE FUNCTION test_wait_commit() RETURNS trigger LANGUAGE plpgsql AS 'BEGIN PERFORM pg_advisory_xact_lock(1984); RETURN NEW; END'");
        database.execute(
                "CREATE CONSTRAINT TRIGGER test_wait AFTER INSERT ON audit_events DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION test_wait_commit()");
        try (var lock = auditAdmin.getConnection(); var statement = lock.createStatement()) {
            statement.execute("SELECT pg_advisory_lock(1984)");
            registry.getListenerContainer("auditConsumer").start();
            publish(message);
            await().atMost(Duration.ofSeconds(15)).until(() -> database.queryForObject(
                    "SELECT count(*) FROM pg_stat_activity WHERE usename='audit_writer' AND wait_event='advisory'",
                    Integer.class) > 0);
            assertThat(database.queryForObject("SELECT count(*) FROM audit_events", Integer.class)).isZero();
            await().atMost(Duration.ofSeconds(15)).pollDelay(Duration.ZERO).untilAsserted(() -> {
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
                assertThat(commits).isEmpty();
                assertThat(database.queryForObject("SELECT count(*) FROM audit_events", Integer.class)).isZero();
            });
            statement.execute("SELECT pg_advisory_unlock(1984)");
            await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> assertThat(commits).containsExactly(true));
        } finally {
            database.execute("DROP TRIGGER test_wait ON audit_events");
            database.execute("DROP FUNCTION test_wait_commit()");
        }
        // Simulación de pérdida de ACK: vuelve a entregarse exactamente el evento ya confirmado en SQL.
        var original = events.find(message.id()).orElseThrow();
        publish(message);
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(commits).containsExactly(true, false));
        assertThat(events.find(message.id())).contains(original);
        assertThat(database.queryForObject("SELECT count(*) FROM audit_events", Integer.class)).isEqualTo(1);
        assertThat(queueCount("urbanpulse.audit.dlq")).isZero();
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
                .header("Access-Control-Request-Method", "GET")).andExpect(status().isForbidden())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.code").value("FORBIDDEN")).andExpect(jsonPath("$.requestId").isString());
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
            var change = new AuditMessage(id(200 + i), 2, "urbanpulse-backend", "INCIDENT_STATUS_CHANGED", "INCIDENT",
                    INCIDENT.toString(), OPERATOR, null, INCIDENT, SINCE.plusSeconds(i - 2), id(300 + i).toString(),
                    null, Map.of("fromStatus", states.get(i - 1), "toStatus", states.get(i), "changeId",
                            id(400 + i).toString()));
            publish(change);
            if (i == 8)
                publish(change);
        }
        registry.getListenerContainer("auditConsumerV2").start();
        await().atMost(Duration.ofSeconds(15)).until(() -> events.find(id(201)).isPresent());
        var response = mvc.perform(get(history()).header("Authorization", token(OWNER))).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(11))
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
            ((tools.jackson.databind.node.ObjectNode) rejected.get("details")).put("nameChanged", invalid);
            assertThatThrownBy(() -> contract.decode(mapper.writeValueAsBytes(rejected)))
                    .isInstanceOf(es.grupo18.urbanpulse.audit.messaging.InvalidEventException.class);
        }
        var changed = mapper.valueToTree(event);
        var flags = (tools.jackson.databind.node.ObjectNode) changed.get("details");
        flags.put("descriptionChanged", "true");
        contract.decode(mapper.writeValueAsBytes(changed));
        flags.put("codeChanged", "true");
        assertThatThrownBy(() -> contract.decode(mapper.writeValueAsBytes(changed)))
                .isInstanceOf(es.grupo18.urbanpulse.audit.messaging.InvalidEventException.class);
    }

    /** Referencia capturada antes del corte con ProcessingPostgresIT y PostgreSQL real. */
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = { "corrections", "information", "rejection", "transfer",
            "reassociation", "work" })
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
            String cursor = null;
            int pages = 0;
            do {
                var window = cursors.open(cursor, 2, "history/occurredAt:asc,id:asc", context.userId(), h.reportId(),
                        h.incidentId(), h.associatedAt());
                var result = events.history(h.reportId(), h.includeIncidentEvents() ? h.incidentId() : null,
                        h.associatedAt(), window);
                assertThat(++pages).isLessThanOrEqualTo(Math.max(1, (expected.size() + 1) / 2));
                assertThat(result.pagination().pageSize()).isEqualTo(2);
                cursor = result.pagination().nextCursor();
                for (var event : result.data()) {
                    var item = mapper.valueToTree(projection.project(event, context));
                    ((tools.jackson.databind.node.ObjectNode) item).remove("id");
                    actual.add(item);
                }
            } while (cursor != null);
            assertThat(pages).isEqualTo(Math.max(1, (expected.size() + 1) / 2));
            assertThat(actual).hasSize(expected.size());
            for (int i = 0; i < actual.size(); i++) {
                var legacy = (tools.jackson.databind.node.ObjectNode) expected.get(i);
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
