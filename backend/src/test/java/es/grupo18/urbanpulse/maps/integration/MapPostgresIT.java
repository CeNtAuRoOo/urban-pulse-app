package es.grupo18.urbanpulse.maps.integration;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import es.grupo18.urbanpulse.incidents.model.IncidentStatus;
import es.grupo18.urbanpulse.maps.dto.MapFeatureDTO;
import es.grupo18.urbanpulse.maps.service.MapQuery;
import es.grupo18.urbanpulse.maps.service.MapQueryService;
import es.grupo18.urbanpulse.processing.dto.InformationResponseRequest;
import es.grupo18.urbanpulse.processing.dto.ReviewRequest;
import es.grupo18.urbanpulse.processing.model.ReviewDecision;
import es.grupo18.urbanpulse.processing.service.ProcessingService;
import es.grupo18.urbanpulse.shared.mail.EmailSender;
import es.grupo18.urbanpulse.support.PostgisDePruebas;

import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Real JWT, current DB permissions, Flyway and native PostgreSQL geometry. No shared database.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@TestPropertySource("classpath:application-test.properties")
@Testcontainers
@DirtiesContext
class MapPostgresIT {
    @Container
    static final PostgreSQLContainer POSTGRES = PostgisDePruebas.nuevo();

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        r.add("spring.datasource.username", POSTGRES::getUsername);
        r.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    MockMvc mvc;
    @Autowired
    JwtEncoder encoder;
    @Autowired
    MapQueryService maps;
    @Autowired
    ProcessingService processing;
    @Autowired
    JsonMapper json;
    @Value("${local.server.port}")
    int port;
    @MockitoBean
    EmailSender emailSender;
    private static final String URL = "/api/v1/map/incidents";
    private static final MapQuery PROVINCE = new MapQuery(36, -6, 38, -3, 8, null, null);
    private static final MapQuery CLOSE = new MapQuery(36.719, -4.424, 36.724, -4.419, 18, null, null);

    @BeforeEach
    void cleanIncidents() {
        jdbc.execute(
                "truncate incident_comments, work_evidence, assignments, department_referrals, incident_status_changes, report_information_responses, attachments, report_status_changes, report_reviews, priority_decisions, reports, incidents, audit_outbox");
    }

    @Test
    void authenticatesVerifiesAndRechecksDisabledAndRevokedAccounts() throws Exception {
        mvc.perform(request(PROVINCE)).andExpect(status().isUnauthorized());
        UUID actor = account(null);
        String token = bearer(actor);
        jdbc.update("update users set email_verified=false where id=?", actor);
        mvc.perform(request(PROVINCE).header("Authorization", token)).andExpect(status().isForbidden());
        jdbc.update("update users set email_verified=true, active=false where id=?", actor);
        mvc.perform(request(PROVINCE).header("Authorization", token)).andExpect(status().isUnauthorized());
        jdbc.update("update users set active=true, token_version=1 where id=?", actor);
        mvc.perform(request(PROVINCE).header("Authorization", token)).andExpect(status().isUnauthorized());
    }

