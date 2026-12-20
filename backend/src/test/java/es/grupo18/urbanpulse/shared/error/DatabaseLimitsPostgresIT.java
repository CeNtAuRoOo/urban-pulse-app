package es.grupo18.urbanpulse.shared.error;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.DriverManager;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import com.zaxxer.hikari.HikariDataSource;

import es.grupo18.urbanpulse.support.PostgisDePruebas;

import tools.jackson.databind.json.JsonMapper;

import static es.grupo18.urbanpulse.support.PostgresAssertions.awaitBlocked;
import static es.grupo18.urbanpulse.support.PostgresAssertions.pid;
import static es.grupo18.urbanpulse.support.PostgresAssertions.sqlFailure;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

/** Comprueba plazos y recuperación del pool exclusivamente en el PostgreSQL de la suite. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestPropertySource("classpath:application-test.properties")
@Testcontainers
@DirtiesContext
@Timeout(45)
class DatabaseLimitsPostgresIT {
    @Container
    static final PostgreSQLContainer DB = PostgisDePruebas.nuevo();

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", DB::getJdbcUrl);
        registry.add("spring.datasource.username", DB::getUsername);
        registry.add("spring.datasource.password", DB::getPassword);
    }

    @Autowired
    HikariDataSource pool;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    JwtEncoder encoder;
    @Autowired
    JsonMapper json;
    @Value("${local.server.port}")
    int port;
    private UUID admin;
    private String bearer;

    @BeforeEach
    void prepare() {
        admin = UUID.randomUUID();
        jdbc.update("""
                insert into users(id,display_name,email,password_hash,email_verified,created_at,updated_at)
                values(?,'Plazos',?,repeat('x',60),true,now(),now())
                """, admin, admin + "@example.test");
        jdbc.update("insert into user_roles values (?, 'CITIZEN'), (?, 'ADMIN')", admin, admin);
        var now = Instant.now();
        var claims = JwtClaimsSet.builder().issuer("urbanpulse-tests").subject(admin.toString()).issuedAt(now)
                .expiresAt(now.plusSeconds(600)).claim("ver", 0).build();
        var parameters = JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims);
        bearer = "Bearer " + encoder.encode(parameters).getTokenValue();
    }

    @Test
    void authenticationAndReportLookupTimeOutBeforeTheRanking() throws Exception {
        var report = jdbc.queryForObject("""
                with parent as (
                    insert into incidents(id,latitude,longitude,status,created_at,updated_at)
                    values(uuidv7(),36.72,-4.42,'PENDING',now(),now()) returning id
                )
                insert into reports(id,incident_id,reporter_user_id,status,title,description,latitude,longitude,
                        associated_at,created_at,updated_at)
                select uuidv7(),id,?,'REPORTED','Bache','Bache de prueba',36.72,-4.42,now(),now(),now()
                from parent returning id
                """, UUID.class, admin);
        var request = request("/reports/" + report + "/duplicate-candidates").GET().build();
        blocked("users in access exclusive mode", request, "SERVICE_UNAVAILABLE");
        blocked("reports in access exclusive mode", request, "DUPLICATE_QUERY_TIMEOUT");
        assertThat(send(request).statusCode()).isEqualTo(200);
    }

    @Test
    void waitingForOutboxAfterFlushingTheCategoryRollsBackBoth() throws Exception {
        var name = "Prueba " + admin;
        var create = request("/categories").header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(java.util.Map.of("name", name))))
                .build();
        blocked("audit_outbox in share mode", create, "SERVICE_UNAVAILABLE");
        assertThat(jdbc.queryForObject("select count(*) from categories where name=?", Integer.class, name)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from audit_outbox", Integer.class)).isZero();
        assertThat(send(create).statusCode()).isEqualTo(201);
        assertThat(jdbc.queryForObject("select count(*) from categories where name=?", Integer.class, name)).isOne();
        assertThat(jdbc.queryForObject("select count(*) from audit_outbox", Integer.class)).isOne();
    }

    @Test
    void acquisitionIsBoundedEvenIfEveryConnectionIsBusy() throws Exception {
        var request = request("/users/me").GET().build();
        var loans = new ArrayList<java.sql.Connection>();
        var monitor = pool.getHikariPoolMXBean();
        assertThat(pool.getMaximumPoolSize()).isEqualTo(5);
        assertThat(pool.getConnectionTimeout()).isEqualTo(3_000);
        try (var executor = Executors.newSingleThreadExecutor()) {
            try {
                for (int n = 0; n < pool.getMaximumPoolSize(); n++)
                    loans.add(pool.getConnection());
                long start = System.nanoTime();
                var future = executor.submit(() -> send(request));
                await().atMost(Duration.ofSeconds(5)).until(() -> monitor.getThreadsAwaitingConnection() > 0);
                assertThat(monitor.getActiveConnections()).isEqualTo(5);
                unavailable(future.get(10, TimeUnit.SECONDS), "SERVICE_UNAVAILABLE", start, "acquire");
            } finally {
                for (var loan : loans)
                    loan.close();
            }
        }
        recovered();
        assertThat(send(request).statusCode()).isEqualTo(200);
    }

    @Test
    void serverAndSocketTimeoutHaveDistinctOutcomesAndThePoolRecovers() throws Exception {
        assertThat(jdbc.queryForObject("show statement_timeout", String.class)).isEqualTo("10s");
        assertThat(jdbc.queryForObject("show lock_timeout", String.class)).isEqualTo("6s");
        assertThat(jdbc.queryForObject("show transaction_timeout", String.class)).isEqualTo("20s");
        try (var connection = pool.getConnection(); var query = connection.createStatement()) {
            connection.setAutoCommit(false);
            query.execute("set local statement_timeout='100ms'");
            assertThatThrownBy(() -> query.execute("select pg_sleep(2)"))
                    .satisfies(sqlFailure("57014", "statement timeout"));
            connection.rollback();
            assertThat(connection.isValid(2)).isTrue();
            assertThat(connection.getNetworkTimeout()).isEqualTo(15_000);
            connection.setNetworkTimeout(task -> task.run(), 500);
            assertThatThrownBy(() -> query.execute("select pg_sleep(3)"))
                    .hasRootCauseInstanceOf(java.net.SocketTimeoutException.class);
            assertThat(connection.isClosed()).isTrue();
        }
        recovered();
    }

    @Test
    void droppingTheClientSocketDuringAnUncommittedWriteCannotLeavePartialState() throws Exception {
        try (var connection = pool.getConnection()) {
            connection.setAutoCommit(false);
            var held = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
            held.update("update users set display_name='Incompleto' where id=?", admin);
            connection.abort(task -> task.run());
            assertThatThrownBy(() -> held.queryForObject("select 1", Integer.class))
                    .satisfies(ex -> assertThat(DatabaseFailure.classify(ex)).isEqualTo(DatabaseFailure.UNAVAILABLE));
        }
        recovered();
        assertThat(jdbc.queryForObject("select display_name from users where id=? for update", String.class, admin))
                .isEqualTo("Plazos");
    }

    private void blocked(String lock, HttpRequest request, String code) throws Exception {
        try (var holder = DriverManager.getConnection(DB.getJdbcUrl(), DB.getUsername(), DB.getPassword());
                var executor = Executors.newSingleThreadExecutor()) {
            holder.setAutoCommit(false);
            var direct = new JdbcTemplate(new SingleConnectionDataSource(holder, true));
            direct.execute("lock table " + lock);
            try {
                long start = System.nanoTime();
                var result = executor.submit(() -> send(request));
                awaitBlocked(direct, pid(direct), result);
                assertThat(pool.getHikariPoolMXBean().getActiveConnections()).isPositive();
                unavailable(result.get(15, TimeUnit.SECONDS), code, start, lock);
            } finally {
                holder.rollback();
            }
        }
        recovered();
    }

    private void unavailable(HttpResponse<String> response, String code, long start, String scenario) {
        System.out.printf("DATABASE_LIMIT scenario=%s elapsedMs=%d%n", scenario,
                TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start));
        assertThat(response.statusCode()).as(response.body()).isEqualTo(503);
        assertThat(json.readTree(response.body()).get("code").asString()).isEqualTo(code);
        assertThat(response.body()).doesNotContain("SQL", "jdbc:", bearer);
    }

    private void recovered() {
        var monitor = pool.getHikariPoolMXBean();
        await().atMost(Duration.ofSeconds(5))
                .until(() -> monitor.getActiveConnections() == 0 && monitor.getThreadsAwaitingConnection() == 0);
        assertThat(jdbc.queryForObject("select 1", Integer.class)).isOne();
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1" + path))
                .header("Authorization", bearer).timeout(Duration.ofSeconds(20));
    }

    private static HttpResponse<String> send(HttpRequest request) throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            return client.send(request, HttpResponse.BodyHandlers.ofString());
        }
    }
}
