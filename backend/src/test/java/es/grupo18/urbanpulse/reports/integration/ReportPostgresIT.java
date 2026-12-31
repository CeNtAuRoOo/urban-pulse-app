package es.grupo18.urbanpulse.reports.integration;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import jakarta.persistence.EntityManager;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import es.grupo18.urbanpulse.auth.dto.RegisterRequest;
import es.grupo18.urbanpulse.auth.dto.TokenDTO;
import es.grupo18.urbanpulse.auth.service.AuthService;
import es.grupo18.urbanpulse.auth.service.EmailVerificationCleanup;
import es.grupo18.urbanpulse.identity.model.User;
import es.grupo18.urbanpulse.incidents.dto.CoordinatesDTO;
import es.grupo18.urbanpulse.incidents.model.IncidentPriority;
import es.grupo18.urbanpulse.processing.model.PriorityDecision;
import es.grupo18.urbanpulse.processing.model.PrioritySource;
import es.grupo18.urbanpulse.processing.model.ReportReview;
import es.grupo18.urbanpulse.processing.model.ReportStatusChange;
import es.grupo18.urbanpulse.processing.model.ReviewDecision;
import es.grupo18.urbanpulse.processing.repository.PriorityDecisionRepository;
import es.grupo18.urbanpulse.processing.repository.ReportReviewRepository;
import es.grupo18.urbanpulse.processing.repository.ReportStatusChangeRepository;
import es.grupo18.urbanpulse.reports.api.ReportETags;
import es.grupo18.urbanpulse.reports.dto.CreateReportRequest;
import es.grupo18.urbanpulse.reports.dto.ReportDTO;
import es.grupo18.urbanpulse.reports.dto.UpdateReportRequest;
import es.grupo18.urbanpulse.reports.model.Report;
import es.grupo18.urbanpulse.reports.model.ReportStatus;
import es.grupo18.urbanpulse.reports.repository.ReportRepository;
import es.grupo18.urbanpulse.reports.service.ReportService;
import es.grupo18.urbanpulse.shared.error.ApiException;
import es.grupo18.urbanpulse.shared.mail.EmailSender;
import es.grupo18.urbanpulse.support.PageStatements;
import es.grupo18.urbanpulse.support.PostgisDePruebas;

import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.Mockito.when;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@TestPropertySource(locations = "classpath:application-test.properties", properties = PageStatements.PROPERTY)
@Testcontainers
@DirtiesContext
class ReportPostgresIT {
    @Container
    static final PostgreSQLContainer POSTGRES = PostgisDePruebas.nuevo();

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        r.add("spring.datasource.username", POSTGRES::getUsername);
        r.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Value("${local.server.port}")
    int port;
    @Autowired
    ReportService service;
    @Autowired
    ReportRepository reports;
    @Autowired
    ReportStatusChangeRepository transitions;
    @Autowired
    ReportReviewRepository reviews;
    @Autowired
    PriorityDecisionRepository priorities;
    @Autowired
    AuthService auth;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    MockMvc mvc;
    @Autowired
    JsonMapper json;
    @Autowired
    EntityManager em;
    @Autowired
    PlatformTransactionManager transactions;
    @Autowired
    EmailVerificationCleanup cleanup;
    @MockitoBean
    EmailSender emailSender;
    @MockitoBean
    Clock clock;
    private static final String URL = "/api/v1/reports";
    private static final String BODY = """
            {"title":"  Bache grande  ","description":"  Pavimento deteriorado  ",
             "coordinates":{"latitude":36.7,"longitude":-4.4}}
            """;

    @BeforeEach
    void isolateReportFixtures() {
        // A stable instant keeps JWT and audit assertions independent of
        // host/VM clock corrections while retaining current-date SQL fixtures.
        when(clock.instant()).thenReturn(Instant.now());
        when(clock.getZone()).thenReturn(ZoneOffset.UTC);
        jdbc.execute(
                "truncate incident_comments, work_evidence, assignments, department_referrals, incident_status_changes, report_information_responses, attachments, report_status_changes, report_reviews, priority_decisions, reports, incidents, audit_outbox");
    }

    @Test
    void routedExampleUsesTheRealDtoAndPublishedDepartmentSummary() throws Exception {
        var fixture = java.nio.file.Files.readString(java.nio.file.Path.of("../k6/fixtures/report-routed.json"));
        var dto = json.readValue(fixture, es.grupo18.urbanpulse.reports.dto.ReportDTO.class);
        assertThat(dto.assignedDepartment().code()).isEqualTo("K6_PARQ");
        assertThat(json.readTree(json.writeValueAsBytes(dto))).isEqualTo(json.readTree(fixture));
    }

