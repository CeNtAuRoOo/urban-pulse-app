package es.grupo18.urbanpulse.processing;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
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
import es.grupo18.urbanpulse.duplicates.dto.ReassociationRequest;
import es.grupo18.urbanpulse.duplicates.service.DuplicateService;
import es.grupo18.urbanpulse.incidents.dto.CoordinatesDTO;
import es.grupo18.urbanpulse.incidents.model.IncidentPriority;
import es.grupo18.urbanpulse.incidents.service.IncidentService;
import es.grupo18.urbanpulse.maps.dto.MapFeatureDTO;
import es.grupo18.urbanpulse.maps.service.MapQuery;
import es.grupo18.urbanpulse.maps.service.MapQueryService;
import es.grupo18.urbanpulse.organization.dto.PatchDepartmentRequest;
import es.grupo18.urbanpulse.organization.service.DepartmentService;
import es.grupo18.urbanpulse.processing.dto.InformationResponseRequest;
import es.grupo18.urbanpulse.processing.dto.PriorityRequest;
import es.grupo18.urbanpulse.processing.dto.ReferralRequest;
import es.grupo18.urbanpulse.processing.dto.ReviewRequest;
import es.grupo18.urbanpulse.processing.model.ReviewDecision;
import es.grupo18.urbanpulse.processing.service.ProcessingService;
import es.grupo18.urbanpulse.reports.api.ReportETags;
import es.grupo18.urbanpulse.reports.dto.CreateReportRequest;
import es.grupo18.urbanpulse.reports.dto.ReportDTO;
import es.grupo18.urbanpulse.reports.dto.UpdateReportRequest;
import es.grupo18.urbanpulse.reports.model.ReportStatus;
import es.grupo18.urbanpulse.reports.service.ReportService;
import es.grupo18.urbanpulse.shared.error.ApiException;
import es.grupo18.urbanpulse.shared.mail.EmailSender;
import es.grupo18.urbanpulse.support.PostgisDePruebas;

import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource("classpath:auth-test.properties")
@Testcontainers
class ProcessingPostgresIT {
    @Container
    static final PostgreSQLContainer POSTGRES = PostgisDePruebas.nuevo();

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        r.add("spring.datasource.username", POSTGRES::getUsername);
        r.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean
    es.grupo18.urbanpulse.duplicates.repository.DuplicateCandidateRepository candidateQuery;

    @Autowired
    MapQueryService maps;
    @Autowired
    ProcessingService processing;
    @Autowired
    ReportService reports;

    @Autowired
    IncidentService operational;
    @Autowired
    AuthService auth;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    MockMvc mvc;
    @Autowired
    JsonMapper json;
    @Autowired
    jakarta.persistence.EntityManagerFactory entityManagerFactory;
    @Autowired
    PlatformTransactionManager transactions;
    @MockitoBean
    EmailSender email;
    TokenDTO owner;
    TokenDTO operator;
    UUID category;
    UUID id;

    @Autowired
    DuplicateService duplicates;
    @Autowired
    DepartmentService departments;
    @Autowired
    es.grupo18.urbanpulse.organization.service.DepartmentMembershipService memberships;

    @BeforeEach
    void fixture() {
        jdbc.execute(
                "truncate department_referrals, incident_status_changes, report_information_responses, attachments, report_status_changes, report_reviews, priority_decisions, reports, incidents, audit_events");
        owner = account(null);
        operator = account("OPERATOR");
        category = UUID.randomUUID();
        jdbc.update("insert into categories(id,name,active) values(?,?,true)", category, "Categoría " + category);
        id = create(owner).reportId();
    }

    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean
    private Clock clock;

    /**
     * Fija el reloj de negocio y autenticación para el caso de prueba.
     * @param instant instante posterior a la emisión de los tokens de la prueba
     */
    private void fixClock(Instant instant) {
        org.mockito.Mockito.doReturn(instant).when(clock).instant();
    }

    /**
     * Obtiene la precondición desde la representación HTTP del titular.
     * @param report UUID del reporte
     * @return ETag fuerte de la respuesta
     * @throws Exception si falla la petición de prueba
     */
    private String ownerTag(UUID report) throws Exception {
        return mvc.perform(get("/api/v1/reports/" + report).header("Authorization", bearer(owner)))
                .andExpect(status().isOk()).andReturn().getResponse().getHeader("ETag");
    }

    /**
     * Ejecuta una corrección condicional como titular y verifica el código HTTP.
     * @param report UUID del reporte
     * @param tag precondición obtenida del servidor
     * @param body documento PATCH
     * @param expectedStatus estado HTTP esperado
     * @return respuesta con su representación y cabeceras
     * @throws Exception si falla la petición de prueba
     */
    private org.springframework.mock.web.MockHttpServletResponse correct(UUID report, String tag, String body,
            int expectedStatus) throws Exception {
        return mvc.perform(patch("/api/v1/reports/" + report).header("Authorization", bearer(owner))
                .header("If-Match", tag).contentType(APPLICATION_JSON).content(body))
                .andExpect(status().is(expectedStatus)).andReturn().getResponse();
    }

    /**
     * Lee los hechos persistidos del reporte en orden de fecha e identificador.
     * @param report UUID del reporte
     * @return instantes de auditoría del recurso
     */
    private List<Instant> reportFacts(UUID report) {
        return jdbc.query("select occurred_at from audit_events where resource_id=? order by occurred_at,id",
                (rs, row) -> rs.getTimestamp(1).toInstant(), report.toString());
    }

    @Test
    void patchAfterReassociationWithFrozenClock() throws Exception {
        Instant frozen = Instant.now().truncatedTo(ChronoUnit.MICROS);
        fixClock(frozen);
        var source = create(owner);
        var target = create(owner);
        UUID report = source.reportId();
        var snapshot = reports.get(operator.user().id(), 0, report);
        var moved = duplicates.associate(operator.user().id(), 0, report, move(snapshot, target.incidentId(), 0));
        assertThat(moved.associatedAt()).isAfter(frozen);
        assertThat(reportFacts(report)).containsExactly(frozen);
        String oldTag = ownerTag(report);
        String changes = """
                {"description":"Acera con losetas sueltas","coordinates":{"latitude":36.71,"longitude":-4.41}}
                """;
        var result = correct(report, oldTag, changes, 200);
        String tag = result.getHeader("ETag");
        assertThat(tag).isNotEqualTo(oldTag);
        var reread = mvc.perform(get("/api/v1/reports/" + report).header("Authorization", bearer(owner)))
                .andExpect(status().isOk()).andReturn().getResponse();
        assertThat(reread.getContentAsString()).isEqualTo(result.getContentAsString());
        assertThat(reread.getHeader("ETag")).isEqualTo(tag);
        var latest = reports.get(operator.user().id(), 0, report);
        assertThat(latest.version()).isEqualTo(moved.version() + 1);
        assertThat(latest.createdAt()).isEqualTo(frozen);
        assertThat(latest.associatedAt()).isEqualTo(moved.associatedAt());
        assertThat(latest.updatedAt()).isAfter(latest.associatedAt());
        assertThat(latest.incidentId()).isEqualTo(target.incidentId());
        assertThat(latest.description()).isEqualTo("Acera con losetas sueltas");
        assertThat(jdbc.queryForObject("select latitude from reports where id=?", Double.class, report)).isEqualTo(36.71);
        assertThat(jdbc.queryForObject("select latitude from incidents where id=?", Double.class, target.incidentId())).isEqualTo(36.7);
        assertThat(jdbc.queryForObject("select count(*) from incidents where id=?", Integer.class, source.incidentId())).isZero();
        assertThat(correct(report, tag, changes, 200).getHeader("ETag")).isEqualTo(tag);
        correct(report, oldTag, changes, 412);
        correct(report, tag, "{\"categoryId\":null}", 409);
        assertThat(reportFacts(report)).containsExactly(frozen, latest.updatedAt());
        assertThat(jdbc.queryForObject("select count(*) from audit_events where action='REPORT_UPDATED' and resource_id=?",
                Integer.class, report.toString())).isOne();
    }

    @Test
    void successiveCorrectionsWithRewoundClock() throws Exception {
        var frozen = Instant.now().plusSeconds(5).truncatedTo(ChronoUnit.MICROS);
        fixClock(frozen);
        var report = create(owner).reportId();
        correct(report, ownerTag(report), "{\"title\":\"Bache corregido\"}", 200);
        Instant first = reports.get(owner.user().id(), 0, report).updatedAt();
        fixClock(frozen.minusSeconds(2));
        correct(report, ownerTag(report), "{\"title\":\"Segundo cambio\"}", 200);
        var last = reports.get(owner.user().id(), 0, report);
        assertThat(last.updatedAt()).isAfter(first);
        assertThat(last.associatedAt()).isEqualTo(frozen);
        assertThat(reportFacts(report)).containsExactly(frozen, first, last.updatedAt());
    }

    @Test
    void reviewAfterCategoryOnlyPatchWithFrozenClock() throws Exception {
        var frozen = Instant.now().truncatedTo(ChronoUnit.MICROS);
        fixClock(frozen);
        var source = create(owner);
        UUID report = source.reportId();
        String oldTag = ownerTag(report);
        String body = "{\"categoryId\":\"" + category + "\"}";
        String tag = correct(report, oldTag, body, 200).getHeader("ETag");
        assertThat(tag).isNotEqualTo(oldTag);
        assertThat(correct(report, tag, body, 200).getHeader("ETag")).isEqualTo(tag);
        var classified = reports.get(operator.user().id(), 0, report);
        assertThat(classified.version()).isEqualTo(source.version());
        assertThat(classified.updatedAt()).isEqualTo(frozen);
        assertThat(classified.incidentVersion()).isEqualTo(1L);
        String cleared = correct(report, tag, "{\"categoryId\":null}", 200).getHeader("ETag");
        assertThat(cleared).isNotEqualTo(tag);
        assertThat(reports.get(operator.user().id(), 0, report).category()).isNull();
        var parent = operational.get(operator.user().id(), 0, source.incidentId());
        assertThat(parent.version()).isEqualTo(2);
        var requested = processing.review(operator.user().id(), 0, report,
                review("REQUEST_INFORMATION", "Indica el portal", 0));
        assertThat(requested.reviewedAt()).isAfter(parent.updatedAt());
        var response = processing.respond(owner.user().id(), 0, report,
                new InformationResponseRequest("Frente al portal doce", 1L));
        var rejected = processing.review(operator.user().id(), 0, report, review("REJECT", "Fuera de alcance", 2));
        assertThat(response.respondedAt()).isAfter(requested.reviewedAt());
        assertThat(rejected.reviewedAt()).isAfter(response.respondedAt());
        assertThat(reportFacts(report)).hasSize(6).doesNotHaveDuplicates().isSorted();
        assertThat(reports.get(operator.user().id(), 0, report).version()).isEqualTo(3);
        assertThat(operational.get(operator.user().id(), 0, source.incidentId()).version()).isEqualTo(5);
    }