    @Test
    void actualDatabaseLockTimeoutReturns503WithoutPartialMap() throws Exception {
        UUID actor = account("OPERATOR");
        try (var connection = java.sql.DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(),
                POSTGRES.getPassword())) {
            connection.setAutoCommit(false);
            connection.createStatement().execute("lock table incidents in access exclusive mode");
            var request = java.net.http.HttpRequest
                    .newBuilder(java.net.URI.create(
                            "http://127.0.0.1:" + port + URL + "?minLat=36&minLon=-6&maxLat=38&maxLon=-3&zoom=8"))
                    .header("Authorization", bearer(actor)).timeout(java.time.Duration.ofSeconds(15)).build();
            var response = java.net.http.HttpClient.newHttpClient().send(request,
                    java.net.http.HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).isEqualTo(503);
            assertThat(json.readTree(response.body()).get("code").asString()).isEqualTo("MAP_QUERY_TIMEOUT");
            connection.rollback();
        }
    }

    @Test
    void publicationNeedsAValidatedMemberEvenInLaterOperationalStates() {
        UUID author = account(null), reader = account(null), operator = account("OPERATOR");
        incident(reader, 36.7213, -4.4214, "REPORTED", null);
        incident(author, 36.7213, -4.4214, "REPORTED", null);
        incident(author, 36.7213, -4.4214, "REJECTED", null);
        UUID resolved = incident(author, 36.7213, -4.4214, "REPORTED", null);
        setOperationalStatus(resolved, IncidentStatus.RESOLVED);
        UUID published = incident(author, 36.7213, -4.4214, "REPORTED", null);
        setOperationalStatus(published, IncidentStatus.CLOSED);
        validate(published, operator);
        addReport(published, reader, "REPORTED");
        var result = maps.find(reader, 0, CLOSE);
        assertThat(result.totalIncidents()).isEqualTo(1);
        assertThat(result.items()).extracting(i -> ((MapFeatureDTO.IncidentFeature) i).incidentId())
                .containsExactly(published);
        assertThat(((MapFeatureDTO.IncidentFeature) result.items().getFirst()).coordinatePrecision())
                .isEqualTo("APPROXIMATE");
        assertThat(maps.find(operator, 0, CLOSE).totalIncidents()).isEqualTo(5);
    }

    @ParameterizedTest
    @ValueSource(strings = { "VALIDATE", "REJECT" })
    void processingInformationCyclesPublishOnlyAfterValidation(String decision) throws Exception {
        UUID author = account(null), reader = account(null), operator = account("OPERATOR"), admin = account("ADMIN");
        UUID category = UUID.randomUUID();
        jdbc.update("insert into categories(id,name) values(?,?)", category, "Map integration " + category);
        UUID id = incident(author, 36.7213, -4.4214, "REPORTED", null);
        var exact = new MapFeatureDTO.Coordinates(36.7213, -4.4214);
        assertThat(maps.find(reader, 0, CLOSE).totalIncidents()).isZero();
        for (long cycle = 0; cycle < 2; cycle++) {
            var request = new ReviewRequest();
            request.setDecision(ReviewDecision.REQUEST_INFORMATION);
            request.setReason("Motivo interno de integración");
            request.setExpectedReportVersion(cycle * 2);
            processing.review(operator, 0, member(id), request);
            var awaiting = new MapQuery(CLOSE.minLat(), CLOSE.minLon(), CLOSE.maxLat(), CLOSE.maxLon(), CLOSE.zoom(),
                    IncidentStatus.PENDING, null);
            assertThat(maps.find(reader, 0, CLOSE).totalIncidents()).isZero();
            for (UUID privileged : List.of(operator, admin)) {
                var marker = (MapFeatureDTO.IncidentFeature) maps.find(privileged, 0, awaiting).items().getFirst();
                assertThat(marker.coordinates()).isEqualTo(exact);
                assertThat(marker.coordinatePrecision()).isEqualTo("EXACT");
                assertThat(marker.canAccessPrivateDetail()).isTrue();
            }
            mvc.perform(request(CLOSE).param("status", "PENDING").header("Authorization", bearer(author)))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.totalIncidents").value(0));
            processing.respond(author, 0, member(id),
                    new InformationResponseRequest("Respuesta privada de integración", cycle * 2 + 1));
            assertThat(maps.find(reader, 0, CLOSE).totalIncidents()).isZero();
            assertThat(maps.find(author, 0, CLOSE).items()).isEmpty();
        }
        var finalReview = new ReviewRequest();
        finalReview.setDecision(ReviewDecision.valueOf(decision));
        finalReview.setExpectedReportVersion(4L);
        if (decision.equals("VALIDATE")) {
            finalReview.setCategoryId(category);
            finalReview.setExpectedIncidentVersion(4L);
        } else
            finalReview.setReason("Motivo interno de rechazo");
        processing.review(operator, 0, member(id), finalReview);
        assertThat(jdbc.queryForObject("select count(*) from report_reviews where report_id=?", Long.class, member(id)))
                .isEqualTo(3);
        assertThat(jdbc.queryForObject("select count(*) from report_information_responses where report_id=?",
                Long.class, member(id))).isEqualTo(2);
        var publicResult = maps.find(reader, 0, CLOSE);
        assertThat(publicResult.totalIncidents()).isEqualTo(decision.equals("VALIDATE") ? 1 : 0);
        if (decision.equals("VALIDATE")) {
            var marker = (MapFeatureDTO.IncidentFeature) publicResult.items().getFirst();
            assertThat(marker.coordinates()).isNotEqualTo(exact);
            assertThat(marker.coordinatePrecision()).isEqualTo("APPROXIMATE");
            assertThat(marker.canAccessPrivateDetail()).isFalse();
            assertThat(maps.find(reader, 0, PROVINCE).items()).containsExactly(marker);
            assertThat(json.writeValueAsString(publicResult)).doesNotContain("Título privado", "Descripción privada",
                    "Motivo interno", "Respuesta privada", "reviewedBy", "reporter");
            mvc.perform(get("/api/v1/incidents/" + id).header("Authorization", bearer(reader)))
                    .andExpect(status().isNotFound());
            for (String suffix : List.of("", "/attachments", "/review-outcome", "/information-responses")) {
                mvc.perform(get("/api/v1/reports/" + member(id) + suffix).header("Authorization", bearer(reader)))
                        .andExpect(status().isNotFound());
            }
        }
        if (decision.equals("VALIDATE")) {
            var own = (MapFeatureDTO.IncidentFeature) maps.find(author, 0, CLOSE).items().getFirst();
            assertThat(own.coordinates()).isEqualTo(exact);
            assertThat(own.canAccessPrivateDetail()).isFalse();
        } else {
            assertThat(maps.find(author, 0, CLOSE).items()).isEmpty();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = { "OPERATOR", "ADMIN" })
    void globalStaffSeesEveryStateWithExactCoordinatesAndCurrentDatabaseRoles(String role) throws Exception {
        UUID author = account(null), staff = account(role);
        UUID id = incident(author, 36.7213, -4.4214, "REJECTED", null);
        String token = bearer(staff);
        mvc.perform(request(CLOSE).header("Authorization", token)).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].incidentId").value(id.toString()))
                .andExpect(jsonPath("$.items[0].coordinates.latitude").value(36.7213))
                .andExpect(jsonPath("$.items[0].coordinatePrecision").value("EXACT"))
                .andExpect(jsonPath("$.items[0].canAccessPrivateDetail").value(true));
        jdbc.update("delete from user_roles where user_id=? and role_code=?", staff, role);
        mvc.perform(request(CLOSE).header("Authorization", token)).andExpect(status().isOk())
                .andExpect(jsonPath("$.totalIncidents").value(0));
        jdbc.update("insert into user_roles values (?,?)", staff, role);
        mvc.perform(request(CLOSE).header("Authorization", token)).andExpect(status().isOk())
                .andExpect(jsonPath("$.totalIncidents").value(1));
    }

    @ParameterizedTest
    @ValueSource(strings = { "TECHNICIAN", "DEPARTMENT_COORDINATOR" })
    void realDepartmentMembershipNeverGrantsGlobalVisibility(String role) {
        UUID department = UUID.randomUUID(), staff = account(null), author = account(null),
                operator = account("OPERATOR");
        jdbc.update("insert into departments(id,name,code) values(?,?,?)", department, "Map " + department,
                "M" + department.toString().replace("-", "").substring(0, 15).toUpperCase(java.util.Locale.ROOT));
        jdbc.update("insert into department_memberships values(?,?,?,?,now(),null)", UUID.randomUUID(), staff,
                department, role);
        incident(author, 36.7213, -4.4214, "REPORTED", null);
        UUID published = incident(author, 36.7214, -4.4213, "VALIDATED", null);
        validate(published, operator);
        incident(staff, 36.7213, -4.4214, "REJECTED", null);
        UUID category = jdbc.queryForObject("insert into categories(name) values(?) returning id", UUID.class,
                "Coord " + department);
        jdbc.update("update incidents set assigned_department_id=?,category_id=?,priority='HIGH',"
                + "status='ASSIGNED_TO_DEPARTMENT' where id=?", department, category, published);
        var items = maps.find(staff, 0, CLOSE).items();
        assertThat(items).hasSize(1);
        for (var item : items) {
            var marker = (MapFeatureDTO.IncidentFeature) item;
            assertThat(marker.canAccessPrivateDetail()).isEqualTo(role.equals("DEPARTMENT_COORDINATOR"));
            assertThat(marker.coordinatePrecision())
                    .isEqualTo(role.equals("DEPARTMENT_COORDINATOR") ? "EXACT" : "APPROXIMATE");
        }
        jdbc.update("update departments set active=false where id=?", department);
        var after = (MapFeatureDTO.IncidentFeature) maps.find(staff, 0, CLOSE).items().getFirst();
        assertThat(after.coordinatePrecision()).isEqualTo("APPROXIMATE");
    }

    @Test
    void exactForOwnerApproximateForOthersStableAcrossZoomAndPrivateDetailRemainsForbidden() throws Exception {
        UUID author = account(null), reader = account(null), operator = account("OPERATOR");
        UUID id = incident(author, 36.7213, -4.4214, "VALIDATED", null);
        validate(id, operator);
        var exact = (MapFeatureDTO.IncidentFeature) maps.find(author, 0, CLOSE).items().getFirst();
        var approximate = (MapFeatureDTO.IncidentFeature) maps.find(reader, 0, CLOSE).items().getFirst();
        assertThat(exact.coordinates()).isEqualTo(new MapFeatureDTO.Coordinates(36.7213, -4.4214));
        assertThat(approximate.coordinates()).isNotEqualTo(exact.coordinates());
        assertThat(approximate.coordinatePrecision()).isEqualTo("APPROXIMATE");
        assertThat(maps.find(reader, 0, CLOSE).items()).containsExactly(approximate);
        assertThat(maps.find(reader, 0, PROVINCE).items()).containsExactly(approximate);
        mvc.perform(get("/api/v1/incidents/" + id).header("Authorization", bearer(reader)))
                .andExpect(status().isNotFound());
    }

    /** Se evalúan todos los miembros sin multiplicar puntos ni divulgar las coordenadas del reporte. */
    @Test
    void mapUsesOperationalCoordinatesAndDeduplicatesValidatedMembersAndScopes() {
        UUID owner = account(null), other = account(null), operator = account("OPERATOR");
        UUID id = incident(other, 36.7213, -4.4214, "VALIDATED", null);
        UUID individual = addReport(id, owner, "REPORTED");
        jdbc.update("update reports set latitude=38,longitude=-3 where id=?", individual);
        for (String state : List.of("REPORTED", "AWAITING_INFORMATION", "REJECTED", "VALIDATED")) {
            jdbc.update("update reports set status=? where id=?", state, individual);
            var features = maps.find(owner, 0, CLOSE).items();
            assertThat(features).hasSize(1);
            var marker = (MapFeatureDTO.IncidentFeature) features.getFirst();
            assertThat(marker.coordinatePrecision()).isEqualTo(state.equals("VALIDATED") ? "EXACT" : "APPROXIMATE");
            assertThat(marker.canAccessPrivateDetail()).isFalse();
            if (state.equals("VALIDATED")) {
                assertThat(marker.coordinates()).isEqualTo(new MapFeatureDTO.Coordinates(36.7213, -4.4214));
            }
        }
        addReport(id, owner, "VALIDATED");
        addReport(id, operator, "VALIDATED");
        jdbc.update("""
                insert into incidents(id,latitude,longitude,status,created_at,updated_at,merged_into_id)
                select uuidv7(),latitude,longitude,'PENDING',now(),now(),id from incidents where id=?
                """, id);
        for (UUID actor : List.of(owner, operator)) {
            var result = maps.find(actor, 0, CLOSE);
            assertThat(result.totalIncidents()).isOne();
            assertThat(result.items()).singleElement().satisfies(
                    feature -> assertThat(((MapFeatureDTO.IncidentFeature) feature).incidentId()).isEqualTo(id));
        }
    }

    @Test
    void viewportPresenceUsesPublicPointEvenWhenOriginalIsOutsideViewport() {
        UUID author = account(null), reader = account(null), operator = account("OPERATOR");
        UUID id = incident(author, 36.7213, -4.4214, "VALIDATED", null);
        validate(id, operator);
        var point = maps.find(reader, 0, CLOSE).items().getFirst().coordinates();
        var aroundPublic = around(point.latitude(), point.longitude());
        var aroundOriginal = around(36.7213, -4.4214);
        assertThat(maps.find(reader, 0, aroundPublic).totalIncidents()).isEqualTo(1);
        assertThat(maps.find(reader, 0, aroundOriginal).totalIncidents()).isZero();
        assertThat(maps.find(author, 0, aroundOriginal).totalIncidents()).isEqualTo(1);
        assertThat(maps.find(author, 0, aroundPublic).totalIncidents()).isZero();
        // A move inside the SAME public cell must not alter any public observation.
        jdbc.update("update incidents set latitude=latitude+0.000001 where id=?", id);
        assertThat(maps.find(reader, 0, aroundPublic).items().getFirst().coordinates()).isEqualTo(point);
    }

    @Test
    void provinceIncludesOtherMunicipalitiesButExcludesNeighboursAndSea() {
        UUID author = account("OPERATOR");
        for (double[] p : new double[][] { { 36.7213, -4.4214 }, { 36.51, -4.885 }, { 36.742, -5.165 },
                { 37.019, -4.561 }, { 36.427, -5.146 }, { 36.779, -4.103 } }) {
            assertThat(inside(p[0], p[1])).as("inside %s,%s", p[0], p[1]).isTrue();
            incident(author, p[0], p[1], "REPORTED", null);
        }
        for (double[] p : new double[][] { { 37.177, -3.598 }, { 36.678, -5.445 }, { 36.68, -4.42 },
                { 37.389, -5.984 } }) {
            assertThat(inside(p[0], p[1])).as("outside %s,%s", p[0], p[1]).isFalse();
            incident(author, p[0], p[1], "REPORTED", null);
        }
        assertThat(maps.find(author, 0, PROVINCE).totalIncidents()).isEqualTo(6);
    }

    @Test
    void officialBoundaryIsInclusiveAndNearBorderPublicPointIsSafe() {
        var boundary = jdbc.queryForMap("""
                WITH v AS (SELECT map_vertices_v1() AS a), edge AS (
                  SELECT a[n] AS a, a[n+1] AS b FROM v, generate_series(1,12338) n
                  WHERE map_lat_v1(a[n]) > 37 AND (a[n] <-> a[n+1]) > 30 LIMIT 1
                ) SELECT map_lat_v1(@@ lseg(a,b)) AS lat, map_lon_v1(@@ lseg(a,b)) AS lon,
                         a[0] AS ax, a[1] AS ay, b[0] AS bx, b[1] AS by FROM edge
                """);
        double lat = ((Number) boundary.get("lat")).doubleValue(), lon = ((Number) boundary.get("lon")).doubleValue();
        assertThat(inside(lat, lon)).isTrue();
        // Opposite sides within roughly a metre of a real northern boundary segment.
        double dx = ((Number) boundary.get("bx")).doubleValue() - ((Number) boundary.get("ax")).doubleValue();
        double dy = ((Number) boundary.get("by")).doubleValue() - ((Number) boundary.get("ay")).doubleValue();
        double norm = Math.hypot(dx, dy);
        boolean left = inside(lat + dx / norm * 0.00001, lon - dy / norm * 0.0000125);
        boolean right = inside(lat - dx / norm * 0.00001, lon + dy / norm * 0.0000125);
        assertThat(left).isNotEqualTo(right);
        Boolean publicInside = jdbc.queryForObject("select map_public_point_v1(?,?) <@ map_outline_v1()", Boolean.class,
                lat, lon);
        assertThat(publicInside).isTrue();
        UUID author = account(null), reader = account(null), operator = account("OPERATOR");
        UUID id = incident(author, lat, lon, "VALIDATED", null);
        validate(id, operator);
        assertThat(maps.find(reader, 0, PROVINCE).totalIncidents()).isEqualTo(1);
    }

    @Test
    void clusteringSplitsCountsOnlyAuthorizedRowsAndAppliesFiltersBeforeGrouping() {
        UUID author = account(null), reader = account(null), operator = account("OPERATOR"),
                category = UUID.randomUUID();
        jdbc.update("insert into categories(id,name) values(?,?)", category, "Map " + category);
        for (int n = 0; n < 3; n++) {
            UUID id = incident(author, 36.7213 + n * 0.0001, -4.4214, "VALIDATED", category);
            validate(id, operator);
        }
        UUID closed = incident(author, 36.7213, -4.4214, "REPORTED", null);
        setOperationalStatus(closed, IncidentStatus.CLOSED);
        validate(closed, operator);
        incident(author, 36.7213, -4.4214, "REJECTED", null);
        var low = maps.find(reader, 0, PROVINCE);
        assertThat(low.count()).isEqualTo(1);
        assertThat(low.totalIncidents()).isEqualTo(4);
        assertThat(((MapFeatureDTO.ClusterFeature) low.items().getFirst()).incidentCount()).isEqualTo(4);
        assertThat(maps.find(reader, 0, PROVINCE)).isEqualTo(low);
        assertThat(maps.find(reader, 0, CLOSE).count()).isEqualTo(4);
        assertThat(maps.find(reader, 0, CLOSE).items()).extracting((MapFeatureDTO feature) -> feature.coordinates())
                .contains(low.items().getFirst().coordinates());
        int previousCount = 0;
        for (int zoom : new int[] { 8, 12, 15, 17, 18 }) {
            var step = maps.find(reader, 0,
                    new MapQuery(CLOSE.minLat(), CLOSE.minLon(), CLOSE.maxLat(), CLOSE.maxLon(), zoom, null, null));
            assertThat(step.totalIncidents()).isEqualTo(4);
            assertThat(step.count()).isGreaterThanOrEqualTo(previousCount);
            previousCount = step.count();
        }
        var filtered = maps.find(reader, 0, new MapQuery(36, -6, 38, -3, 8, IncidentStatus.PENDING, category));
        assertThat(filtered.totalIncidents()).isEqualTo(3);
        assertThat(maps.find(reader, 0, new MapQuery(36, -6, 38, -3, 8, null, UUID.randomUUID())).totalIncidents())
                .isZero();
    }

    @Test
    void rejectsInvalidMissingDuplicatedAndUnagreedParameters() throws Exception {
        String token = bearer(account(null));
        mvc.perform(get(URL).header("Authorization", token)).andExpect(status().isBadRequest());
        for (String suffix : List.of("&userId=" + UUID.randomUUID(), "&zoom=9", "&priority=HIGH", "&status=",
                "&status=BOGUS", "&categoryId=wrong", "&categoryId=1-1-1-1-1")) {
            mvc.perform(get(URL + "?minLat=36&minLon=-6&maxLat=38&maxLon=-3&zoom=8" + suffix).header("Authorization",
                    token)).andExpect(status().isBadRequest());
        }
        for (String min : List.of("NaN", "Infinity", "-Infinity", "39", "hello")) {
            mvc.perform(get(URL + "?minLat=" + min + "&minLon=-6&maxLat=38&maxLon=-3&zoom=8").header("Authorization",
                    token)).andExpect(status().isBadRequest());
        }
        mvc.perform(get(URL + "?minLat=36&minLon=-6&maxLat=38&maxLon=-3&zoom=23").header("Authorization", token))
                .andExpect(status().isBadRequest());
    }

    @Test
    void tooManyIndividualFeaturesFailsWithoutPartialTotalsButLowZoomCountsAll() throws Exception {
        UUID author = account("OPERATOR");
        jdbc.update("""
                with parents as (
                  insert into incidents(id,latitude,longitude,status,created_at,updated_at)
                  select gen_random_uuid(),36.7213,-4.4214,'PENDING',now(),now() from generate_series(1,1001)
                  returning id,latitude,longitude)
                insert into reports(id,incident_id,reporter_user_id,title,description,latitude,longitude,status,
                                    created_at,associated_at,updated_at)
                select gen_random_uuid(),id,?,'Título privado','Descripción privada',latitude,longitude,'REPORTED',
                       now(),now(),now() from parents
                """, author);
        mvc.perform(request(CLOSE).header("Authorization", bearer(author))).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("MAP_RESULT_LIMIT")).andExpect(jsonPath("$.items").doesNotExist());
        assertThat(maps.find(author, 0, PROVINCE).totalIncidents()).isEqualTo(1001);
    }

    @Test
    void jsonVariantsOmitPrivateFieldsOverHttp() throws Exception {
        UUID author = account(null), reader = account(null), operator = account("OPERATOR");
        UUID id = incident(author, 36.7213, -4.4214, "VALIDATED", null);
        validate(id, operator);
        var marker = mvc.perform(request(CLOSE).header("Authorization", bearer(reader))).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.items[0].type").value("INCIDENT"))
                .andExpect(jsonPath("$.items[0].title").value("Incidencia " + id))
                .andExpect(jsonPath("$.items[0].category").doesNotExist())
                .andExpect(jsonPath("$.items[0].priority").doesNotExist())
                .andExpect(jsonPath("$.items[0].clusterId").doesNotExist())
                .andExpect(jsonPath("$.items[0].createdAt").exists()).andReturn().getResponse().getContentAsString();
        assertThat(marker).doesNotContain("Título privado", "Descripción privada", "reporter", "email",
                "accuracyMeters");
        UUID second = incident(author, 36.7214, -4.4213, "VALIDATED", null);
        validate(second, operator);
        var cluster = mvc.perform(request(PROVINCE).header("Authorization", bearer(reader))).andExpect(status().isOk())
                .andExpect(jsonPath("$.count").value(1)).andExpect(jsonPath("$.totalIncidents").value(2))
                .andExpect(jsonPath("$.items[0].type").value("CLUSTER"))
                .andExpect(jsonPath("$.items[0].incidentCount").value(2))
                .andExpect(jsonPath("$.items[0].incidentId").doesNotExist())
                .andExpect(jsonPath("$.items[0].coordinatePrecision").doesNotExist()).andReturn().getResponse()
                .getContentAsString();
        // Capture actual HTTP over the running server as well as asserting MockMvc
        // serialization.
        // Restrict the first response by deleting the second synthetic fixture before
        // recapturing.
        var clusterHttp = http(reader, PROVINCE);
        assertThat(json.readTree(clusterHttp)).isEqualTo(json.readTree(cluster));
        jdbc.update("delete from report_reviews where report_id=?", member(second));
        jdbc.update("delete from reports where incident_id=?", second);
        jdbc.update("delete from incidents where id=?", second);
        var markerHttp = http(reader, CLOSE);
        assertThat(json.readTree(markerHttp)).isEqualTo(json.readTree(marker));

        // Solo el reloj y el UUID dependen de la ejecución. El resto se comparte con los dobles de k6.
        for (var entry : java.util.Map.of("maps-incident", markerHttp, "maps-owner", http(author, CLOSE)).entrySet()) {
            var example = json.readTree(java.nio.file.Files.readString(
                    java.nio.file.Path.of("../k6/fixtures", entry.getKey() + ".json")));
            var item = (tools.jackson.databind.node.ObjectNode) example.at("/items/0");
            item.put("incidentId", id.toString()).put("title", "Incidencia " + id);
            var actual = json.readTree(entry.getValue());
            item.put("createdAt", actual.at("/items/0/createdAt").asString());
            assertThat(actual).isEqualTo(example);
        }
    }

    @Test
    void mapHasOnlyTheIndexOfTheSpatialPredicate() {
        assertThat(jdbc.queryForObject("select count(*) from flyway_schema_history " + "where success and version='1'",
                Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForList("select indexname from pg_indexes where indexname like 'maps_%'", String.class))
                .containsExactly("maps_exact_location_idx");
    }

    @Test
    void installationPreservesImportedDataAndWorksOutsideItsSchemaSearchPath() {
        // Una segunda instalación completa necesita otra base: cartografia tiene nombre
        // fijo.
        jdbc.execute("create database maps_schema_regression");
        String url = POSTGRES.getJdbcUrl().replace("/" + POSTGRES.getDatabaseName(), "/maps_schema_regression");
        var isolated = new JdbcTemplate(
                new DriverManagerDataSource(url, POSTGRES.getUsername(), POSTGRES.getPassword()));
        try {
            var config = org.flywaydb.core.Flyway.configure()
                    .dataSource(url, POSTGRES.getUsername(), POSTGRES.getPassword()).schemas("map_isolated")
                    .defaultSchema("map_isolated");
            var migration = config.load();
            assertThat(migration.migrate().migrationsExecuted).isOne();
            UUID author = UUID.randomUUID(), id = UUID.randomUUID();
            isolated.update(
                    "insert into map_isolated.users(id,display_name,email,password_hash,created_at,updated_at) "
                            + "values (?,'Usuario sintético','map-schema@example.test',repeat('x',60),now(),now())",
                    author);
            isolated.update("insert into map_isolated.incidents(id,latitude,longitude,status,created_at,updated_at) "
                    + "values (?,36.7213,-4.4214,'PENDING',now(),now())", id);
            assertThat(migration.migrate().migrationsExecuted).isZero();
            migration.validate();
            isolated.execute("reindex index map_isolated.maps_exact_location_idx");
            assertThat(isolated.queryForObject("select to_regclass('map_isolated.maps_public_location_idx') is null",
                    Boolean.class)).isTrue();
            assertThat(isolated.queryForList("select version from map_isolated.flyway_schema_history "
                    + "where success and version is not null order by installed_rank", String.class))
                            .containsExactlyElementsOf(PostgisDePruebas.MIGRACIONES);
            assertThat(
                    isolated.queryForObject("select latitude from map_isolated.incidents where id=?", Double.class, id))
                            .isEqualTo(36.7213);
            assertThat(isolated.queryForObject("select map_isolated.map_in_malaga_v1(36.7213,-4.4214)", Boolean.class))
                    .isTrue();
            assertThat(isolated.queryForObject(
                    "select map_isolated.map_public_point_v1(36.7213,-4.4214) " + "<@ map_isolated.map_outline_v1()",
                    Boolean.class)).isTrue();
        } finally {
            jdbc.execute("drop database maps_schema_regression with (force)");
        }
    }

    @Test
    void coastUsesOneStableBoundaryPointForThePublicCell() {
        var point = jdbc.queryForMap("""
                WITH v AS (SELECT unnest(map_vertices_v1()) AS p), coast AS (
                  SELECT p FROM v WHERE map_lat_v1(p) BETWEEN 36.65 AND 36.75
                    AND map_lon_v1(p) BETWEEN -4.6 AND -4.4
                    AND NOT (point((floor(p[0]/100)+0.5)*100,(floor(p[1]/100)+0.5)*100) <@ map_outline_v1())
                  LIMIT 1
                ), public AS (
                  SELECT p, map_public_point_v1(map_lat_v1(p),map_lon_v1(p)) AS q FROM coast
                ) SELECT q <@ map_outline_v1() AS inside, p <-> q AS distance,
                         q ~= map_public_point_v1(map_lat_v1(p),map_lon_v1(p)) AS stable FROM public
                """);
        assertThat(point.get("inside")).isEqualTo(true);
        assertThat(point.get("stable")).isEqualTo(true);
        assertThat(((Number) point.get("distance")).doubleValue()).isLessThan(142);
    }

    @Test
    void optionalCategoryAndPriorityAreMinimalAndRateLimitHasRetryAfter() throws Exception {
        UUID actor = account("ADMIN"), category = UUID.randomUUID();
        jdbc.update("insert into categories(id,name) values(?,?)", category, "Map " + category);
        UUID id = incident(actor, 36.7213, -4.4214, "REPORTED", category);
        jdbc.update("update incidents set priority='HIGH' where id=?", id);
        String token = bearer(actor);
        mvc.perform(request(CLOSE).header("Authorization", token)).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].category.id").value(category.toString()))
                .andExpect(jsonPath("$.items[0].category.name").value("Map " + category))
                .andExpect(jsonPath("$.items[0].category.description").doesNotExist())
                .andExpect(jsonPath("$.items[0].priority").value("HIGH"));
        boolean limited = false;
        for (int n = 0; n < 100; n++) {
            var response = mvc.perform(request(CLOSE).header("Authorization", token)).andReturn().getResponse();
            if (response.getStatus() == 429) {
                assertThat(response.getHeader("Retry-After")).isNotBlank();
                assertThat(response.getContentType()).startsWith("application/problem+json");
                assertThat(response.getContentAsString()).contains("RATE_LIMITED");
                limited = true;
                break;
            }
            assertThat(response.getStatus()).isEqualTo(200);
        }
        assertThat(limited).isTrue();
    }

    private UUID account(String globalRole) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                insert into users(id,display_name,email,password_hash,email_verified,created_at,updated_at)
                values(?,'Usuario sintético',?, ?,true,now(),now())
                """, id, id + "@example.org", "x".repeat(60));
        jdbc.update("insert into user_roles values (?,'CITIZEN')", id);
        if (globalRole != null)
            jdbc.update("insert into user_roles values (?,?)", id, globalRole);
        return id;
    }

    private UUID incident(UUID owner, double lat, double lon, String state, UUID category) {
        UUID id = UUID.randomUUID();
        jdbc.update("insert into incidents(id,latitude,longitude,status,category_id,created_at,updated_at) "
                + "values(?,?,?,'PENDING',?,now(),now())", id, lat, lon, category);
        addReport(id, owner, state);
        return id;
    }

    /** Construye un expediente histórico con departamento, categoría y fechas coherentes. */
    private void setOperationalStatus(UUID id, IncidentStatus status) {
        UUID department = jdbc.queryForObject("insert into departments(name,code) values(?,?) returning id", UUID.class,
                "Unidad " + id, "M" + id.toString().substring(0, 8).toUpperCase(java.util.Locale.ROOT));
        UUID category = jdbc.queryForObject("insert into categories(name) values(?) returning id", UUID.class,
                "Categoría " + id);
        jdbc.update("""
                update incidents set category_id=?, assigned_department_id=?, priority='HIGH', status=?,
                       updated_at=now(), resolved_at=now(), closed_at=case when ? then now() end where id=?
                """, category, department, status.name(), status == IncidentStatus.CLOSED, id);
    }

    private UUID addReport(UUID id, UUID owner, String status) {
        return jdbc.queryForObject("""
                insert into reports(id,incident_id,reporter_user_id,title,description,latitude,longitude,status,
                                    created_at,associated_at,updated_at)
                select gen_random_uuid(),id,?,'Título privado','Descripción privada',latitude,longitude,?,
                       now(),now(),now() from incidents where id=? returning id
                """, UUID.class, owner, status, id);
    }

    private UUID member(UUID id) {
        return jdbc.queryForObject("select id from reports where incident_id=?", UUID.class, id);
    }

    private void validate(UUID id, UUID operator) {
        UUID report = member(id);
        jdbc.update("update reports set status='VALIDATED' where id=?", report);
        jdbc.update(
                "insert into report_reviews(id,report_id,reviewed_by_user_id,decision,reviewed_at,resulting_status) "
                        + "values(gen_random_uuid(),?,?,'VALIDATE',now(),'VALIDATED')",
                report, operator);
    }

    private String bearer(UUID id) {
        Instant now = Instant.now();
        var claims = JwtClaimsSet.builder().issuer("urbanpulse-tests").subject(id.toString()).issuedAt(now)
                .expiresAt(now.plusSeconds(300)).claim("ver", 0L).claim("roles", List.of("ADMIN")).build(); // deliberately
                                                                                                            // untrusted
                                                                                                            // claim
        return "Bearer " + encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims))
                .getTokenValue();
    }

    private String http(UUID actor, MapQuery q) throws Exception {
        var uri = java.net.URI.create("http://127.0.0.1:" + port + URL + "?minLat=" + q.minLat() + "&minLon="
                + q.minLon() + "&maxLat=" + q.maxLat() + "&maxLon=" + q.maxLon() + "&zoom=" + q.zoom());
        try (var client = java.net.http.HttpClient.newHttpClient()) {
            var response = client.send(
                    java.net.http.HttpRequest.newBuilder(uri).header("Authorization", bearer(actor)).GET().build(),
                    java.net.http.HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).isEqualTo(200);
            assertThat(response.headers().firstValue("Cache-Control")).contains("no-store");
            return response.body();
        }
    }

    private MockHttpServletRequestBuilder request(MapQuery q) {
        return get(URL).param("minLat", Double.toString(q.minLat())).param("minLon", Double.toString(q.minLon()))
                .param("maxLat", Double.toString(q.maxLat())).param("maxLon", Double.toString(q.maxLon()))
                .param("zoom", Integer.toString(q.zoom()));
    }

    private MapQuery around(double lat, double lon) {
        return new MapQuery(lat - 0.0000001, lon - 0.0000001, lat + 0.0000001, lon + 0.0000001, 18, null, null);
    }

    private boolean inside(double lat, double lon) {
        return Boolean.TRUE.equals(jdbc.queryForObject("select map_in_malaga_v1(?,?)", Boolean.class, lat, lon));
    }
}