    @Test
    void etagTracksChangesToProjectedResources() throws Exception {
        var owner = account(null);
        var admin = account("ADMIN");
        var categoryResponse = mvc
                .perform(post("/api/v1/categories").header("Authorization", bearer(admin)).contentType(APPLICATION_JSON)
                        .content("{\"name\":\"Categoría " + UUID.randomUUID() + "\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse();
        UUID category = UUID.fromString(json.readTree(categoryResponse.getContentAsString()).get("id").asString());
        var report = service.create(owner.user().id(), 0, new CreateReportRequest("Aviso válido",
                "Descripción del aviso", new CoordinatesDTO(0.0, 0.0, null), category));
        String path = URL + "/" + report.reportId();
        var before = mvc.perform(get(path).header("Authorization", bearer(owner))).andExpect(status().isOk())
                .andReturn().getResponse();
        mvc.perform(patch("/api/v1/users/me").header("Authorization", bearer(owner)).contentType(APPLICATION_JSON)
                .content("{\"displayName\":\"Nombre actualizado\"}")).andExpect(status().isOk());
        var renamed = mvc.perform(get(path).header("Authorization", bearer(owner))).andExpect(status().isOk())
                .andExpect(jsonPath("$.reporter.displayName").value("Nombre actualizado")).andReturn().getResponse();
        mvc.perform(
                patch("/api/v1/categories/" + category).header("Authorization", bearer(admin))
                        .contentType(APPLICATION_JSON)
                        .content("{\"name\":\"Renombrada " + category
                                + "\",\"description\":\"Descripción nueva\",\"active\":false}"))
                .andExpect(status().isOk());
        var recategorized = mvc.perform(get(path).header("Authorization", bearer(owner))).andExpect(status().isOk())
                .andExpect(jsonPath("$.category.active").value(false)).andReturn().getResponse();
        org.assertj.core.api.SoftAssertions.assertSoftly(check -> {
            check.assertThat(renamed.getContentAsByteArray()).isNotEqualTo(before.getContentAsByteArray());
            check.assertThat(renamed.getHeader("ETag")).isNotEqualTo(before.getHeader("ETag"));
            check.assertThat(recategorized.getContentAsByteArray()).isNotEqualTo(renamed.getContentAsByteArray());
            check.assertThat(recategorized.getHeader("ETag")).isNotEqualTo(renamed.getHeader("ETag"));
        });
        for (String oldTag : List.of(before.getHeader("ETag"), renamed.getHeader("ETag"))) {
            mvc.perform(patch(path).header("Authorization", bearer(owner)).header("If-Match", oldTag)
                    .contentType(APPLICATION_JSON).content("{\"title\":\"Otro título\"}"))
                    .andExpect(status().isPreconditionFailed());
        }
        mvc.perform(patch("/api/v1/users/me").header("Authorization", bearer(owner)).contentType(APPLICATION_JSON)
                .content("{\"displayName\":\"Nombre actualizado\"}")).andExpect(status().isOk());
        mvc.perform(get(path).header("Authorization", bearer(owner))).andExpect(status().isOk())
                .andExpect(header().string("ETag", recategorized.getHeader("ETag")));
        mvc.perform(
                patch(path).header("Authorization", bearer(owner)).header("If-Match", recategorized.getHeader("ETag"))
                        .contentType(APPLICATION_JSON).content("{\"title\":\"Aviso válido\"}"))
                .andExpect(status().isOk()).andExpect(header().string("ETag", recategorized.getHeader("ETag")));
        assertThat(service.get(owner.user().id(), 0, report.reportId()).version()).isZero();
    }

    @Test
    void reportBodiesAcceptUnicodeAtTheByteLimitAndRejectExcess() throws Exception {
        var owner = account(null);
        String unicodeBody = BODY.replace("Pavimento deteriorado", "🚦".repeat(5000));
        int bytes = unicodeBody.getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
        String boundary = unicodeBody + " ".repeat(65_536 - bytes);
        var created = mvc.perform(
                post(URL).header("Authorization", bearer(owner)).contentType(APPLICATION_JSON).content(boundary))
                .andExpect(status().isCreated()).andReturn().getResponse();
        String path = created.getHeader("Location");
        String escaped = "{\"description\":\"" + "\\uD83D\\uDEA6".repeat(5000) + "\"}";
        mvc.perform(patch(path).header("Authorization", bearer(owner)).header("If-Match", created.getHeader("ETag"))
                .contentType(APPLICATION_JSON).content(escaped)).andExpect(status().isOk());
        String patchBody = "{\"title\":\"Bache grande\"}";
        patchBody += " ".repeat(65_536 - patchBody.length());
        mvc.perform(patch(path).header("Authorization", bearer(owner)).header("If-Match", created.getHeader("ETag"))
                .contentType(APPLICATION_JSON).content(patchBody)).andExpect(status().isOk());
        mvc.perform(patch(path).header("Authorization", bearer(owner)).header("If-Match", created.getHeader("ETag"))
                .contentType(APPLICATION_JSON).content(patchBody + " ")).andExpect(status().is(413))
                .andExpect(jsonPath("$.code").value("PAYLOAD_TOO_LARGE"));
        mvc.perform(
                post(URL).header("Authorization", bearer(owner)).contentType(APPLICATION_JSON).content(boundary + " "))
                .andExpect(status().is(413));
    }

    @Test
    void realHttpChunkedBodyCannotBypassLimit() throws Exception {
        var owner = account(null);
        String body = BODY + " ".repeat(65_536);
        try (var client = java.net.http.HttpClient.newHttpClient()) {
            var request = java.net.http.HttpRequest.newBuilder(java.net.URI.create("http://localhost:" + port + URL))
                    .header("Authorization", bearer(owner)).header("Content-Type", "application/json")
                    .POST(java.net.http.HttpRequest.BodyPublishers.ofInputStream(() -> new java.io.ByteArrayInputStream(
                            body.getBytes(java.nio.charset.StandardCharsets.UTF_8))))
                    .build();
            var response = client.send(request, java.net.http.HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).isEqualTo(413);
            assertThat(json.readTree(response.body()).get("code").asString()).isEqualTo("PAYLOAD_TOO_LARGE");
        }
        assertThat(service.mine(owner.user().id(), 0, null, 20).data()).isEmpty();
    }

    @Test
    void createDetailAndPatchExposeOnlyRealDataAndAtomicHistory() throws Exception {
        var owner = account(null);
        var response = mvc
                .perform(post(URL).header("Authorization", bearer(owner)).contentType(APPLICATION_JSON).content(BODY))
                .andExpect(status().isCreated()).andExpect(header().exists("ETag"))
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(jsonPath("$.title").value("Bache grande"))
                .andExpect(jsonPath("$.reporter.id").value(owner.user().id().toString()))
                .andExpect(jsonPath("$.reporter.email").doesNotExist())
                .andExpect(jsonPath("$.reporter.roles").doesNotExist()).andExpect(jsonPath("$.category").doesNotExist())
                .andExpect(jsonPath("$.priority").doesNotExist())
                .andExpect(jsonPath("$.attachmentCount").doesNotExist())
                .andExpect(jsonPath("$.contextStatus").doesNotExist())
                .andExpect(jsonPath("$.location.geocodingStatus").doesNotExist()).andReturn().getResponse();
        String location = response.getHeader("Location");
        UUID id = UUID.fromString(json.readTree(response.getContentAsString()).get("reportId").asString());
        assertThat(id.version()).isEqualTo(7);
        UUID parent = UUID.fromString(json.readTree(response.getContentAsString()).get("incidentId").asString());
        assertThat(parent).isNotEqualTo(id);
        assertThat(parent.version()).isEqualTo(7);
        assertThat(jdbc.queryForObject("select status from incidents where id=?", String.class, parent))
                .isEqualTo("PENDING");
        String initialTag = response.getHeader("ETag");
        assertThat(initialTag).isEqualTo("\"sha256-"
                + java.util.HexFormat.of().formatHex(
                        java.security.MessageDigest.getInstance("SHA-256").digest(response.getContentAsByteArray()))
                + "\"");
        mvc.perform(get(location).header("Authorization", bearer(owner))).andExpect(status().isOk())
                .andExpect(header().string("ETag", initialTag));
        mvc.perform(get(location).header("Authorization", bearer(owner)).header("If-None-Match", initialTag))
                .andExpect(status().isNotModified()).andExpect(header().string("ETag", initialTag))
                .andExpect(header().string("Cache-Control", "no-store")).andExpect(
                        org.springframework.test.web.servlet.result.MockMvcResultMatchers.content().bytes(new byte[0]));
        mvc.perform(get(location).header("Authorization", bearer(owner)).header("If-None-Match", "\"other\""))
                .andExpect(status().isOk()).andExpect(header().string("ETag", initialTag));
        mvc.perform(get(location).header("Authorization", bearer(owner)).accept("application/json;charset=UTF-16"))
                .andExpect(status().isNotAcceptable());
        var corrected = mvc
                .perform(patch(location).header("Authorization", bearer(owner)).header("If-Match", initialTag)
                        .contentType(APPLICATION_JSON).content("{\"title\":\"Bache corregido\"}"))
                .andExpect(status().isOk()).andReturn().getResponse();
        String updatedTag = corrected.getHeader("ETag");
        mvc.perform(get(location).header("Authorization", bearer(owner)).header("If-None-Match", initialTag))
                .andExpect(status().isOk()).andExpect(header().string("ETag", updatedTag));
        mvc.perform(get(location).header("Authorization", "Bearer invalid").header("If-None-Match", updatedTag))
                .andExpect(status().isUnauthorized());
        assertThat(updatedTag).isNotEqualTo(initialTag);
        mvc.perform(patch(location).header("Authorization", bearer(owner)).header("If-Match", initialTag)
                .contentType(APPLICATION_JSON).content("{\"title\":\"Bache corregido\"}"))
                .andExpect(status().isPreconditionFailed());
        mvc.perform(patch(location).header("Authorization", bearer(owner)).header("If-Match", updatedTag)
                .contentType(APPLICATION_JSON).content("{\"title\":\" Bache corregido \"}")).andExpect(status().isOk())
                .andExpect(header().string("ETag", updatedTag));
        assertThat(reportActions(id)).containsExactly("REPORT_CREATED", "REPORT_UPDATED");
        assertThat(count("report_status_changes", "report_id", id)).isZero();
        assertThat(count("report_reviews", "report_id", id)).isZero();
        assertThat(count("priority_decisions", "incident_id", parent)).isZero();
        assertThat(jdbc.queryForList("select version from flyway_schema_history where success order by installed_rank",
                String.class)).containsExactlyElementsOf(PostgisDePruebas.MIGRACIONES);
    }

    @Test
    void categoryNullOmissionInactiveHistoricalAndReplacementCoordinates() throws Exception {
        var owner = account(null);
        UUID category = jdbc.queryForObject("insert into categories(name) values (?) returning id", UUID.class,
                UUID.randomUUID().toString());
        var created = service.create(owner.user().id(), 0, new CreateReportRequest("Aviso válido",
                "Descripción del aviso", new CoordinatesDTO(0.0, 0.0, 5.0), category));
        jdbc.update("update categories set active=false where id=?", category);
        var patch = new UpdateReportRequest();
        patch.setTitle("Otro título");
        assertThat(service.patch(owner.user().id(), 0, created.reportId(), tag(owner, created.reportId()), patch)
                .category().active()).isFalse();
        patch.setCategoryId(category);
        assertThatThrownBy(
                () -> service.patch(owner.user().id(), 0, created.reportId(), tag(owner, created.reportId()), patch))
                        .isInstanceOf(ApiException.class);
        mvc.perform(patch(URL + "/" + created.reportId()).header("Authorization", bearer(owner))
                .header("If-Match", tag(owner, created.reportId())).contentType(APPLICATION_JSON)
                .content("{\"categoryId\":null,\"coordinates\":{\"latitude\":90,\"longitude\":-180}}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.category").doesNotExist())
                .andExpect(jsonPath("$.location.coordinates.accuracyMeters").doesNotExist());
        assertThat(jdbc.queryForObject("select latitude from incidents where id=?", Double.class, created.incidentId()))
                .isZero();
        assertThat(
                jdbc.queryForObject("select longitude from incidents where id=?", Double.class, created.incidentId()))
                        .isZero();
        for (UUID invalid : List.of(category, UUID.randomUUID())) {
            assertThatThrownBy(
                    () -> service
                            .create(owner.user().id(), 0,
                                    new CreateReportRequest("Aviso válido", "Descripción del aviso",
                                            new CoordinatesDTO(0.0, 0.0, null), invalid)))
                                                    .isInstanceOf(ApiException.class);
        }
    }

    @Test
    void securityRealJwtOwnershipAndDepartmentRolesNeverGrantGlobalAccess() throws Exception {
        var owner = account(null);
        var other = account(null);
        var report = create(owner);
        String path = URL + "/" + report.reportId();
        mvc.perform(get(path)).andExpect(status().isUnauthorized());
        mvc.perform(get(URL).header("Authorization", bearer(owner))).andExpect(status().isForbidden());
        for (String role : List.of("TECHNICIAN", "DEPARTMENT_COORDINATOR")) {
            UUID department = jdbc.queryForObject("insert into departments(name,code) values (?,?) returning id",
                    UUID.class, UUID.randomUUID().toString(),
                    "D" + UUID.randomUUID().toString().substring(0, 10).toUpperCase());
            jdbc.update(
                    "insert into department_memberships(id,user_id,department_id,role_code,joined_at) values (uuidv7(),?,?,?,now())",
                    other.user().id(), department, role);
        }
        mvc.perform(get(path).header("Authorization", bearer(other))).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("REPORT_NOT_FOUND"));
        mvc.perform(patch(path).header("Authorization", bearer(other)).contentType(APPLICATION_JSON)
                .content("{\"title\":\"Cambio ajeno\"}")).andExpect(status().isNotFound());
        mvc.perform(get(URL).header("Authorization", bearer(other))).andExpect(status().isForbidden());
        mvc.perform(get(URL + "/mine").header("Authorization", bearer(other))).andExpect(status().isOk())
                .andExpect(jsonPath("$.data").isEmpty()).andExpect(jsonPath("$.pagination.totalItems").doesNotExist())
                .andExpect(jsonPath("$.pagination.nextCursor").value(org.hamcrest.Matchers.nullValue()));
        for (String role : List.of("OPERATOR", "ADMIN")) {
            var staff = account(role);
            mvc.perform(get(path).header("Authorization", bearer(staff))).andExpect(status().isOk());
            mvc.perform(get(URL).header("Authorization", bearer(staff))).andExpect(status().isOk());
            assertThat(service.patch(staff.user().id(), 0, report.reportId(), tag(staff, report.reportId()),
                    patchTitle("Edición " + role)).title()).contains(role);
            report = service.get(owner.user().id(), 0, report.reportId());
        }
        jdbc.update("update users set email_verified=false where id=?", owner.user().id());
        mvc.perform(get(path).header("Authorization", bearer(owner))).andExpect(status().isForbidden());
        jdbc.update("update users set email_verified=true, active=false where id=?", owner.user().id());
        mvc.perform(get(path).header("Authorization", bearer(owner))).andExpect(status().isUnauthorized());
        assertThatThrownBy(() -> service.get(owner.user().id(), 0, reportId(path))).isInstanceOf(ApiException.class);
    }

    @Test
    void preconditionsStateAndMalformedHeadersHaveDocumentedStatuses() throws Exception {
        var owner = account(null);
        var report = create(owner);
        String path = URL + "/" + report.reportId();
        mvc.perform(patch(path).header("Authorization", bearer(owner)).contentType(APPLICATION_JSON)
                .content("{\"title\":\"Cambio válido\"}")).andExpect(status().is(428));
        for (String tag : List.of("*", "W/\"0\"", "0", "\"0\",\"1\"", "\"9223372036854775808\"")) {
            mvc.perform(patch(path).header("Authorization", bearer(owner)).header("If-Match", tag)
                    .contentType(APPLICATION_JSON).content("{\"title\":\"Cambio válido\"}"))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_IF_MATCH"));
        }
        mvc.perform(patch(path).header("Authorization", bearer(owner))
                .header("If-Match", "\"sha256-" + "0".repeat(64) + "\"").contentType(APPLICATION_JSON)
                .content("{\"title\":\"Cambio válido\"}")).andExpect(status().isPreconditionFailed());
        String currentTag = tag(owner, report.reportId());
        mvc.perform(patch(path).header("Authorization", bearer(owner)).header("If-Match", currentTag, currentTag)
                .contentType(APPLICATION_JSON).content("{\"title\":\"Cambio válido\"}"))
                .andExpect(status().isBadRequest());
        jdbc.update("update reports set status='VALIDATED' where id=?", report.reportId());
        mvc.perform(patch(path).header("Authorization", bearer(owner)).header("If-Match", tag(owner, reportId(path)))
                .contentType(APPLICATION_JSON).content("{\"title\":\"Cambio válido\"}"))
                .andExpect(status().isConflict());
    }

    @Test
    void strictJsonAndPatchPresenceValidation() throws Exception {
        var owner = account(null);
        String path = URL + "/" + create(owner).reportId();
        for (String body : List.of("{\"title\":null}", "{\"description\":null}", "{\"coordinates\":null}",
                "{\"title\":3}", "{\"title\":\"Primero\",\"title\":\"Segundo\"}", "{} {}", "null")) {
            mvc.perform(patch(path).header("Authorization", bearer(owner))
                    .header("If-Match", tag(owner, reportId(path))).contentType(APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest());
        }
        for (String body : List.of("{}", "{\"status\":\"RESOLVED\"}", "{\"reporter\":null}", "{\"priority\":null}",
                "{\"department\":null}", "{\"categoryPresent\":true}", "{\"title\":\"abc\"}", "{\"coordinates\":{}}",
                "{\"coordinates\":{\"latitude\":91,\"longitude\":0}}",
                "{\"coordinates\":{\"latitude\":0,\"longitude\":0,\"accuracyMeters\":-1}}",
                "{\"coordinates\":{\"latitude\":0,\"longitude\":0,\"unknown\":1}}")) {
            mvc.perform(patch(path).header("Authorization", bearer(owner))
                    .header("If-Match", tag(owner, reportId(path))).contentType(APPLICATION_JSON).content(body))
                    .andExpect(status().isUnprocessableContent());
        }
        for (String body : List.of("{}", BODY.replace("Bache grande", "a"), BODY.replace("36.7", "null"),
                BODY.replace("36.7", "1e999"), BODY.replace("Pavimento deteriorado", " "))) {
            mvc.perform(post(URL).header("Authorization", bearer(owner)).contentType(APPLICATION_JSON).content(body))
                    .andExpect(status().isUnprocessableContent());
        }
        mvc.perform(post(URL).header("Authorization", bearer(owner)).contentType(APPLICATION_JSON)
                .content(BODY.replace("36.7", "\"36.7\""))).andExpect(status().isBadRequest());
        mvc.perform(get(URL + "/not-a-uuid").header("Authorization", bearer(owner))).andExpect(status().isBadRequest());
    }

    @Test
    void sqlPaginationFiltersStableOrderAndUnknownQueries() throws Exception {
        var owner = account(null);
        var admin = account("ADMIN");
        var first = create(owner);
        var second = create(owner);
        var control = create(admin);
        jdbc.update(
                "update reports set created_at='2026-01-02 00:00:00+00',associated_at='2026-01-02 00:00:00+00',updated_at='2026-01-02 00:00:00+00' where id=?",
                control.reportId());
        jdbc.update(
                "update reports set created_at='2026-01-01 00:00:00+00',associated_at='2026-01-01 00:00:00+00',updated_at='2026-01-01 00:00:00+00' where reporter_user_id=?",
                owner.user().id());
        var page = service.mine(owner.user().id(), 0, null, 1);
        assertThat(page.pagination().nextCursor()).isNotBlank();
        List<UUID> expected = java.util.stream.Stream.of(first.reportId(), second.reportId())
                .sorted(java.util.Comparator.comparing((UUID id) -> id.toString()).reversed()).toList();
        assertThat(page.data().getFirst().reportId()).isEqualTo(expected.getFirst());
        String next = page.pagination().nextCursor();
        var lastPage = service.mine(owner.user().id(), 0, next, 1);
        assertThat(lastPage.data()).singleElement()
                .satisfies(item -> assertThat(item.reportId()).isEqualTo(expected.getLast()));
        assertThat(lastPage.pagination().nextCursor()).isNull();
        mvc.perform(
                get(URL + "/mine").param("cursor", next).param("pageSize", "1").header("Authorization", bearer(admin)))
                .andExpect(status().isBadRequest());
        mvc.perform(
                get(URL + "/mine").param("cursor", next).param("pageSize", "2").header("Authorization", bearer(owner)))
                .andExpect(status().isBadRequest());
        assertThat(service.list(admin.user().id(), 0, 1, 20, ReportStatus.REPORTED, null,
                Instant.parse("2026-01-01T00:00:00Z"), Instant.parse("2026-01-01T00:00:00Z")).data()).hasSize(2);
        assertThat(service.list(admin.user().id(), 0, 1, 20, ReportStatus.REJECTED, null, null, null).data()).isEmpty();
        assertThat(service.list(admin.user().id(), 0, 1, 20, null, UUID.randomUUID(), null, null).data()).isEmpty();
        UUID parent = first.incidentId();
        jdbc.update("update reports set incident_id=?,status='VALIDATED' where id=?", parent, control.reportId());
        assertThat(service.list(admin.user().id(), 0, 1, 20, null, null, null, null).data())
                .extracting(item -> item.reportId())
                .containsExactly(control.reportId(), expected.getFirst(), expected.getLast());
        assertThat(service.list(admin.user().id(), 0, 1, 20, null, parent, null, null).data()).hasSize(2);
        assertThat(service.list(admin.user().id(), 0, 1, 20, ReportStatus.REPORTED, parent,
                Instant.parse("2026-01-01T00:00:00Z"), Instant.parse("2026-01-01T00:00:00Z")).data())
                        .extracting(item -> item.reportId()).containsExactly(first.reportId());
        assertThat(service.list(admin.user().id(), 0, 1, 20, ReportStatus.VALIDATED, parent, null,
                Instant.parse("2026-01-01T00:00:00Z")).data()).isEmpty();
        assertThat(service.list(admin.user().id(), 0, 1, 20, null, null, Instant.parse("2026-01-02T00:00:00Z"), null)
                .data()).extracting(item -> item.reportId()).containsExactly(control.reportId());
        for (String query : List.of("page=0", "pageSize=101", "page=2147483647&pageSize=100",
                "userId=" + admin.user().id())) {
            mvc.perform(get(URL + "/mine?" + query).header("Authorization", bearer(owner)))
                    .andExpect(status().isBadRequest());
        }
        for (String query : List.of("sort=priority", "districtId=x", "status=WRONG", "createdFrom=bad",
                "createdFrom=2026-02-01T00:00:00Z&createdTo=2026-01-01T00:00:00Z")) {
            mvc.perform(get(URL + "?" + query).header("Authorization", bearer(admin)))
                    .andExpect(status().isBadRequest());
        }
    }

    private List<String> reportActions(UUID reportId) {
        return jdbc.queryForList("""
                select payload::jsonb->>'action' from audit_outbox where payload::jsonb->>'reportId'=?
                order by occurred_at,id
                """, String.class, reportId.toString());
    }

    @Test
    void municipalCorrectionsRecordActorIdWithoutEmployeeName() throws Exception {
        for (String role : List.of("OPERATOR", "ADMIN")) {
            var owner = account(null);
            var employee = account(role);
            String employeeName = "Empleado " + role;
            String renamed = "Nombre posterior " + role;
            jdbc.update("update users set display_name=? where id=?", employeeName, employee.user().id());
            var report = create(owner);
            String path = URL + "/" + report.reportId();
            String beforeTag = tag(employee, report.reportId());
            mvc.perform(patch(path).header("Authorization", bearer(employee)).header("If-Match", beforeTag)
                    .contentType(APPLICATION_JSON).content("{\"title\":\"Corrección municipal\"}"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.version").value(1));
            mvc.perform(patch(path).header("Authorization", bearer(employee)).header("If-Match", beforeTag)
                    .contentType(APPLICATION_JSON).content("{\"title\":\"Intento obsoleto\"}"))
                    .andExpect(status().isPreconditionFailed());
            assertThat(jdbc.queryForObject(
                    "select (payload::jsonb->>'actorUserId')::uuid from audit_outbox where payload::jsonb->>'resourceId'=? "
                            + "and payload::jsonb->>'action'='REPORT_UPDATED'",
                    UUID.class, report.reportId().toString())).isEqualTo(employee.user().id());
            assertThat(reportActions(report.reportId())).containsExactly("REPORT_CREATED", "REPORT_UPDATED");
            assertThat(jdbc.queryForList("select payload from audit_outbox where payload::jsonb->>'reportId'=?",
                    String.class, report.reportId().toString()))
                            .allSatisfy(payload -> assertThat(payload).doesNotContain(employeeName, renamed));
        }
    }

    @Test
    void auditFailureRollsBackCreateAndPatch() {
        var owner = account(null);
        var report = create(owner);
        jdbc.execute(
                "alter table audit_outbox add constraint test_fail_report_audit check (payload::jsonb->>'action' not in ('REPORT_CREATED','REPORT_UPDATED')) not valid");
        try {
            assertThatThrownBy(() -> create(owner)).isInstanceOf(DataIntegrityViolationException.class);
            assertThatThrownBy(() -> service.patch(owner.user().id(), 0, report.reportId(),
                    tag(owner, report.reportId()), patchTitle("Otro título")))
                            .isInstanceOf(DataIntegrityViolationException.class);
        } finally {
            jdbc.execute("alter table audit_outbox drop constraint test_fail_report_audit");
        }
        assertThat(jdbc.queryForObject("select count(*) from incidents", Integer.class)).isOne();
        assertThat(service.mine(owner.user().id(), 0, null, 20).data()).hasSize(1);
        assertThat(service.get(owner.user().id(), 0, report.reportId()).version()).isZero();
        assertThat(reportActions(report.reportId())).containsExactly("REPORT_CREATED");
    }

    @Test
    void concurrentServiceCorrectionsHaveOneWinnerAndOneAuditEvent() throws Exception {
        var owner = account(null);
        var operator = account("OPERATOR");
        var report = create(owner);
        String expectedTag = tag(owner, report.reportId());
        var barrier = new CyclicBarrier(2);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var futures = List.of(owner, operator).stream().map(actor -> executor.submit(() -> {
                try {
                    return new TransactionTemplate(transactions).execute(tx -> {
                        reports.findById(report.reportId()).orElseThrow();
                        try {
                            barrier.await(15, TimeUnit.SECONDS);
                        } catch (Exception e) {
                            throw new IllegalStateException(e);
                        }
                        service.patch(actor.user().id(), 0, report.reportId(), expectedTag,
                                patchTitle("Corregido " + actor.user().id()));
                        return 200;
                    });
                } catch (ApiException e) {
                    return e.status().value();
                }
            })).toList();
            assertThat(List.of(futures.get(0).get(30, TimeUnit.SECONDS), futures.get(1).get(30, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(200, 412);
        }
        assertThat(service.get(owner.user().id(), 0, report.reportId()).version()).isEqualTo(1);
        assertThat(reportActions(report.reportId())).containsExactly("REPORT_CREATED", "REPORT_UPDATED");
    }

    @Test
    void structuralEntitiesRoundTripAndSqlConstraintsPreserveHistory() {
        var owner = account(null);
        var report = create(owner);
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            Report entity = reports.findById(report.reportId()).orElseThrow();
            User user = em.getReference(User.class, owner.user().id());
            var change = transitions.saveAndFlush(new ReportStatusChange(entity, ReportStatus.REPORTED,
                    ReportStatus.VALIDATED, user, null, null, Instant.now()));
            var review = reviews.saveAndFlush(
                    new ReportReview(entity, user, ReviewDecision.REJECT, "Motivo válido", Instant.now()));
            var priority = priorities.saveAndFlush(new PriorityDecision(entity.getIncident(), user,
                    IncidentPriority.HIGH, PrioritySource.MANUAL, "Riesgo vial", Instant.now()));
            assertThat(List.of(change.getId().version(), review.getId().version(), priority.getId().version()))
                    .containsOnly(7);
            em.clear();
            assertThat(transitions.findById(change.getId()).orElseThrow().getFromStatus())
                    .isEqualTo(ReportStatus.REPORTED);
            assertThat(reviews.findById(review.getId()).orElseThrow().getDecision()).isEqualTo(ReviewDecision.REJECT);
            assertThat(priorities.findById(priority.getId()).orElseThrow().getSource())
                    .isEqualTo(PrioritySource.MANUAL);
        });
        for (String change : List.of("latitude=91", "longitude=-181", "latitude='NaN'", "accuracy_meters='Infinity'",
                "accuracy_meters=-1", "status='INVALID'", "title=null", "title='abcd'", "title=' texto con bordes '",
                "description=repeat('x',5001)", "version=-1",
                "reporter_user_id='00000000-0000-0000-0000-000000000000'")) {
            assertThatThrownBy(() -> jdbc.update("update reports set " + change + " where id=?", report.reportId()))
                    .isInstanceOf(DataIntegrityViolationException.class);
        }
        assertThatThrownBy(() -> jdbc.update("delete from users where id=?", owner.user().id()))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("delete from reports where id=?", report.reportId()))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(service.get(owner.user().id(), 0, report.reportId()).status()).isEqualTo(ReportStatus.REPORTED);
        assertThat(service.get(owner.user().id(), 0, report.reportId()).priority()).isNull();
    }

    @Test
    void schemaRecordsAllMigrationsAndIndexesFinalStructures() {
        assertThat(jdbc.queryForList("select version from flyway_schema_history where success order by installed_rank",
                String.class)).containsExactlyElementsOf(PostgisDePruebas.MIGRACIONES);
        assertThat(jdbc.queryForObject("select count(*) from information_schema.tables where table_schema='public' "
                + "and table_type='BASE TABLE' and table_name not in ('flyway_schema_history','spatial_ref_sys')",
                Integer.class)).isEqualTo(23);
        assertThat(jdbc.queryForList("select indexname from pg_indexes where schemaname='public'", String.class))
                .contains("report_reviews_report_idx", "priority_decisions_incident_idx",
                        "attachments_report_active_idx");
    }

    @Test
    void reviewSqlEnforcesDecisionReasonsAndUnicodeBoundaries() {
        var owner = account(null);
        UUID id = create(owner).reportId();
        String sql = "insert into report_reviews(id,report_id,reviewed_by_user_id,decision,reason,reviewed_at,resulting_status) "
                + "values(uuidv7(),?,?,?,?,now(),case ? when 'VALIDATE' then 'VALIDATED' when 'REJECT' then 'REJECTED' else 'AWAITING_INFORMATION' end)";
        for (String decision : List.of("REJECT", "REQUEST_INFORMATION")) {
            for (String reason : List.of("abc", "🚦".repeat(2000))) {
                assertThat(jdbc.update(sql, id, owner.user().id(), decision, reason, decision)).isEqualTo(1);
            }
            for (String reason : List.of("ab", " ", "\u2003".repeat(3), " abc", "abc\t", "🚦".repeat(2001))) {
                assertThatThrownBy(() -> jdbc.update(sql, id, owner.user().id(), decision, reason, decision))
                        .isInstanceOf(DataIntegrityViolationException.class);
            }
        }
        assertThat(jdbc.update(sql, id, owner.user().id(), "VALIDATE", null, "VALIDATE")).isEqualTo(1);
        for (String reason : List.of("motivo", "abc", "", " ", "\t", "\u2003".repeat(3), " abc", "abc\t",
                "🚦".repeat(2001))) {
            assertThatThrownBy(() -> jdbc.update(sql, id, owner.user().id(), "VALIDATE", reason, "VALIDATE"))
                    .isInstanceOf(DataIntegrityViolationException.class);
        }
        for (String decision : List.of("REJECT", "REQUEST_INFORMATION")) {
            assertThatThrownBy(() -> jdbc.update(sql, id, owner.user().id(), decision, null, decision))
                    .isInstanceOf(DataIntegrityViolationException.class);
        }
        assertThatThrownBy(() -> jdbc.update(sql, id, null, "VALIDATE", null, "VALIDATE"))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void transitionSqlForbidsInitialOrTerminalOriginsAndBoundsOptionalTexts() {
        var owner = account(null);
        UUID id = create(owner).reportId();
        String sql = "insert into report_status_changes(id,report_id,from_status,to_status,reason,resolution_notes,changed_at) "
                + "values(uuidv7(),?,?,?,?,?,now())";
        assertThat(jdbc.update(sql, id, "AWAITING_INFORMATION", "REPORTED", "🚦".repeat(2000), "🚦".repeat(5000)))
                .isEqualTo(1);
        assertThat(jdbc.update(sql, id, "REPORTED", "VALIDATED", null, null)).isEqualTo(1);
        assertThat(jdbc.update(sql, id, "REPORTED", "VALIDATED", " ", "")).isEqualTo(1);
        for (String origin : new String[] { null, "CLOSED", "VALIDATED", "REOPENED" }) {
            assertThatThrownBy(() -> jdbc.update(sql, id, origin, "VALIDATED", null, null))
                    .isInstanceOf(DataIntegrityViolationException.class);
        }
        for (String target : new String[] { null, "REPORTED", "REOPENED" }) {
            assertThatThrownBy(() -> jdbc.update(sql, id, "REPORTED", target, null, null))
                    .isInstanceOf(DataIntegrityViolationException.class);
        }
        assertThatThrownBy(() -> jdbc.update(sql, id, "REPORTED", "VALIDATED", "🚦".repeat(2001), null))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update(sql, id, "REPORTED", "VALIDATED", null, "🚦".repeat(5001)))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void prioritySqlRequiresJustificationAndValidReferencesAndEnums() {
        var owner = account(null);
        UUID id = create(owner).incidentId();
        String sql = "insert into priority_decisions(id,incident_id,decided_by_user_id,priority,source,justification,decided_at) "
                + "values(uuidv7(),?,?,?,?,?,now())";
        for (String reason : List.of("abc", "🚦".repeat(2000))) {
            assertThat(jdbc.update(sql, id, owner.user().id(), "HIGH", "MANUAL", reason)).isEqualTo(1);
        }
        for (String reason : new String[] { null, "", "ab", "   ", "\u2003".repeat(3), " abc", "abc\t",
                "🚦".repeat(2001) }) {
            assertThatThrownBy(() -> jdbc.update(sql, id, owner.user().id(), "HIGH", "ASSISTED", reason))
                    .isInstanceOf(DataIntegrityViolationException.class);
        }
        for (Object[] values : List.of(new Object[] { id, null, "HIGH", "MANUAL", "abc" },
                new Object[] { id, owner.user().id(), "WRONG", "MANUAL", "abc" },
                new Object[] { id, owner.user().id(), "HIGH", "WRONG", "abc" },
                new Object[] { UUID.randomUUID(), owner.user().id(), "HIGH", "MANUAL", "abc" })) {
            assertThatThrownBy(() -> jdbc.update(sql, values)).isInstanceOf(DataIntegrityViolationException.class);
        }
    }

    @Test
    void cleanupKeepsReportReferencesAndCorsSupportsConcurrencyHeaders() throws Exception {
        var owner = account(null);
        create(owner);
        jdbc.update("update users set email_verified=false,created_at=now()-interval '2 days' where id=?",
                owner.user().id());
        cleanup.clean();
        assertThat(count("users", "id", owner.user().id())).isEqualTo(1);
        mvc.perform(options(URL + "/" + UUID.randomUUID()).header("Origin", "http://localhost:8888")
                .header("Access-Control-Request-Method", "PATCH")
                .header("Access-Control-Request-Headers", "authorization,content-type,if-match"))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Headers", containsString("if-match")))
                .andExpect(header().string("Access-Control-Expose-Headers", containsString("ETag")));
    }

    private TokenDTO account(String role) {
        var token = auth
                .register(new RegisterRequest("Usuario sintético", UUID.randomUUID() + "@example.org", "password-123"));
        jdbc.update("update users set email_verified=true where id=?", token.user().id());
        if (role != null) {
            jdbc.update("insert into user_roles values (?,?)", token.user().id(), role);
        }
        return token;
    }

    private String tag(TokenDTO actor, UUID id) {
        return ReportETags.format(json, service.get(actor.user().id(), 0, id));
    }

    private ReportDTO create(TokenDTO actor) {
        return service.create(actor.user().id(), 0, new CreateReportRequest("Bache grande", "Pavimento deteriorado",
                new CoordinatesDTO(36.7, -4.4, null), null));
    }

    private static UpdateReportRequest patchTitle(String title) {
        var request = new UpdateReportRequest();
        request.setTitle(title);
        return request;
    }

    private static String bearer(TokenDTO token) {
        return "Bearer " + token.accessToken();
    }

    private static UUID reportId(String path) {
        return UUID.fromString(path.substring(path.lastIndexOf('/') + 1));
    }

    private long count(String table, String column, UUID id) {
        return jdbc.queryForObject("select count(*) from " + table + " where " + column + "=?", Long.class, id);
    }

    @Test
    void datePredicatesRoundInwardsAndTotalsMatch() throws Exception {
        var admin = account("ADMIN");
        Instant at = clock.instant().truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        when(clock.instant()).thenReturn(at);
        create(admin);
        when(clock.instant()).thenReturn(at.plusNanos(1_000));
        create(admin);
        for (String endpoint : List.of(URL, "/api/v1/incidents")) {
            for (int[] range : List.of(new int[] { 0, 0, 1 }, new int[] { 1, 500, 0 }, new int[] { 1, 1_000, 1 },
                    new int[] { -1, 999, 1 }, new int[] { -1_000, -1, 0 }, new int[] { -999, 1_000, 2 })) {
                var from = java.time.format.DateTimeFormatter.ISO_OFFSET_DATE_TIME
                        .format(at.plusNanos(range[0]).atOffset(ZoneOffset.ofHours(2)));
                mvc.perform(get(endpoint).header("Authorization", bearer(admin)).param("createdFrom", from)
                        .param("createdTo", at.plusNanos(range[1]).toString())).andExpect(status().isOk())
                        .andExpect(jsonPath("$.data.length()").value(range[2]))
                        .andExpect(jsonPath("$.pagination.totalItems").value(range[2]));
            }
            mvc.perform(get(endpoint).header("Authorization", bearer(admin))
                    .param("createdFrom", at.plusNanos(2).toString()).param("createdTo", at.plusNanos(1).toString()))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_PARAMETER"));
        }
    }

    @Test
    void validatesScalarsBeforeDefaultsAndCanonicalUuidsBeforeLookup() throws Exception {
        var admin = account("ADMIN");
        var report = create(admin);
        for (String route : List.of(URL, URL + "/mine", "/api/v1/incidents", "/api/v1/categories",
                "/api/v1/departments", "/api/v1/users", "/api/v1/staff-invitations")) {
            for (String query : List.of("pageSize=1&pageSize=1", "pageSize=3&pageSize=2", "pageSize=", "unknown=true",
                    "pageSize=0", "pageSize=101", "page=2147483647&pageSize=100")) {
                mvc.perform(get(route + "?" + query).header("Authorization", bearer(admin)))
                        .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_PARAMETER"));
            }
            mvc.perform(get(route).param("pageSize", "   ").header("Authorization", bearer(admin)))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_PARAMETER"));
        }
        for (String path : List.of(URL + "/1-1-1-1-1", URL + "/" + report.reportId() + "/attachments/1-1-1-1-1",
                URL + "?incidentId=1-1-1-1-1", "/api/v1/staff-invitations?departmentId=1-1-1-1-1",
                "/api/v1/categories?active=yes", "/api/v1/users?active=1", "/api/v1/users?active=true&active=false")) {
            mvc.perform(get(path).header("Authorization", bearer(admin))).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("INVALID_PARAMETER"));
        }
        mvc.perform(get(URL + "/" + report.reportId().toString().toUpperCase(java.util.Locale.ROOT))
                .header("Authorization", bearer(admin))).andExpect(status().isOk());
        mvc.perform(get(URL + "/" + UUID.randomUUID()).header("Authorization", bearer(admin)))
                .andExpect(status().isNotFound());
        mvc.perform(get(URL + "/1-1-1-1-1").header("Authorization", "Bearer invalid"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/incidents?sort=priority,desc").header("Authorization", bearer(admin)))
                .andExpect(status().isOk());
    }

    @Test
    void reportSummariesDoNotLoadTheParentOrItsCountersAndKeepPriorityPrivate() throws Exception {
        var admin = account("ADMIN");
        var first = create(admin);
        UUID category = jdbc.queryForObject("insert into categories(name,description) values(?,?) returning id",
                UUID.class, "Categoría " + UUID.randomUUID(), "Descripción pública");
        jdbc.update("update incidents set category_id=?, priority='HIGH' where id=?", category, first.incidentId());
        var personal = PageStatements.collect(() -> {
            var rows = service.mine(admin.user().id(), 0, null, 2);
            assertThat(rows.data()).singleElement().satisfies(row -> {
                assertThat(row.category().id()).isEqualTo(category);
                assertThat(row.priority()).isNull();
                assertThat(row.location().coordinates().latitude()).isEqualTo(36.7);
            });
        }).stream().filter(sql -> sql.contains(" from reports ")).toList();
        assertThat(personal).singleElement().satisfies(sql -> {
            assertThat(sql).contains("left join categories", "order by", "fetch first").doesNotContain("count(",
                    "assigned_department_id", "reporter_user_id,");
            // Solo la descripción pública de categoría, nunca la de 5.000 caracteres del reporte.
            assertThat(sql.split("\\.description", -1)).hasSize(2);
        });
        var rows = service.list(admin.user().id(), 0, 1, 1, null, null, null, null);
        assertThat(rows.data().getFirst().priority().name()).isEqualTo("HIGH");
        assertThat(rows.pagination().totalItems()).isOne();
        assertThat(service.members(admin.user().id(), 0, first.incidentId(), 1, 1, null).data())
                .containsExactlyElementsOf(rows.data());
        jdbc.update("update reports set status='VALIDATED' where id=?", first.reportId());
        mvc.perform(get(URL + "/mine").header("Authorization", bearer(admin))).andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].priority").value("HIGH"))
                .andExpect(jsonPath("$.data[0].category.description").value("Descripción pública"))
                .andExpect(jsonPath("$.data[0].description").doesNotExist());
    }

    @Test
    void cursorSurvivesRemovedAnchorWithoutRepeatingNewerReports() {
        var user = account(null);
        UUID actor = user.user().id();
        for (int n = 0; n < 5; n++)
            create(user);
        var ordered = jdbc.queryForList(
                "select id from reports where reporter_user_id=? order by created_at desc,id desc", UUID.class, actor);
        var page = service.mine(actor, 0, null, 2);
        assertThat(page.data()).extracting(row -> row.reportId()).containsExactlyElementsOf(ordered.subList(0, 2));
        jdbc.update("delete from reports where id=?", ordered.get(1));
        Instant later = clock.instant().plusSeconds(10);
        when(clock.instant()).thenReturn(later);
        create(user);
        var second = service.mine(actor, 0, page.pagination().nextCursor(), 2);
        assertThat(second.data()).extracting(row -> row.reportId()).containsExactlyElementsOf(ordered.subList(2, 4));
        var last = service.mine(actor, 0, second.pagination().nextCursor(), 2);
        assertThat(last.data()).extracting(row -> row.reportId()).containsExactly(ordered.getLast());
        assertThat(last.pagination().nextCursor()).isNull();
        jdbc.update("update users set token_version=token_version+1 where id=?", actor);
        assertThatThrownBy(() -> service.mine(actor, 0, page.pagination().nextCursor(), 2))
                .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.status().value()).isEqualTo(401));
    }
}
