package es.grupo18.urbanpulse.duplicates.integration;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import javax.sql.DataSource;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;

import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import es.grupo18.urbanpulse.auth.service.EmailVerificationCleanup;
import es.grupo18.urbanpulse.duplicates.repository.DuplicateCandidateRepository;
import es.grupo18.urbanpulse.duplicates.service.DuplicateScorer;
import es.grupo18.urbanpulse.support.PostgisDePruebas;

import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestPropertySource("classpath:application-test.properties")
@Testcontainers
@DirtiesContext
class DuplicatePostgresIT {
    @Container
    static final PostgreSQLContainer POSTGRES = PostgisDePruebas.nuevo();

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    JwtEncoder encoder;
    @Autowired
    JsonMapper json;
    @Autowired
    DuplicateCandidateRepository candidates;
    @Autowired
    DataSource dataSource;
    private final DuplicateScorer scorer = new DuplicateScorer();
    @Autowired
    EmailVerificationCleanup cleanup;
    @Value("${local.server.port}")
    int port;
    private static final Instant NOW = Instant.parse("2026-11-14T12:00:00Z");

    /** Una instalación limpia no conserva la relación ni permite confirmar por el contrato retirado. */
    @Test
    void retiredPairHasNoTableAndCannotEmitAnAuditEvent() throws Exception {
        assertThat(jdbc.queryForObject("select to_regclass('public.duplicate_links') is null", Boolean.class)).isTrue();
        var operator = account("OPERATOR");
        var response = http(operator, UUID.randomUUID(), "duplicate-links", "{}");
        assertThat(response.statusCode()).isEqualTo(404);
        assertThat(jdbc.queryForObject("select count(*) from audit_outbox where payload::jsonb->>'action' in "
                + "('DUPLICATE_LINK_CONFIRMED','REPORT_REASSOCIATED')", Integer.class)).isZero();
    }

    @Test
    void rankingUsesOneObservationIncludesOldAndRejectedOnlyTargetsAcrossDateLine() {
        UUID owner = account(null);
        UUID source = incident(0, 179.9999, NOW);
        UUID report = observation(source, owner, "REPORTED", 0, 179.9999, NOW);
        UUID old = incident(0, -179.9999, NOW.minus(Duration.ofDays(365)));
        observation(old, owner, "REJECTED", 0, 179.9999, NOW);
        UUID popular = incident(5, 5, NOW.minus(Duration.ofDays(100)));
        for (int i = 0; i < 13; i++)
            observation(popular, owner, "REPORTED", 0, 179.9999, NOW);
        UUID outside = incident(0.0023, 179.9999, NOW);
        observation(outside, owner, "REJECTED", 0, 179.9999, NOW);
        var rows = candidates.find(report);
        assertThat(rows).extracting(candidate -> java.util.Objects.requireNonNull(candidate).candidateIncidentId())
                .containsExactly(popular, old);
        var best = rows.getFirst();
        assertThat(best.nonRejectedCount()).isEqualTo(13);
        assertThat(best.score()).isCloseTo(1, org.assertj.core.data.Offset.offset(1e-10));
        var historical = rows.getLast();
        var expected = scorer.score(0, 179.9999, NOW, null, 0, -179.9999, NOW.minus(Duration.ofDays(365)), null, 0);
        assertThat(historical.score()).isCloseTo(expected.score(), org.assertj.core.data.Offset.offset(1e-9));
        assertThat(historical.reasons()).containsExactly("NEARBY_LOCATION");
        assertThat(historical.differenceHours()).isEqualTo(365 * 24);
    }

    @Test
    void nearPoleTopTwentyBreaksTiesByUuidAndUsesCorrectedSourceLocation() {
        UUID owner = account(null);
        UUID source = incident(-45, 15, NOW);
        UUID report = observation(source, owner, "REPORTED", 89.9999, 150, NOW);
        var ids = new java.util.ArrayList<UUID>();
        for (int i = 0; i < 31; i++) {
            UUID id = incident(89.9999, -30, NOW);
            observation(id, owner, "VALIDATED", 89.9999, -30, NOW);
            ids.add(id);
        }
        var rows = candidates.find(report);
        assertThat(rows).extracting(candidate -> java.util.Objects.requireNonNull(candidate).candidateIncidentId())
                .containsExactlyElementsOf(ids.stream()
                        .sorted(java.util.Comparator.comparing(id -> java.util.Objects.requireNonNull(id).toString()))
                        .limit(20).toList());
        assertThat(rows.getFirst().distanceMeters()).isBetween(22.0, 23.0);
    }

    @Test
    void blockedGeographicQueryHasBoundedTimeoutAndCanBeRetried() throws Exception {
        try (var blocker = dataSource.getConnection(); var pool = Executors.newSingleThreadExecutor()) {
            blocker.setAutoCommit(false);
            try (var statement = blocker.createStatement()) {
                statement.execute("lock table reports in access exclusive mode");
                var query = pool.submit(() -> candidates.find(UUID.randomUUID()));
                assertThatThrownBy(() -> query.get(12, TimeUnit.SECONDS))
                        .hasCauseInstanceOf(QueryTimeoutException.class);
            } finally {
                blocker.rollback();
            }
        }
        assertThat(candidates.find(UUID.randomUUID())).isEmpty();
    }