    @Test
    void validationConfirmsReplacesCategoryAndCreatesExactlyOnePublicFact() throws Exception {
        var noReview = mvc.perform(get(path("review-outcome")).header("Authorization", bearer(owner)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.latestReview").isEmpty()).andReturn();
        assertThat(noReview.getResponse().getContentAsString()).contains("\"latestReview\":null");
        UUID other = UUID.randomUUID();
        jdbc.update("insert into categories(id,name,active) values(?,?,true)", other, "Otra " + other);
        jdbc.update("update incidents set category_id=? where id=?", other, current().incidentId());
        var result = mvc
                .perform(post(path("reviews")).header("Authorization", bearer(operator)).contentType(APPLICATION_JSON)
                        .content(validateBody(0)))
                .andExpect(status().isCreated()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.resultingStatus").value("VALIDATED")).andReturn().getResponse();
        mvc.perform(get(result.getHeader("Location")).header("Authorization", bearer(operator)))
                .andExpect(status().isOk());
        var report = current();
        assertThat(report.category().id()).isEqualTo(category);
        assertThat(report.priority()).isNull();
        assertThat(report.version()).isEqualTo(1);
        assertThat(count("report_status_changes")).isEqualTo(1);
        var publicResult = mvc.perform(get(path("review-outcome")).header("Authorization", bearer(owner)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.latestReview.responsible").value("Ayuntamiento"))
                .andReturn().getResponse().getContentAsString();
        assertThat(publicResult).doesNotContain(operator.user().id().toString(), "reviewedBy");
        var history = reports.history(owner.user().id(), 0, id, 1, 20);
        assertThat(history.data()).hasSize(2);
        assertThat(history.data().getLast().actor()).isNull();
        assertThat(history.data().getLast().eventType()).isEqualTo("REVIEWED");
        assertStatus(() -> processing.review(operator.user().id(), 0, id, review("REJECT", "Rechazo", 1)), 409);
    }

    @Test
    void variantsCategoryAndVersionsAreStrictAndAtomic() throws Exception {
        for (String body : List.of("{\"decision\":\"VALIDATE\",\"expectedReportVersion\":0}",
                validateBody(0).replace("}", ",\"reason\":null}"),
                validateBody(0).replace("}", ",\"reason\":\"texto\"}"),
                "{\"decision\":\"REJECT\",\"reason\":\"motivo\",\"categoryId\":null,\"expectedReportVersion\":0}",
                "{\"decision\":\"REQUEST_INFORMATION\",\"reason\":\"  \",\"expectedReportVersion\":0}",
                validateBody(0).replace(category.toString(), UUID.randomUUID().toString()),
                validateBody(0).replace(",\"expectedReportVersion\":0", ""), validateBody(-1))) {
            mvc.perform(post(path("reviews")).header("Authorization", bearer(operator)).contentType(APPLICATION_JSON)
                    .content(body)).andExpect(status().is(422));
        }
        jdbc.update("update categories set active=false where id=?", category);
        mvc.perform(post(path("reviews")).header("Authorization", bearer(operator)).contentType(APPLICATION_JSON)
                .content(validateBody(0))).andExpect(status().is(422));
        jdbc.update("update categories set active=true where id=?", category);
        mvc.perform(post(path("reviews")).header("Authorization", bearer(operator)).contentType(APPLICATION_JSON)
                .content(validateBody(99))).andExpect(status().isConflict());
        mvc.perform(post(path("reviews")).header("Authorization", bearer(operator)).contentType(APPLICATION_JSON)
                .content(validateBody(0).replace(category.toString(), "invalid"))).andExpect(status().isBadRequest());
        assertThat(count("report_reviews")).isZero();
        assertThat(current().version()).isZero();
        assertThat(count("report_status_changes")).isZero();
    }

    @Test
    void onlyOriginalReporterRespondsAndMultipleRequestsRemainIndependent() throws Exception {
        var first = processing.review(operator.user().id(), 0, id,
                review("REQUEST_INFORMATION", "  Aclare ubicación  ", 0));
        assertThat(first.reason()).isEqualTo("Aclare ubicación");
        var awaiting = current();
        assertStatus(() -> processing.review(operator.user().id(), 0, id, validate(1)), 409);
        assertStatus(() -> processing.review(operator.user().id(), 0, id, review("REQUEST_INFORMATION", "Otra", 1)),
                409);
        assertStatus(
                () -> processing.respond(operator.user().id(), 0, id, new InformationResponseRequest("Respuesta", 1L)),
                403);
        var patch = new UpdateReportRequest();
        patch.setTitle("Título cambiado");
        assertStatus(() -> reports.patch(owner.user().id(), 0, id, ReportETags.format(json, awaiting), patch), 409);
        mvc.perform(
                post(path("information-responses")).header("Authorization", bearer(owner)).contentType(APPLICATION_JSON)
                        .content("{\"message\":\"  Al lado del parque  \",\"expectedReportVersion\":1}"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.reviewId").value(first.id().toString()))
                .andDo(r -> mvc
                        .perform(get(r.getResponse().getHeader("Location")).header("Authorization", bearer(owner)))
                        .andExpect(status().isOk()));
        assertThat(current().title()).isEqualTo(awaiting.title());
        assertThat(current().description()).isEqualTo(awaiting.description());
        assertThat(current().status()).isEqualTo(ReportStatus.REPORTED);
        assertStatus(() -> processing.respond(owner.user().id(), 0, id,
                new InformationResponseRequest("Otra respuesta", 2L)), 409);
        reports.patch(owner.user().id(), 0, id, ReportETags.format(json, current()), patch);
        var second = processing.review(operator.user().id(), 0, id, review("REQUEST_INFORMATION", "Aclare detalle", 3));
        assertThat(second.id()).isNotEqualTo(first.id());
        processing.respond(owner.user().id(), 0, id, new InformationResponseRequest("Detalle concreto", 4L));
        assertThat(processing.responses(owner.user().id(), 0, id, 1, 1).pagination().totalItems()).isEqualTo(2);
        assertThat(processing.reviews(operator.user().id(), 0, id, 1, 1).data().getFirst().id()).isEqualTo(second.id());
        assertThat(processing.outcome(owner.user().id(), 0, id).informationPending()).isFalse();
        assertThat(processing.outcome(owner.user().id(), 0, id).latestReview().resultingStatus())
                .isEqualTo(ReportStatus.AWAITING_INFORMATION);
        assertThat(count("report_status_changes")).isEqualTo(4);
    }

    /** Un reporte tardío se revisa por separado y comparte la decisión vigente de su expediente. */
    @Test
    void sharedClassificationConflictOfInterestAndPublicHistoryFollowCurrentMembership() {
        UUID parent = current().incidentId();
        processing.review(operator.user().id(), 0, id, validate(0));
        processing.prioritize(operator.user().id(), 0, parent, priority(1));
        var secondOwner = account("ADMIN");
        UUID late = jdbc.queryForObject("""
                insert into reports(id, incident_id, reporter_user_id, title, description, latitude, longitude,
                                    status, created_at, updated_at, associated_at)
                values(uuidv7(), ?, ?, 'Otro aviso', 'Aviso del mismo problema', 1, 2,
                       'REPORTED', now(), now(), now()) returning id
                """, UUID.class, parent, secondOwner.user().id());
        var citizen = account(null);
        UUID pending = jdbc.queryForObject("""
                insert into reports(id, incident_id, reporter_user_id, title, description, latitude, longitude,
                                    status, created_at, updated_at, associated_at)
                values(uuidv7(), ?, ?, 'Otro aviso', 'Aviso individual pendiente', 3, 4,
                       'REPORTED', now(), now(), now()) returning id
                """, UUID.class, parent, citizen.user().id());
        var detail = reports.get(citizen.user().id(), 0, pending);
        assertThat(detail.incidentStatus()).isNull();
        assertThat(detail.validatedReportCount()).isNull();
        assertThat(detail.priority()).isNull();
        var patch = new UpdateReportRequest();
        patch.setCategoryId(null);
        patch.setTitle("Cambio que debe revertir");
        assertStatus(() -> reports.patch(citizen.user().id(), 0, pending, ReportETags.format(json, detail), patch),
                409);
        assertThat(reports.get(citizen.user().id(), 0, pending).title()).isEqualTo(detail.title());
        assertStatus(() -> processing.prioritize(secondOwner.user().id(), 0, parent, priority(2)), 403);
        processing.review(operator.user().id(), 0, late, review("REJECT", "No procede", 0));
        processing.prioritize(secondOwner.user().id(), 0, parent,
                new PriorityRequest(IncidentPriority.LOW, "Inspección", 3L));
        jdbc.update("update categories set active=false where id=?", category);
        assertStatus(() -> processing.review(operator.user().id(), 0, pending, validate(0)), 422);
        var later = review("VALIDATE", null, 0);
        later.setCategoryId(null);
        assertStatus(() -> processing.review(operator.user().id(), 0, pending, later), 422);
        processing.review(operator.user().id(), 0, pending, review("VALIDATE", null, 0));
        assertThat(reports.get(citizen.user().id(), 0, pending).validatedReportCount()).isEqualTo(2);
        var history = reports.history(citizen.user().id(), 0, pending, 1, 1);
        assertThat(history.pagination().totalItems()).isEqualTo(2);
        assertThat(history.data().getFirst().eventType()).isEqualTo("PRIORITY_CHANGED");
        assertThat(history.data().getFirst().details()).containsExactlyEntriesOf(java.util.Map.of("priority", "LOW"));
    }

    @Test
    void waitingCanBeRejectedWithoutFabricatingResponse() {
        processing.review(operator.user().id(), 0, id, review("REQUEST_INFORMATION", "Aclare", 0));
        processing.review(operator.user().id(), 0, id, review("REJECT", "Sin respuesta suficiente", 1));
        assertThat(count("report_information_responses")).isZero();
        assertThat(current().status()).isEqualTo(ReportStatus.REJECTED);
        assertStatus(() -> processing.respond(owner.user().id(), 0, id, new InformationResponseRequest("Tardía", 2L)),
                409);
        assertThat(count("report_status_changes")).isEqualTo(2);
    }

    @Test
    void permissionsRevalidateDatabaseAndNeverAllowSelfReviewEvenAdmin() throws Exception {
        var stranger = account(null);
        var admin = account("ADMIN");
        for (TokenDTO staff : List.of(operator, admin)) {
            UUID own = create(staff).reportId();
            assertStatus(() -> processing.review(staff.user().id(), 0, own, validate(0)), 403);
            jdbc.update("update reports set status='AWAITING_INFORMATION' where id=?", own);
            assertStatus(() -> processing.review(staff.user().id(), 0, own, review("REJECT", "Motivo", 0)), 403);
        }
        for (String route : List.of("reviews", "priority-decisions", "information-responses", "review-outcome")) {
            mvc.perform(get(path(route)).header("Authorization", bearer(stranger))).andExpect(status().isNotFound());
            mvc.perform(get(path(route))).andExpect(status().isUnauthorized());
        }
        mvc.perform(get(path("reviews")).header("Authorization", bearer(owner))).andExpect(status().isForbidden());
        mvc.perform(get(path("priority-decisions")).header("Authorization", bearer(owner)))
                .andExpect(status().isNotFound());
        assertStatus(() -> processing.review(owner.user().id(), 0, id, validate(0)), 403);
        jdbc.update("update users set active=false where id=?", operator.user().id());
        assertStatus(() -> processing.review(operator.user().id(), 0, id, validate(0)), 401);
        jdbc.update("update users set active=true,email_verified=false where id=?", operator.user().id());
        assertStatus(() -> processing.review(operator.user().id(), 0, id, validate(0)), 403);
        jdbc.update("update users set email_verified=true,token_version=1 where id=?", operator.user().id());
        mvc.perform(post(path("reviews")).header("Authorization", bearer(operator)).contentType(APPLICATION_JSON)
                .content(validateBody(0))).andExpect(status().isUnauthorized());
        assertStatus(() -> processing.review(operator.user().id(), 0, id, validate(0)), 401);
        processing.review(admin.user().id(), 0, id, validate(0));
    }

    @Test
    void nestedResourcesNeverCrossParentsAndPaginationRejectsUnknownParameters() throws Exception {
        var review = processing.review(operator.user().id(), 0, id, review("REQUEST_INFORMATION", "Datos", 0));
        var response = processing.respond(owner.user().id(), 0, id, new InformationResponseRequest("Respuesta", 1L));
        processing.review(operator.user().id(), 0, id, validate(2));
        var priority = processing.prioritize(operator.user().id(), 0, current().incidentId(),
                new PriorityRequest(IncidentPriority.HIGH, "Riesgo", 3L));
        UUID other = create(owner).reportId();
        for (String route : List.of("reviews/" + review.id(), "information-responses/" + response.id(),
                "priority-decisions/" + priority.id())) {
            mvc.perform(get("/api/v1/reports/" + other + "/" + route).header("Authorization", bearer(operator)))
                    .andExpect(status().isNotFound());
        }
        for (String route : List.of("reviews", "information-responses", "priority-decisions")) {
            for (String query : List.of("?page=0", "?pageSize=101", "?userId=" + owner.user().id())) {
                mvc.perform(get(path(route) + query).header("Authorization", bearer(operator)))
                        .andExpect(status().isBadRequest());
            }
        }
    }

    @Test
    void manualPriorityChangesOnlyBeforeDerivationAndNeverLeaksJustification() throws Exception {
        assertStatus(() -> processing.prioritize(operator.user().id(), 0, current().incidentId(), priority(0)), 409);
        processing.review(operator.user().id(), 0, id, validate(0));
        String before = ReportETags.format(json, current());
        var result = mvc.perform(post(path("priority-decisions")).header("Authorization", bearer(operator))
                .contentType(APPLICATION_JSON)
                .content("{\"priority\":\"HIGH\",\"justification\":\"Informe privado\",\"expectedIncidentVersion\":1}"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.source").value("MANUAL")).andReturn()
                .getResponse();
        mvc.perform(get(result.getHeader("Location")).header("Authorization", bearer(operator)))
                .andExpect(status().isOk());
        assertThat(ReportETags.format(json, current())).isNotEqualTo(before);
        assertStatus(() -> processing.prioritize(operator.user().id(), 0, current().incidentId(), priority(2)), 409);
        assertThat(count("priority_decisions")).isEqualTo(1);
        String history = json.writeValueAsString(reports.history(owner.user().id(), 0, id, 1, 20));
        assertThat(history).doesNotContain("Informe privado", operator.user().id().toString(), "MANUAL");
        for (String source : List.of("MANUAL", "ASSISTED")) {
            mvc.perform(post(path("priority-decisions")).header("Authorization", bearer(operator))
                    .contentType(APPLICATION_JSON)
                    .content("{\"priority\":\"LOW\",\"source\":\"" + source
                            + "\",\"justification\":\"abc\",\"expectedIncidentVersion\":2}"))
                    .andExpect(status().is(422));
        }
        processing.prioritize(operator.user().id(), 0, current().incidentId(),
                new PriorityRequest(IncidentPriority.CRITICAL, "Riesgo mayor", 2L));
        for (ReportStatus state : ReportStatus.values()) {
            if (state == ReportStatus.VALIDATED)
                continue;
            jdbc.update("update reports set status=? where id=?", state.name(), id);
            assertStatus(() -> processing.prioritize(operator.user().id(), 0, current().incidentId(), priority(3)),
                    409);
        }
        assertThat(count("priority_decisions")).isEqualTo(2);
    }

    @Test
    void priorityOrderingNullPlacementStableTiesAndTotalsAreSqlBased() throws Exception {
        for (IncidentPriority level : IncidentPriority.values()) {
            for (int i = 0; i < 2; i++) {
                var report = create(owner);
                jdbc.update("update incidents set priority=?,created_at='2026-01-01',updated_at=now() where id=?",
                        level.name(), report.incidentId());
            }
        }
        var desc = operational.list(operator.user().id(), 0, 1, 100, null, null, null, null, null, "priority,desc");
        assertThat(desc.data()).extracting(report -> report.priority()).containsExactly(IncidentPriority.CRITICAL,
                IncidentPriority.CRITICAL, IncidentPriority.HIGH, IncidentPriority.HIGH, IncidentPriority.MEDIUM,
                IncidentPriority.MEDIUM, IncidentPriority.LOW, IncidentPriority.LOW, null);
        var asc = operational.list(operator.user().id(), 0, 1, 100, null, null, null, null, null, "priority,asc");
        assertThat(asc.data().getFirst().priority()).isEqualTo(IncidentPriority.LOW);
        assertThat(asc.data().getLast().priority()).isNull();
        for (int i = 0; i < 8; i += 2) {
            assertThat(desc.data().get(i).incidentId().toString())
                    .isGreaterThan(desc.data().get(i + 1).incidentId().toString());
        }
        var page = operational.list(operator.user().id(), 0, 2, 1, null, null, null, null, IncidentPriority.HIGH,
                "priority,desc");
        assertThat(page.pagination().totalItems()).isEqualTo(2);
        assertThat(page.data()).hasSize(1);
        for (String query : List.of("?sort=title,asc", "?priority=WRONG", "?other=x")) {
            mvc.perform(get("/api/v1/incidents" + query).header("Authorization", bearer(operator)))
                    .andExpect(status().isBadRequest());
        }
    }

    @Test
    void unicodeBoundariesAndBodyLimitsApplyToAllThreePosts() throws Exception {
        for (String reason : new String[] { null, "ab", " ", "\u2003".repeat(3), "🚦".repeat(2001), "a\u0000b" }) {
            assertStatus(() -> processing.review(operator.user().id(), 0, id, review("REQUEST_INFORMATION", reason, 0)),
                    422);
        }
        processing.review(operator.user().id(), 0, id, review("REQUEST_INFORMATION", " 🚦".repeat(1000) + " ", 0));
        for (String message : new String[] { null, "ab", " ", "🚦".repeat(2001) }) {
            assertStatus(
                    () -> processing.respond(owner.user().id(), 0, id, new InformationResponseRequest(message, 1L)),
                    422);
        }
        processing.respond(owner.user().id(), 0, id, new InformationResponseRequest("🚦".repeat(2000), 1L));
        for (String route : List.of("reviews", "information-responses", "priority-decisions")) {
            mvc.perform(post(path(route)).header("Authorization", bearer(operator)).contentType(APPLICATION_JSON)
                    .content(" ".repeat(65537))).andExpect(status().isContentTooLarge());
        }
    }

    @Test
    void concurrentReviewsPrioritiesResponsesAndRejectionHaveSingleWinner() throws Exception {
        var second = account("ADMIN");
        race(() -> processing.review(operator.user().id(), 0, id, validate(0)),
                () -> processing.review(second.user().id(), 0, id, validate(0)));
        assertThat(count("report_reviews")).isEqualTo(1);
        race(() -> processing.prioritize(operator.user().id(), 0, current().incidentId(), priority(1)),
                () -> processing.prioritize(second.user().id(), 0, current().incidentId(),
                        new PriorityRequest(IncidentPriority.LOW, "Motivo", 1L)));
        assertThat(count("priority_decisions")).isEqualTo(1);
        id = create(owner).reportId();
        processing.review(operator.user().id(), 0, id, review("REQUEST_INFORMATION", "Datos", 0));
        race(() -> processing.respond(owner.user().id(), 0, id, new InformationResponseRequest("Respuesta uno", 1L)),
                () -> processing.respond(owner.user().id(), 0, id,
                        new InformationResponseRequest("Respuesta dos", 1L)));
        assertThat(count("report_information_responses")).isEqualTo(1);
        processing.review(operator.user().id(), 0, id, review("REQUEST_INFORMATION", "Más datos", 2));
        race(() -> processing.respond(owner.user().id(), 0, id, new InformationResponseRequest("Nueva respuesta", 3L)),
                () -> processing.review(second.user().id(), 0, id, review("REJECT", "No procede", 3)));
        assertThat(current().version()).isEqualTo(4);
        assertThat(
                jdbc.queryForObject("select count(*) from report_status_changes where report_id=?", Integer.class, id))
                        .isEqualTo(4);
    }

    /** Una corrección y una revisión con la misma lectura compiten por el mismo reporte. */
    @Test
    void correctionAndReviewCannotBothCommitFromVersionZero() throws Exception {
        String tag = ReportETags.format(json, current());
        var patch = new UpdateReportRequest();
        patch.setTitle("Título corregido");
        var gate = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var correction = pool.submit(() -> {
                gate.await(10, TimeUnit.SECONDS);
                try {
                    reports.patch(owner.user().id(), 0, id, tag, patch);
                    return 200;
                } catch (ApiException e) {
                    return e.status().value();
                }
            });
            var validation = pool.submit(() -> {
                gate.await(10, TimeUnit.SECONDS);
                try {
                    processing.review(operator.user().id(), 0, id, validate(0));
                    return 201;
                } catch (ApiException e) {
                    return e.status().value();
                }
            });
            assertThat(List.of(correction.get(20, TimeUnit.SECONDS), validation.get(20, TimeUnit.SECONDS)))
                    .isIn(List.of(200, 409), List.of(412, 201));
        }
        assertThat(current().version()).isOne();
        assertThat(count("report_reviews")).isEqualTo(current().status() == ReportStatus.VALIDATED ? 1 : 0);
    }

    /** Una revisión bloqueada detrás de la revocación revalida el rol antes de decidir. */
    @Test
    void concurrentRevocationPreventsQueuedReview() throws Exception {
        var started = new java.util.concurrent.CountDownLatch(1);
        try (var pool = Executors.newSingleThreadExecutor()) {
            var attempt = new TransactionTemplate(transactions).execute(tx -> {
                UUID actor = operator.user().id();
                jdbc.queryForObject("select id from users where id=? for update", UUID.class, actor);
                jdbc.update("delete from user_roles where user_id=? and role_code='OPERATOR'", actor);
                var queued = pool.submit(() -> {
                    started.countDown();
                    assertStatus(() -> processing.review(actor, 0, id, validate(0)), 404);
                });
                try {
                    assertThat(started.await(10, TimeUnit.SECONDS)).isTrue();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(e);
                }
                return queued;
            });
            attempt.get(20, TimeUnit.SECONDS);
        }
        assertThat(current().version()).isZero();
        assertThat(count("report_reviews")).isZero();
    }

    @Test
    void auditFailureRollsBackAggregateAndAllDependentRecords() {
        jdbc.execute(
                "alter table audit_events add constraint fail_processing check(action not in ('REPORT_REVIEWED','INCIDENT_PRIORITY_CHANGED','REPORT_INFORMATION_RESPONDED')) not valid");
        try {
            assertThatThrownBy(() -> processing.review(operator.user().id(), 0, id, validate(0)))
                    .isInstanceOf(RuntimeException.class);
            assertThat(current().version()).isZero();
            assertThat(current().category()).isNull();
            assertThat(count("report_reviews")).isZero();
            assertThat(count("report_status_changes")).isZero();
        } finally {
            jdbc.execute("alter table audit_events drop constraint fail_processing");
        }
        processing.review(operator.user().id(), 0, id, review("REQUEST_INFORMATION", "Datos", 0));
        jdbc.execute(
                "alter table audit_events add constraint fail_processing check(action <> 'REPORT_INFORMATION_RESPONDED') not valid");
        try {
            assertThatThrownBy(
                    () -> processing.respond(owner.user().id(), 0, id, new InformationResponseRequest("Respuesta", 1L)))
                            .isInstanceOf(RuntimeException.class);
            assertThat(count("report_information_responses")).isZero();
            assertThat(current().version()).isEqualTo(1);
        } finally {
            jdbc.execute("alter table audit_events drop constraint fail_processing");
        }
    }

    @Test
    void strictJsonRejectsFractionalVersionsDuplicateKeysAndUnknownIdentity() throws Exception {
        mvc.perform(post(path("reviews")).header("Authorization", bearer(operator)).contentType(APPLICATION_JSON)
                .content(validateBody(0).replace("\"VALIDATE\"", "0"))).andExpect(status().isBadRequest());
        for (String value : List.of("0.5", "\"0\"", "true", "9223372036854775808")) {
            mvc.perform(post(path("reviews")).header("Authorization", bearer(operator)).contentType(APPLICATION_JSON)
                    .content(validateBody(0).replace("\"expectedReportVersion\":0",
                            "\"expectedReportVersion\":" + value)))
                    .andExpect(status().isBadRequest());
        }
        mvc.perform(post(path("reviews")).header("Authorization", bearer(operator)).contentType(APPLICATION_JSON)
                .content(validateBody(0).replace("}", ",\"decision\":\"REJECT\"}"))).andExpect(status().isBadRequest());
        mvc.perform(
                post(path("information-responses")).header("Authorization", bearer(owner)).contentType(APPLICATION_JSON)
                        .content("{\"message\":\"Respuesta\",\"expectedReportVersion\":0,\"author\":\""
                                + owner.user().id() + "\"}"))
                .andExpect(status().is(422));
    }

    @Test
    void validationExplicitlyConfirmsAnExistingActiveCategoryAndPriorityRequiresText() throws Exception {
        jdbc.update("update incidents set category_id=? where id=?", category, current().incidentId());
        processing.review(operator.user().id(), 0, id, validate(0));
        assertThat(current().category().id()).isEqualTo(category);
        assertThat(current().priority()).isNull();
        for (String text : new String[] { null, "ab", " ", "🚦".repeat(2001) }) {
            assertStatus(() -> processing.prioritize(operator.user().id(), 0, current().incidentId(),
                    new PriorityRequest(IncidentPriority.HIGH, text, 1L)), 422);
        }
        assertStatus(() -> processing.prioritize(operator.user().id(), 0, current().incidentId(),
                new PriorityRequest(null, "Motivo", 1L)), 422);
        processing.prioritize(operator.user().id(), 0, current().incidentId(),
                new PriorityRequest(IncidentPriority.LOW, "🚦".repeat(2000), 1L));
        assertThat(processing.priorities(operator.user().id(), 0, current().incidentId(), 1, 20).data().getFirst()
                .justification()).isEqualTo("🚦".repeat(2000));
    }

    @Test
    void departmentalMembershipNeverGrantsGlobalProcessingPermissions() throws Exception {
        for (String role : List.of("TECHNICIAN", "DEPARTMENT_COORDINATOR")) {
            var user = account(null);
            UUID department = UUID.randomUUID();
            jdbc.update("insert into departments(id,name,code) values(?,?,?)", department, "Dept " + department,
                    "D" + department.toString().substring(0, 8).toUpperCase(java.util.Locale.ROOT));
            jdbc.update(
                    "insert into department_memberships(id,user_id,department_id,role_code,joined_at) values(uuidv7(),?,?,?,now())",
                    user.user().id(), department, role);
            assertStatus(() -> processing.review(user.user().id(), 0, id, validate(0)), 404);
            assertStatus(() -> processing.reviews(user.user().id(), 0, id, 1, 20), 404);
            var ownReport = create(user);
            UUID own = ownReport.reportId();
            assertStatus(() -> processing.review(user.user().id(), 0, own, validate(0)), 403);
            mvc.perform(get("/api/v1/incidents/" + ownReport.incidentId() + "/priority-decisions")
                    .header("Authorization", bearer(user))).andExpect(status().isNotFound());
        }
    }

    @Test
    void assignedDepartmentBlocksPriorityEvenIfStatusStillValidated() {
        processing.review(operator.user().id(), 0, id, validate(0));
        UUID department = UUID.randomUUID();
        jdbc.update("insert into departments(id,name,code) values(?,?,?)", department, "Dept " + department,
                "D" + department.toString().substring(0, 8).toUpperCase(java.util.Locale.ROOT));
        jdbc.update(
                "update incidents set assigned_department_id=?,status='ASSIGNED_TO_DEPARTMENT',priority='HIGH' where id=?",
                department, current().incidentId());
        assertStatus(() -> processing.prioritize(operator.user().id(), 0, current().incidentId(), priority(1)), 403);
        assertThat(count("priority_decisions")).isZero();
    }

    @Test
    void priorityAndDeferredCommitFailuresNeverReturnCreatedOrLeaveRows() throws Exception {
        processing.review(operator.user().id(), 0, id, validate(0));
        jdbc.execute(
                "alter table audit_events add constraint fail_priority check(action <> 'INCIDENT_PRIORITY_CHANGED') not valid");
        try {
            assertThatThrownBy(
                    () -> processing.prioritize(operator.user().id(), 0, current().incidentId(), priority(1)))
                            .isInstanceOf(RuntimeException.class);
            assertThat(current().priority()).isNull();
            assertThat(current().version()).isEqualTo(1);
            assertThat(count("priority_decisions")).isZero();
        } finally {
            jdbc.execute("alter table audit_events drop constraint fail_priority");
        }
        id = create(owner).reportId();
        jdbc.execute(
                "create function fail_review_commit() returns trigger language plpgsql as $$ begin raise exception 'synthetic failure'; end $$");
        jdbc.execute(
                "create constraint trigger fail_review_commit after insert on report_reviews deferrable initially deferred for each row execute function fail_review_commit()");
        try {
            mvc.perform(post(path("reviews")).header("Authorization", bearer(operator)).contentType(APPLICATION_JSON)
                    .content(validateBody(0))).andExpect(status().isInternalServerError());
            assertThat(current().version()).isZero();
            assertThat(jdbc.queryForObject("select count(*) from report_reviews where report_id=?", Integer.class, id))
                    .isZero();
            assertThat(jdbc.queryForObject("select count(*) from report_status_changes where report_id=?",
                    Integer.class, id)).isZero();
        } finally {
            jdbc.execute("drop trigger fail_review_commit on report_reviews");
            jdbc.execute("drop function fail_review_commit()");
        }
    }

    @Test
    void categoryDeactivationLockPreventsValidationAgainstAnInactiveSnapshot() throws Exception {
        var locked = new java.util.concurrent.CountDownLatch(1);
        var release = new java.util.concurrent.CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var deactivate = executor.submit(() -> new TransactionTemplate(transactions).executeWithoutResult(tx -> {
                jdbc.queryForObject("select id from categories where id=? for update", UUID.class, category);
                locked.countDown();
                try {
                    if (!release.await(10, TimeUnit.SECONDS))
                        throw new AssertionError("timeout");
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(e);
                }
                jdbc.update("update categories set active=false where id=?", category);
            }));
            assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();
            var validate = executor.submit(() -> {
                try {
                    processing.review(operator.user().id(), 0, id, validate(0));
                    return 201;
                } catch (ApiException e) {
                    return e.status().value();
                }
            });
            release.countDown();
            deactivate.get(20, TimeUnit.SECONDS);
            assertThat(validate.get(20, TimeUnit.SECONDS)).isEqualTo(422);
        } finally {
            release.countDown();
        }
        assertThat(current().status()).isEqualTo(ReportStatus.REPORTED);
        assertThat(count("report_reviews")).isZero();
    }

    @Test
    void historyQueriesFetchToOneAssociationsWithoutNPlusOne() {
        for (int i = 0; i < 12; i++) {
            processing.review(operator.user().id(), 0, id, review("REQUEST_INFORMATION", "Datos " + i, i * 2));
            processing.respond(owner.user().id(), 0, id,
                    new InformationResponseRequest("Respuesta " + i, (long) i * 2 + 1));
        }
        var statistics = entityManagerFactory.unwrap(org.hibernate.SessionFactory.class).getStatistics();
        statistics.setStatisticsEnabled(true);
        try {
            statistics.clear();
            var page = processing.reviews(operator.user().id(), 0, id, 1, 10);
            assertThat(page.data()).hasSize(10);
            assertThat(page.pagination().totalItems()).isEqualTo(12);
            assertThat(statistics.getPrepareStatementCount()).isLessThanOrEqualTo(5);
            statistics.clear();
            assertThat(processing.responses(owner.user().id(), 0, id, 1, 10).data()).hasSize(10);
            assertThat(statistics.getPrepareStatementCount()).isLessThanOrEqualTo(5);
        } finally {
            statistics.setStatisticsEnabled(false);
        }
    }

    /**
     * Los motivos públicos sobreviven al saneamiento; las identidades y justificaciones no.
     */
    @Test
    void publicHistoryKeepsReasonsButNeverMunicipalIdentityOrPriorityJustification() throws Exception {
        String employeeName = "Revisor sintético privado";
        jdbc.update("update users set display_name=? where id=?", employeeName, operator.user().id());
        processing.review(operator.user().id(), 0, id, review("REQUEST_INFORMATION", "Aclare el punto exacto", 0));
        processing.respond(owner.user().id(), 0, id, new InformationResponseRequest("Entrada norte del parque", 1L));
        processing.review(operator.user().id(), 0, id, review("REJECT", "Fuera del ámbito municipal", 2));
        var rejected = mvc.perform(get(path("history")).header("Authorization", bearer(owner)))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data[1].details.reason").value("Aclare el punto exacto"))
                .andExpect(jsonPath("$.data[2].actor.id").value(owner.user().id().toString()))
                .andExpect(jsonPath("$.data[3].details.reason").value("Fuera del ámbito municipal")).andReturn()
                .getResponse().getContentAsString();
        assertThat(rejected).doesNotContain(operator.user().id().toString(), employeeName);
        assertThat(json.readTree(rejected).get("data").get(1).has("actor")).isFalse();
        assertThat(json.readTree(rejected).get("data").get(3).has("actor")).isFalse();
        id = create(owner).reportId();
        processing.review(operator.user().id(), 0, id, validate(0));
        processing.prioritize(operator.user().id(), 0, current().incidentId(),
                new PriorityRequest(IncidentPriority.HIGH, "Justificación solo interna", 1L));
        var prioritized = mvc.perform(get(path("history")).header("Authorization", bearer(owner)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data[2].eventType").value("PRIORITY_CHANGED"))
                .andExpect(jsonPath("$.data[2].details.priority").value("HIGH")).andReturn().getResponse()
                .getContentAsString();
        assertThat(prioritized).doesNotContain(operator.user().id().toString(), employeeName,
                "Justificación solo interna");
        assertThat(json.readTree(prioritized).get("data").get(2).has("actor")).isFalse();
        mvc.perform(get(path("priority-decisions")).header("Authorization", bearer(operator)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].decidedBy.id").value(operator.user().id().toString()))
                .andExpect(jsonPath("$.data[0].justification").value("Justificación solo interna"));
    }

    /** Cubre las dos bandejas y las proyecciones al entrar, transferir y revisar un reporte tardío. */
    @Test
    void routingTransferAndLateReportsFollowCurrentDepartment() throws Exception {
        UUID parent = current().incidentId(), unit = department(), next = department(), actor = operator.user().id();
        var coordinator = account(null);
        coordinate(coordinator, unit);
        var validated = processing.review(actor, 0, id, validate(0));
        assertStatus(() -> processing.refer(actor, 0, parent, referral(unit, 1)), 409);
        processing.prioritize(actor, 0, parent, priority(1));
        mvc.perform(get("/api/v1/incidents").param("readyForRouting", "true").header("Authorization", bearer(operator)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.pagination.totalItems").value(1));
        var routed = processing.refer(actor, 0, parent, referral(unit, 2));
        assertThat(routed.assignedDepartment().id()).isEqualTo(unit);
        assertThat(routed.version()).isEqualTo(3);
        assertThat(processing.refer(actor, 0, parent, referral(unit, 3))).isEqualTo(routed);
        assertStatus(() -> processing.refer(actor, 0, parent, referral(unit, 2)), 409);
        var first = processing.referrals(actor, 0, parent, 1, 20).data().getFirst();
        assertThat(first.fromDepartment()).isNull();
        assertThat(first.categoryId()).isEqualTo(category);
        assertThat(first.referredBy().id()).isEqualTo(actor);
        assertStatus(() -> processing.referrals(coordinator.user().id(), 0, parent, 1, 20), 403);
        assertStatus(() -> processing.review(coordinator.user().id(), 0, id, validated.id()), 403);
        var hidden = create(owner);
        var move = move(hidden, parent, 3);
        duplicates.associate(actor, 0, hidden.reportId(), move);
        UUID staff = coordinator.user().id();
        assertThat(operational.get(staff, 0, parent).reportCount()).isNull();
        assertThat(reports.members(staff, 0, parent, 1, 1, null).pagination().totalItems()).isEqualTo(1);
        assertThat(reports.members(staff, 0, parent, 1, 10, ReportStatus.REPORTED).data()).isEmpty();
        for (String suffix : List.of("", "/history", "/review-outcome", "/information-responses", "/attachments")) {
            mvc.perform(
                    get("/api/v1/reports/" + hidden.reportId() + suffix).header("Authorization", bearer(coordinator)))
                    .andExpect(status().isNotFound());
        }
        mvc.perform(get("/api/v1/incidents/departmental").header("Authorization", bearer(coordinator)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data[0].validatedReportCount").value(1))
                .andExpect(jsonPath("$.data[0].reportCount").doesNotExist());
        mvc.perform(get("/api/v1/reports/" + id).header("Authorization", bearer(coordinator)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.reporter").doesNotExist());
        assertThat(reports.history(staff, 0, id, 1, 20).data()).allSatisfy(e -> assertThat(e.actor()).isNull());
        var priority = processing.prioritize(staff, 0, parent,
                new PriorityRequest(IncidentPriority.LOW, "Menor riesgo", 4L));
        assertThat(priority.departmentId()).isEqualTo(unit);
        assertThat(processing.priorities(staff, 0, parent, 1, 10).data()).hasSize(2);
        var off = new PatchDepartmentRequest();
        off.setActive(false);
        assertStatus(() -> departments.patch(unit, off), 409);
        var transferred = processing.refer(actor, 0, parent, referral(next, 5));
        assertThat(transferred.priority()).isEqualTo(IncidentPriority.LOW);
        assertThat(count("incident_status_changes")).isOne();
        assertThat(count("department_referrals")).isEqualTo(2);
        assertStatus(() -> operational.get(staff, 0, parent), 404);
        departments.patch(unit, off);
        var extra = review("VALIDATE", null, 1);
        processing.review(actor, 0, hidden.reportId(), extra);
        var history = reports.history(owner.user().id(), 0, hidden.reportId(), 1, 20);
        assertThat(history.data()).extracting(e -> e.eventType()).contains("DEPARTMENT_TRANSFERRED", "PRIORITY_CHANGED")
                .doesNotContain("DEPARTMENT_REFERRED");
        assertThat(history.data()).filteredOn(e -> e.eventType().startsWith("DEPARTMENT")).allSatisfy(e -> {
            assertThat(e.actor()).isNull();
            assertThat(e.details()).containsOnlyKeys("departmentId", "departmentName");
        });
        assertThat(processing.referral(actor, 0, parent, first.id()).toDepartment().id()).isEqualTo(unit);
    }

    /** Conserva las decisiones del origen, exige categoría en Z03 y permite la asociación propia. */
    @Test
    void archiveAndClassificationAreAtomicAndIndependentOfTheRanking() {
        UUID actor = operator.user().id(), original = current().incidentId();
        processing.review(actor, 0, id, validate(0));
        var oldPriority = processing.prioritize(actor, 0, original, priority(1));
        ReportDTO target = create(operator);
        UUID destination = target.incidentId();
        jdbc.update("update incidents set latitude=-80 where id=?", destination);
        jdbc.update("update reports set latitude=-80 where id=?", target.reportId());
        assertThat(duplicates.candidates(actor, 0, id)).isEmpty();
        var req = move(reports.get(actor, 0, id), destination, 0);
        assertStatus(() -> duplicates.associate(actor, 0, id, req), 422);
        req.setCategoryId(category);
        int events = count("audit_events");
        var moved = duplicates.associate(actor, 0, id, req);
        assertThat(moved.incidentId()).isEqualTo(destination);
        assertThat(moved.reportId()).isEqualTo(id);
        assertThat(moved.status()).isEqualTo(ReportStatus.VALIDATED);
        assertThat(moved.priority()).isNull();
        assertThat(moved.associatedAt()).isAfter(moved.createdAt());
        assertThat(count("audit_events")).isEqualTo(events);
        assertThat(jdbc.queryForObject("select merged_into_id from incidents where id=?", UUID.class, original))
                .isEqualTo(destination);
        assertThat(jdbc.queryForObject("select incident_id from priority_decisions where id=?", UUID.class,
                oldPriority.id())).isEqualTo(original);
        assertStatus(() -> operational.get(actor, 0, original), 404);
        assertStatus(() -> processing.priorities(actor, 0, original, 1, 10), 404);
        assertStatus(() -> duplicates.candidates(actor, 0, id), 409);
        assertStatus(() -> processing.prioritize(actor, 0, destination, priority(1)), 403);
        var own = create(operator);
        var ownMove = move(own, destination, 1);
        ownMove.setCategoryId(null);
        assertStatus(() -> duplicates.associate(actor, 0, own.reportId(), ownMove), 422);
        duplicates.associate(actor, 0, own.reportId(), move(own, destination, 1));
        assertThat(jdbc.queryForObject("select count(*) from incidents where id=?", Integer.class, own.incidentId()))
                .isZero();
        assertStatus(() -> processing.review(actor, 0, own.reportId(), review("REJECT", "Motivo válido", 1)), 403);
        assertStatus(() -> duplicates.associate(actor, 0, id, req), 409);
    }

    /** Dos traslados simultáneos compiten por el mismo origen y dos primeras validaciones por la categoría común. */
    @Test
    void concurrentAssociationsAndFirstValidationsCommitOnce() throws Exception {
        var admin = account("ADMIN");
        var a = create(owner);
        var b = create(owner);
        var source = current();
        race(() -> duplicates.associate(operator.user().id(), 0, id, move(source, a.incidentId(), 0)),
                () -> duplicates.associate(admin.user().id(), 0, id, move(source, b.incidentId(), 0)));
        ReportDTO moved = current();
        var peer = a.incidentId().equals(moved.incidentId()) ? a : b;
        var first = validate(0);
        first.setExpectedIncidentVersion(1L);
        var alternative = validate(1);
        alternative.setExpectedIncidentVersion(1L);
        UUID different = jdbc.queryForObject("insert into categories(name) values(?) returning id", UUID.class,
                "Alternativa " + id);
        alternative.setCategoryId(different);
        var statuses = compete(() -> processing.review(operator.user().id(), 0, peer.reportId(), first),
                () -> processing.review(admin.user().id(), 0, id, alternative));
        assertThat(statuses).contains(200);
        assertThat(statuses).anyMatch(v -> v == 409 || v == 422);
        assertThat(count("report_reviews")).isOne();
        assertThat(operational.get(operator.user().id(), 0, moved.incidentId()).validatedReportCount()).isOne();
    }

    /** Un rechazo de SQL tras cambiar la FK o la unidad revierte cabecera, versiones e historiales. */
    @Test
    void deferredFailuresRollBackAssociationAndReferral() {
        var source = current();
        var dest = create(owner);
        UUID actor = operator.user().id();
        jdbc.execute("""
                create function fail_delete_test() returns trigger language plpgsql as $$
                begin raise exception 'simulated failure'; end; $$
                """);
        jdbc.execute(
                "create trigger fail_delete before delete on incidents for each row execute function fail_delete_test()");
        try {
            assertThatThrownBy(() -> duplicates.associate(actor, 0, id, move(source, dest.incidentId(), 0)))
                    .isInstanceOf(RuntimeException.class);
        } finally {
            jdbc.execute("drop trigger fail_delete on incidents");
            jdbc.execute("drop function fail_delete_test()");
        }
        assertThat(current()).isEqualTo(source);
        assertThat(operational.get(actor, 0, dest.incidentId()).version()).isZero();
        processing.review(actor, 0, id, validate(0));
        processing.prioritize(actor, 0, source.incidentId(), priority(1));
        UUID unit = department();
        jdbc.execute("alter table incident_status_changes add constraint fail_test check (false) not valid");
        try {
            assertThatThrownBy(() -> processing.refer(actor, 0, source.incidentId(), referral(unit, 2)))
                    .isInstanceOf(RuntimeException.class);
        } finally {
            jdbc.execute("alter table incident_status_changes drop constraint fail_test");
        }
        assertThat(count("department_referrals")).isZero();
        assertThat(operational.get(actor, 0, source.incidentId()).version()).isEqualTo(2);
    }

    /** Bloqueos del catálogo y del expediente serializan entrada, transferencia y prioridades incompatibles. */
    @Test
    void departmentDeactivationAndTransfersSerializeWithOperationalDecisions() throws Exception {
        UUID actor = operator.user().id(), parent = current().incidentId(), unit = department(), second = department();
        processing.review(actor, 0, id, validate(0));
        processing.prioritize(actor, 0, parent, priority(1));
        var off = new PatchDepartmentRequest();
        off.setActive(false);
        var result = compete(() -> processing.refer(actor, 0, parent, referral(unit, 2)),
                () -> departments.patch(unit, off));
        assertThat(result).contains(200);
        assertThat(result).anyMatch(v -> v == 409 || v == 422);
        if (operational.get(actor, 0, parent).assignedDepartment() == null) {
            var on = new PatchDepartmentRequest();
            on.setActive(true);
            departments.patch(unit, on);
            processing.refer(actor, 0, parent, referral(unit, 2));
        }
        var coordinator = account(null);
        coordinate(coordinator, unit);
        result = compete(() -> processing.refer(actor, 0, parent, referral(second, 3)),
                () -> processing.prioritize(coordinator.user().id(), 0, parent,
                        new PriorityRequest(IncidentPriority.LOW, "Cambio local", 3L)));
        assertThat(result).contains(200);
        assertThat(result).anyMatch(v -> v == 404 || v == 409);
        assertThat(operational.get(actor, 0, parent).version()).isEqualTo(4);
    }

    @Test
    void httpAssociationChecksBodyVariantsVersionsAndEtag() throws Exception {
        var source = current();
        var target = create(owner);
        String url = path("incident");
        String candidateUrl = path("duplicate-candidates");
        String payload = """
                {"sourceIncidentId":"%s","incidentId":"%s","expectedReportVersion":0,
                 "expectedSourceIncidentVersion":0,"expectedTargetIncidentVersion":0}
                """.formatted(source.incidentId(), target.incidentId()).trim();
        mvc.perform(get(candidateUrl)).andExpect(status().isUnauthorized());
        mvc.perform(get(candidateUrl).header("Authorization", bearer(owner))).andExpect(status().isForbidden());
        mvc.perform(get(candidateUrl).header("Authorization", bearer(operator))).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].candidateIncidentId").value(target.incidentId().toString()));
        mvc.perform(put(url).contentType(APPLICATION_JSON).header("Authorization", bearer(operator)).content("{"))
                .andExpect(status().isBadRequest());
        for (String field : List.of("categoryPresent", "coordinates")) {
            mvc.perform(put(url).contentType(APPLICATION_JSON).header("Authorization", bearer(operator))
                    .content(payload.replace("}", ",\"" + field + "\":true}"))).andExpect(status().is(422))
                    .andExpect(jsonPath("$.code").value("UNKNOWN_PROPERTY"));
        }
        mvc.perform(put(url).contentType(APPLICATION_JSON).header("Authorization", bearer(operator))
                .content(payload + " ".repeat(65536))).andExpect(status().is(413));
        mvc.perform(put(url).contentType(APPLICATION_JSON).header("Authorization", bearer(operator))
                .content(payload.replace("}", ",\"categoryId\":null}"))).andExpect(status().is(422));
        mvc.perform(put(url).contentType(APPLICATION_JSON).header("Authorization", bearer(operator))
                .content(payload.replace(target.incidentId().toString(), source.incidentId().toString())))
                .andExpect(status().isConflict());
        mvc.perform(put(url).contentType(APPLICATION_JSON).header("Authorization", bearer(operator)).content(payload))
                .andExpect(status().isOk()).andExpect(header().exists("ETag"))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.incidentId").value(target.incidentId().toString()));
        mvc.perform(put(url).contentType(APPLICATION_JSON).header("Authorization", bearer(operator)).content(payload))
                .andExpect(status().isConflict());
    }

    @Test
    void firstRoutingRechecksReviewQueueCatalogueAndOwnConflictInSqlAndInCommand() throws Exception {
        UUID parent = current().incidentId(), actor = operator.user().id(), unit = department();
        var late = create(operator);
        var admin = account("ADMIN");
        processing.review(actor, 0, id, validate(0));
        processing.prioritize(actor, 0, parent, priority(1));
        var statuses = compete(() -> duplicates.associate(admin.user().id(), 0, late.reportId(), move(late, parent, 2)),
                () -> processing.refer(actor, 0, parent, referral(unit, 2)));
        assertThat(statuses).containsExactlyInAnyOrder(200, 409);
        if (operational.get(actor, 0, parent).assignedDepartment() != null) {
            duplicates.associate(admin.user().id(), 0, late.reportId(), move(late, parent, 3));
            assertStatus(() -> processing.refer(actor, 0, parent, referral(department(), 4)), 403);
            return;
        }
        assertStatus(() -> processing.refer(actor, 0, parent, referral(unit, 3)), 403);
        assertStatus(() -> processing.refer(admin.user().id(), 0, parent, referral(unit, 3)), 409);
    }

    @Test
    void rejectedOwnReportReleasesRoutingAndInactiveClassificationRequiresReplacement() throws Exception {
        UUID parent = current().incidentId(), actor = operator.user().id(), unit = department();
        var admin = account("ADMIN");
        var late = create(operator);
        processing.review(actor, 0, id, validate(0));
        processing.prioritize(actor, 0, parent, priority(1));
        duplicates.associate(admin.user().id(), 0, late.reportId(), move(late, parent, 2));
        processing.review(admin.user().id(), 0, late.reportId(), review("REJECT", "Otro aviso", 1));
        mvc.perform(get("/api/v1/incidents").param("reviewComplete", "true").param("unassigned", "true")
                .header("Authorization", bearer(operator))).andExpect(status().isOk())
                .andExpect(jsonPath("$.pagination.totalItems").value(1));
        jdbc.update("update categories set active=false");
        mvc.perform(get("/api/v1/incidents").param("readyForRouting", "true").header("Authorization", bearer(operator)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.pagination.totalItems").value(0));
        assertStatus(() -> processing.refer(actor, 0, parent, referral(unit, 4)), 422);
        UUID replacement = jdbc.queryForObject("insert into categories(name) values(?) returning id", UUID.class,
                "Activa " + id);
        var req = referral(unit, 4);
        req.setCategoryId(replacement);
        processing.refer(actor, 0, parent, req);
        var decision = processing.referrals(actor, 0, parent, 1, 1).data().getFirst();
        assertThat(decision.previousCategoryId()).isEqualTo(category);
        assertThat(decision.categoryId()).isEqualTo(replacement);
    }

    @Test
    void revocationAndPriorityShareTheAccountLock() throws Exception {
        UUID parent = current().incidentId(), actor = operator.user().id(), unit = department();
        processing.review(actor, 0, id, validate(0));
        processing.prioritize(actor, 0, parent, priority(1));
        processing.refer(actor, 0, parent, referral(unit, 2));
        var coordinator = account(null);
        coordinate(coordinator, unit);
        UUID userId = coordinator.user().id();
        UUID membership = jdbc.queryForObject("select id from department_memberships where user_id=?", UUID.class,
                userId);
        var results = compete(
                () -> processing.prioritize(userId, 0, parent,
                        new PriorityRequest(IncidentPriority.LOW, "Cambio local", 3L)),
                () -> memberships.end(membership, java.time.Instant.now()));
        assertThat(results.getLast()).isEqualTo(200);
        assertThat(results.getFirst()).isIn(200, 404);
        assertThat(count("priority_decisions")).isEqualTo(results.getFirst() == 200 ? 2 : 1);
        assertStatus(() -> operational.get(userId, 0, parent), 404);
    }

    @Test
    void movesSerializeAgainstReviewResponseAndOwnerCorrection() throws Exception {
        var admin = account("ADMIN");
        for (String action : List.of("review", "request", "response", "patch")) {
            var source = create(owner);
            var target = create(owner);
            UUID report = source.reportId();
            if (action.equals("response"))
                processing.review(operator.user().id(), 0, report,
                        review("REQUEST_INFORMATION", "Indica la altura", 0));
            var snapshot = reports.get(admin.user().id(), 0, report);
            var change = new UpdateReportRequest();
            change.setTitle("Pavimento corregido");
            String etag = ReportETags.format(json, reports.get(owner.user().id(), 0, report));
            Callable<?> edit = switch (action) {
            case "review" -> () -> processing.review(operator.user().id(), 0, report, validate(0));
            case "request" -> () -> processing.review(operator.user().id(), 0, report,
                    review("REQUEST_INFORMATION", "Indica la altura", 0));
            case "response" -> () -> processing.respond(owner.user().id(), 0, report,
                    new InformationResponseRequest("Frente al número doce", 1L));
            default -> () -> reports.patch(owner.user().id(), 0, report, etag, change);
            };
            var result = compete(
                    () -> duplicates.associate(admin.user().id(), 0, report, move(snapshot, target.incidentId(), 0)),
                    edit);
            assertThat(result).contains(200);
            assertThat(result).anyMatch(v -> v == 409 || v == 412);
            var actual = reports.get(admin.user().id(), 0, report);
            assertThat(actual.version()).isEqualTo(snapshot.version() + 1);
            assertThat(actual.incidentId())
                    .isEqualTo(result.getFirst() == 200 ? target.incidentId() : source.incidentId());
        }
    }

    @Test
    void oppositeMovesLockParentsInTheSameOrder() throws Exception {
        var left = current();
        var right = create(owner);
        var admin = account("ADMIN");
        var result = compete(
                () -> duplicates.associate(operator.user().id(), 0, left.reportId(), move(left, right.incidentId(), 0)),
                () -> duplicates.associate(admin.user().id(), 0, right.reportId(), move(right, left.incidentId(), 0)));
        assertThat(result).contains(200);
        assertThat(result).anyMatch(status -> status == 404 || status == 409);
        assertThat(count("incidents")).isOne();
        assertThat(count("reports")).isEqualTo(2);
        assertThat(reports.get(admin.user().id(), 0, right.reportId()).incidentId()).isEqualTo(current().incidentId());
    }

    @Test
    void routesValidateVersionsBodiesAndHistoricalParentBeforeReturningData() throws Exception {
        UUID parent = current().incidentId(), unit = department(), actor = operator.user().id();
        String url = "/api/v1/incidents/" + parent + "/department";
        String request = """
                {"departmentId":"%s","expectedIncidentVersion":2,"reason":"Atención de pavimento"}
                """.formatted(unit).trim();
        processing.review(actor, 0, id, validate(0));
        processing.prioritize(actor, 0, parent, priority(1));
        mvc.perform(put(url).header("Authorization", bearer(operator)).contentType(APPLICATION_JSON)
                .content(request + " ".repeat(65536))).andExpect(status().is(413));
        mvc.perform(put(url).header("Authorization", bearer(operator)).contentType(APPLICATION_JSON)
                .content(request.replace(unit.toString(), UUID.randomUUID().toString()))).andExpect(status().is(422));
        mvc.perform(put(url).header("Authorization", bearer(operator)).contentType(APPLICATION_JSON)
                .content(request.replace("Atención de pavimento", "  "))).andExpect(status().is(422));
        mvc.perform(put(url).header("Authorization", bearer(operator)).contentType(APPLICATION_JSON).content(request))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.assignedDepartment.code").exists()).andExpect(jsonPath("$.version").value(3));
        var decision = processing.referrals(actor, 0, parent, 1, 5).data().getFirst();
        var other = create(owner);
        mvc.perform(get("/api/v1/incidents/" + other.incidentId() + "/department-referrals/" + decision.id())
                .header("Authorization", bearer(operator))).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/incidents").param("departmentId", unit.toString()).param("unassigned", "false")
                .header("Authorization", bearer(operator))).andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/incidents").param("unassigned", "false").param("pageSize", "1").header("Authorization",
                bearer(operator))).andExpect(status().isOk()).andExpect(jsonPath("$.pagination.totalItems").value(1));
        for (String state : List.of("WORK_ASSIGNED", "IN_PROGRESS", "RESOLVED", "CLOSED")) {
            jdbc.update("update incidents set status=? where id=?", state, parent);
            assertStatus(() -> processing.refer(actor, 0, parent, referral(department(), 3)), 409);
            assertStatus(() -> processing.prioritize(actor, 0, parent,
                    new PriorityRequest(IncidentPriority.LOW, "Ajuste municipal", 3L)), 409);
            if (state.equals("RESOLVED") || state.equals("CLOSED")) {
                assertStatus(() -> duplicates.associate(actor, 0, other.reportId(), move(other, parent, 3)), 409);
            }
        }
        assertThat(count("department_referrals")).isOne();
        assertThat(count("incident_status_changes")).isOne();
    }

    @Test
    void coordinatedReaderCanFollowValidatedResponsesWithoutIdentitiesOrInternalReviews() throws Exception {
        UUID actor = operator.user().id(), parent = current().incidentId(), unit = department();
        var coordinator = account(null);
        var technician = account(null);
        coordinate(coordinator, unit);
        jdbc.update("insert into department_memberships values(uuidv7(),?,?,'TECHNICIAN',now(),null)",
                technician.user().id(), unit);
        var request = processing.review(actor, 0, id, review("REQUEST_INFORMATION", "Indica la altura", 0));
        var response = processing.respond(owner.user().id(), 0, id,
                new InformationResponseRequest("Frente al número cinco", 1L));
        processing.review(actor, 0, id, validate(2));
        processing.prioritize(actor, 0, parent, priority(3));
        processing.refer(actor, 0, parent, referral(unit, 4));
        for (String suffix : List.of("information-responses", "information-responses/" + response.id(), "history",
                "review-outcome")) {
            var result = mvc.perform(get(path(suffix)).header("Authorization", bearer(coordinator)))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
            assertThat(result).doesNotContain(owner.user().id().toString(), owner.user().displayName());
            mvc.perform(get(path(suffix)).header("Authorization", bearer(technician))).andExpect(status().isNotFound());
        }
        for (String suffix : List.of("reviews", "reviews/" + request.id(), "duplicate-candidates")) {
            mvc.perform(get(path(suffix)).header("Authorization", bearer(coordinator)))
                    .andExpect(status().isForbidden());
        }
        var wrong = create(owner);
        mvc.perform(get("/api/v1/reports/" + wrong.reportId() + "/information-responses/" + response.id())
                .header("Authorization", bearer(operator))).andExpect(status().isNotFound());
        jdbc.update("update users set token_version=token_version+1 where id=?", coordinator.user().id());
        mvc.perform(get(path("history")).header("Authorization", bearer(coordinator)))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void movingRejectedSourcesIsForbiddenButRejectedOnlyDestinationsAcceptWaitingReports() {
        UUID actor = operator.user().id();
        var rejected = create(owner);
        processing.review(actor, 0, rejected.reportId(), review("REJECT", "Aviso ajeno", 0));
        var rejectedView = reports.get(actor, 0, rejected.reportId());
        UUID destination = rejected.incidentId();
        assertStatus(() -> duplicates.associate(actor, 0, rejected.reportId(),
                move(rejectedView, current().incidentId(), 0)), 409);
        processing.review(actor, 0, id, review("REQUEST_INFORMATION", "Indique la altura", 0));
        var source = reports.get(actor, 0, id);
        for (int field = 0; field < 3; field++) {
            var stale = move(source, destination, 1);
            switch (field) {
            case 0 -> stale.setExpectedReportVersion(0L);
            case 1 -> stale.setExpectedSourceIncidentVersion(0L);
            default -> stale.setExpectedTargetIncidentVersion(0L);
            }
            assertStatus(() -> duplicates.associate(actor, 0, id, stale), 409);
        }
        var moved = duplicates.associate(actor, 0, id, move(source, destination, 1));
        assertThat(moved.status()).isEqualTo(ReportStatus.AWAITING_INFORMATION);
        assertThat(moved.version()).isEqualTo(2);
        assertThat(processing.outcome(actor, 0, id).informationPending()).isTrue();
        processing.respond(owner.user().id(), 0, id, new InformationResponseRequest("Frente a la plaza", 2L));
        assertThat(current().incidentId()).isEqualTo(destination);
        assertThat(current().status()).isEqualTo(ReportStatus.REPORTED);
        assertThat(count("report_reviews")).isEqualTo(2);
        assertThat(count("report_information_responses")).isOne();
    }

    @Test
    void introducingAnAdminsOwnReportSerializesWithTheirPriorityDecision() throws Exception {
        var admin = account("ADMIN");
        UUID actor = admin.user().id(), global = operator.user().id(), parent = current().incidentId();
        processing.review(global, 0, id, validate(0));
        var own = create(admin);
        var attempts = compete(() -> duplicates.associate(global, 0, own.reportId(), move(own, parent, 1)),
                () -> processing.prioritize(actor, 0, parent, priority(1)));
        assertThat(attempts).containsExactlyInAnyOrder(200, 409);
        if (attempts.getFirst() == 200) {
            assertStatus(() -> processing.prioritize(actor, 0, parent, priority(2)), 403);
            assertThat(count("priority_decisions")).isZero();
        } else {
            duplicates.associate(global, 0, own.reportId(), move(own, parent, 2));
            assertThat(count("priority_decisions")).isOne();
        }
        assertStatus(() -> processing.refer(actor, 0, parent,
                referral(department(), operational.get(actor, 0, parent).version())), 403);
    }

    @Test
    void candidateSqlTimeoutReturns503WithoutPartialSuggestions() throws Exception {
        org.mockito.Mockito.doThrow(new org.springframework.dao.QueryTimeoutException("test timeout"))
                .when(candidateQuery).find(id);
        mvc.perform(get(path("duplicate-candidates")).header("Authorization", bearer(operator)))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("DUPLICATE_QUERY_TIMEOUT"));
    }

    /** Cada petición debe reflejar el padre y la coordinación que dejó la última decisión confirmada. */
    @Test
    void mapFollowsReassociationTransferAndRevocationWithoutPublishingOtherReports() {
        UUID actor = operator.user().id();
        var citizen = account(null);
        var coordinator = account(null);
        var nextCoordinator = account(null);
        var source = reports.create(owner.user().id(), 0, new CreateReportRequest("Aviso original",
                "Adoquines levantados", new CoordinatesDTO(36.7213, -4.4214, null), null));
        var target = reports.create(citizen.user().id(), 0, new CreateReportRequest("Aviso rechazado",
                "Otro desperfecto cercano", new CoordinatesDTO(36.7217, -4.4210, null), category));
        var viewport = new MapQuery(36.719, -4.424, 36.724, -4.419, 18, null, null);
        processing.review(actor, 0, target.reportId(), review("REJECT", "No procede", 0));
        assertThat(maps.find(citizen.user().id(), 0, viewport).items()).isEmpty();
        processing.review(actor, 0, source.reportId(), validate(0));
        processing.prioritize(actor, 0, source.incidentId(), priority(1));
        assertThat(onlyMarker(owner, viewport).incidentId()).isEqualTo(source.incidentId());
        var moved = duplicates.associate(actor, 0, source.reportId(),
                move(reports.get(actor, 0, source.reportId()), target.incidentId(), 1));
        var mine = onlyMarker(owner, viewport);
        assertThat(mine.incidentId()).isEqualTo(target.incidentId());
        assertThat(mine.coordinates()).isEqualTo(new MapFeatureDTO.Coordinates(36.7217, -4.4210));
        assertThat(mine.coordinatePrecision()).isEqualTo("EXACT");
        assertThat(mine.canAccessPrivateDetail()).isFalse();
        assertThat(reports.get(owner.user().id(), 0, source.reportId()).location().coordinates().latitude())
                .isEqualTo(36.7213);
        var publicMarker = onlyMarker(citizen, viewport);
        assertThat(publicMarker.coordinatePrecision()).isEqualTo("APPROXIMATE");
        assertThat(publicMarker.title()).isEqualTo("Incidencia " + target.incidentId());
        assertThat(onlyMarker(operator, viewport).incidentId()).isEqualTo(target.incidentId());
        var initial = department();
        var next = department();
        coordinate(coordinator, initial);
        coordinate(nextCoordinator, next);
        processing.prioritize(actor, 0, target.incidentId(), priority(moved.incidentVersion()));
        var routed = processing.refer(actor, 0, target.incidentId(), referral(initial, moved.incidentVersion() + 1));
        assertThat(onlyMarker(coordinator, viewport).canAccessPrivateDetail()).isTrue();
        var transferred = processing.refer(actor, 0, target.incidentId(), referral(next, routed.version()));
        assertThat(onlyMarker(coordinator, viewport)).isEqualTo(onlyMarker(citizen, viewport));
        assertThat(onlyMarker(nextCoordinator, viewport).coordinatePrecision()).isEqualTo("EXACT");
        var pending = reports.create(citizen.user().id(), 0, new CreateReportRequest("Aviso tardío",
                "Otro aviso sobre la vía", new CoordinatesDTO(36.7219, -4.4211, null), null));
        duplicates.associate(actor, 0, pending.reportId(), move(pending, target.incidentId(), transferred.version()));
        assertThat(onlyMarker(operator, viewport).incidentId()).isEqualTo(target.incidentId());
        assertThat(onlyMarker(citizen, viewport).coordinatePrecision()).isEqualTo("APPROXIMATE");
        UUID membership = jdbc.queryForObject(
                "select id from department_memberships where user_id=? and department_id=?", UUID.class,
                nextCoordinator.user().id(), next);
        memberships.end(membership, java.time.Instant.now());
        assertThat(onlyMarker(nextCoordinator, viewport)).isEqualTo(onlyMarker(citizen, viewport));
    }

    /**
     * Exige un solo expediente y un solo marcador antes de comprobar su precisión.
     *
     * @param viewer   cuenta de la consulta
     * @param viewport ventana con zoom individual
     * @return marcador único dentro de la ventana autorizada
     */
    private MapFeatureDTO.IncidentFeature onlyMarker(TokenDTO viewer, MapQuery viewport) {
        var result = maps.find(viewer.user().id(), 0, viewport);
        assertThat(result.totalIncidents()).isOne();
        assertThat(result.items()).hasSize(1);
        return (MapFeatureDTO.IncidentFeature) result.items().getFirst();
    }

    private UUID department() {
        UUID key = UUID.randomUUID();
        return jdbc.queryForObject("insert into departments(name,code) values(?,?) returning id", UUID.class,
                "Unidad " + key, "U" + key.toString().substring(0, 8).toUpperCase(java.util.Locale.ROOT));
    }

    private void coordinate(TokenDTO who, UUID unit) {
        jdbc.update("insert into department_memberships values(uuidv7(),?,?,'DEPARTMENT_COORDINATOR',now(),null)",
                who.user().id(), unit);
    }

    private ReferralRequest referral(UUID unit, long expected) {
        var r = new ReferralRequest();
        r.setDepartmentId(unit);
        r.setExpectedIncidentVersion(expected);
        r.setReason("Competencia de la unidad responsable");
        return r;
    }

    private ReassociationRequest move(ReportDTO source, UUID target, long targetVersion) {
        var r = new ReassociationRequest();
        r.setSourceIncidentId(source.incidentId());
        r.setIncidentId(target);
        r.setExpectedReportVersion(source.version());
        r.setExpectedSourceIncidentVersion(source.incidentVersion());
        r.setExpectedTargetIncidentVersion(targetVersion);
        return r;
    }

    /** Arranca ambos comandos desde la misma precondición y conserva los errores de negocio reales. */
    private List<Integer> compete(Callable<?> first, Callable<?> second) throws Exception {
        var gate = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var attempts = List.of(first, second).stream().map(call -> pool.submit(() -> {
                gate.await(10, TimeUnit.SECONDS);
                try {
                    call.call();
                    return 200;
                } catch (ApiException e) {
                    return e.status().value();
                }
            })).toList();
            return List.of(attempts.getFirst().get(30, TimeUnit.SECONDS), attempts.getLast().get(30, TimeUnit.SECONDS));
        }
    }

    private void race(Callable<?> first, Callable<?> second) throws Exception {
        var barrier = new CyclicBarrier(2);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var futures = List.of(first, second).stream().map(task -> executor.submit(() -> {
                barrier.await(10, TimeUnit.SECONDS);
                try {
                    task.call();
                    return 201;
                } catch (ApiException e) {
                    return e.status().value();
                }
            })).toList();
            assertThat(List.of(futures.get(0).get(30, TimeUnit.SECONDS), futures.get(1).get(30, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(201, 409);
        }
    }

    private ReviewRequest validate(long version) {
        var r = review("VALIDATE", null, version);
        r.setCategoryId(category);
        r.setExpectedIncidentVersion(version);
        return r;
    }

    private ReviewRequest review(String decision, String reason, long version) {
        var r = new ReviewRequest();
        r.setDecision(ReviewDecision.valueOf(decision));
        r.setExpectedReportVersion(version);
        if (reason != null)
            r.setReason(reason);
        return r;
    }

    private PriorityRequest priority(long version) {
        return new PriorityRequest(IncidentPriority.HIGH, "Riesgo importante", version);
    }

    private TokenDTO account(String role) {
        var t = auth
                .register(new RegisterRequest("Usuario sintético", UUID.randomUUID() + "@example.org", "password-123"));
        jdbc.update("update users set email_verified=true where id=?", t.user().id());
        if (role != null)
            jdbc.update("insert into user_roles values (?,?)", t.user().id(), role);
        return t;
    }

    private ReportDTO create(TokenDTO t) {
        return reports.create(t.user().id(), 0, new CreateReportRequest("Bache grande", "Pavimento deteriorado",
                new CoordinatesDTO(36.7, -4.4, null), null));
    }

    private ReportDTO current() {
        return reports.get(owner.user().id(), 0, id);
    }

    private String path(String suffix) {
        return suffix.startsWith("priority-decisions") ? "/api/v1/incidents/" + current().incidentId() + "/" + suffix
                : "/api/v1/reports/" + id + "/" + suffix;
    }

    private String validateBody(long version) {
        return "{\"decision\":\"VALIDATE\",\"categoryId\":\"" + category + "\",\"expectedIncidentVersion\":" + version
                + ",\"expectedReportVersion\":" + version + "}";
    }

    private String bearer(TokenDTO t) {
        return "Bearer " + t.accessToken();
    }

    private int count(String table) {
        return jdbc.queryForObject("select count(*) from " + table, Integer.class);
    }

    private static void assertStatus(Runnable task, int status) {
        assertThatThrownBy(task::run).isInstanceOfSatisfying(ApiException.class,
                e -> assertThat(e.status().value()).isEqualTo(status));
    }
}