    /** La selección espacial evalúa todos los destinos incluso con miles de observaciones lejanas. */
    @Test
    void indexedSearchOnLargeSnapshotKeepsTheInclusiveHaversineBoundary() {
        UUID owner = account(null);
        UUID source = incident(0, 10, NOW);
        UUID report = observation(source, owner, "REPORTED", 0, 10, NOW);
        double arc = Math.toDegrees(250.0 / 6371000.0);
        UUID edge = incident(arc, 10, NOW);
        observation(edge, owner, "REJECTED", arc, 10, NOW);
        UUID beyond = incident(arc + 0.0000001, 10, NOW);
        observation(beyond, owner, "REJECTED", arc + 0.0000001, 10, NOW);
        jdbc.update("""
                with added as (
                    insert into incidents(id,latitude,longitude,status,created_at,updated_at)
                    select uuidv7(),-30,g/1000.0,'PENDING',now(),now() from generate_series(1,10000) g
                    returning id,latitude,longitude
                ) insert into reports(id,incident_id,reporter_user_id,status,title,description,latitude,longitude,
                                      associated_at,created_at,updated_at)
                select uuidv7(),id,?,'REPORTED','Avisos','Pavimento deteriorado',latitude,longitude,now(),now(),now()
                from added
                """, owner);
        jdbc.execute("analyze incidents");
        jdbc.execute("analyze reports");
        var rows = candidates.find(report);
        assertThat(rows).extracting(candidate -> java.util.Objects.requireNonNull(candidate).candidateIncidentId())
                .containsExactly(edge);
        assertThat(rows.getFirst().distanceMeters()).isCloseTo(250, org.assertj.core.data.Offset.offset(1e-8));
    }

    private UUID incident(double latitude, double longitude, Instant observed) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                insert into incidents(id,latitude,longitude,status,created_at,updated_at)
                values(?,?,?,'PENDING',?,?)
                """, id, latitude, longitude, Timestamp.from(observed), Timestamp.from(observed));
        return id;
    }

    private UUID observation(UUID incident, UUID owner, String status, double latitude, double longitude,
            Instant observed) {
        UUID id = UUID.randomUUID();
        Timestamp time = Timestamp.from(observed);
        jdbc.update("""
                insert into reports(id,incident_id,reporter_user_id,status,title,description,latitude,longitude,
                                    associated_at,created_at,updated_at)
                values(?,?,?,?,'Bache','Descripción del bache',?,?,?,?,?)
                """, id, incident, owner, status, latitude, longitude, time, time, time);
        return id;
    }

    private UUID account(String role) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "insert into users(id,display_name,email,password_hash,email_verified,created_at,updated_at) values(?,'Usuario',?,repeat('x',60),true,now(),now())",
                id, id + "@example.test");
        jdbc.update("insert into user_roles values(?,'CITIZEN')", id);
        if (role != null)
            jdbc.update("insert into user_roles values(?,?)", id, role);
        return id;
    }

    private HttpResponse<String> http(UUID actor, UUID source, String suffix, String body) throws Exception {
        var request = HttpRequest
                .newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/incidents/" + source + "/" + suffix))
                .timeout(Duration.ofSeconds(20));
        if (actor != null) {
            Instant now = Instant.now();
            var claims = JwtClaimsSet.builder().issuer("urbanpulse-tests").subject(actor.toString()).issuedAt(now)
                    .expiresAt(now.plusSeconds(3600)).claim("ver", 0).build();
            request.header("Authorization",
                    "Bearer " + encoder
                            .encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims))
                            .getTokenValue());
        }
        if (body != null)
            request.header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body));
        return HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void sqlMatchesTheIndependentOracleAtCategoryTimeAndSupportBoundaries(
            @Autowired org.springframework.context.ApplicationContext context) {
        assertThat(context.getBeansOfType(DuplicateScorer.class)).isEmpty();
        UUID owner = account(null);
        UUID category = jdbc.queryForObject("insert into categories(name) values(?) returning id", UUID.class,
                "Ranking " + UUID.randomUUID());
        UUID other = jdbc.queryForObject("insert into categories(name) values(?) returning id", UUID.class,
                "Ranking " + UUID.randomUUID());
        UUID source = incident(42, -7, NOW);
        jdbc.update("update incidents set category_id=? where id=?", category, source);
        UUID report = observation(source, owner, "REPORTED", 42, -7, NOW);
        var expected = new java.util.HashMap<UUID, DuplicateScorer.Score>();
        for (int n = 0; n < 9; n++) {
            var when = NOW.minus(Duration.ofHours(72)).plusSeconds(n % 3 - 1);
            UUID target = incident(42, -7, when);
            UUID classification = n / 3 == 0 ? null : n / 3 == 1 ? category : other;
            jdbc.update("update incidents set category_id=? where id=?", classification, target);
            int count = switch (n % 3) {
            case 0 -> 0;
            case 1 -> 10;
            default -> 11;
            };
            for (int j = 0; j < count; j++)
                observation(target, owner, "REPORTED", 42, -7, when);
            expected.put(target, scorer.score(42, -7, NOW, category, 42, -7, when, classification, count));
        }
        var actual = candidates.find(report);
        assertThat(actual).hasSize(expected.size());
        for (var candidate : actual) {
            var reference = expected.remove(candidate.candidateIncidentId());
            assertThat(reference).isNotNull();
            assertThat(candidate.score()).isCloseTo(reference.score(), org.assertj.core.data.Offset.offset(1e-10));
            assertThat(candidate.reasons()).containsExactlyElementsOf(reference.reasons());
        }
        assertThat(expected).isEmpty();
    }
}
