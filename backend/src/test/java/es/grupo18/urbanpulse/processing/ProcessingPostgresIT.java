package es.grupo18.urbanpulse.processing;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import es.grupo18.urbanpulse.attachment.service.AttachmentService;
import es.grupo18.urbanpulse.attachment.service.ObjectStorageService;
import es.grupo18.urbanpulse.attachment.service.WorkEvidenceService;
import es.grupo18.urbanpulse.auth.dto.RegisterRequest;
import es.grupo18.urbanpulse.auth.dto.TokenDTO;
import es.grupo18.urbanpulse.auth.service.AuthService;
import es.grupo18.urbanpulse.duplicates.dto.ReassociationRequest;
import es.grupo18.urbanpulse.duplicates.service.DuplicateService;
import es.grupo18.urbanpulse.identity.dto.AdminUpdateUserRequest;
import es.grupo18.urbanpulse.identity.service.UserService;
import es.grupo18.urbanpulse.incidents.dto.CoordinatesDTO;
import es.grupo18.urbanpulse.incidents.model.IncidentPriority;
import es.grupo18.urbanpulse.incidents.model.IncidentStatus;
import es.grupo18.urbanpulse.incidents.service.IncidentDirectory;
import es.grupo18.urbanpulse.incidents.service.IncidentService;
import es.grupo18.urbanpulse.maps.dto.MapFeatureDTO;
import es.grupo18.urbanpulse.maps.service.MapQuery;
import es.grupo18.urbanpulse.maps.service.MapQueryService;
import es.grupo18.urbanpulse.organization.dto.CreateDepartmentRequest;
import es.grupo18.urbanpulse.organization.dto.EditTeamRequest;
import es.grupo18.urbanpulse.organization.dto.PatchDepartmentRequest;
import es.grupo18.urbanpulse.organization.service.DepartmentService;
import es.grupo18.urbanpulse.organization.service.MunicipalOrganization.Scope;
import es.grupo18.urbanpulse.processing.dto.InformationResponseRequest;
import es.grupo18.urbanpulse.processing.dto.PriorityRequest;
import es.grupo18.urbanpulse.processing.dto.ReferralRequest;
import es.grupo18.urbanpulse.processing.dto.ReviewRequest;
import es.grupo18.urbanpulse.processing.dto.WorkRequest;
import es.grupo18.urbanpulse.processing.model.ReviewDecision;
import es.grupo18.urbanpulse.processing.service.CommentService;
import es.grupo18.urbanpulse.processing.service.CommentService.Draft;
import es.grupo18.urbanpulse.processing.service.CommentService.Visibility;
import es.grupo18.urbanpulse.processing.service.ProcessingService;
import es.grupo18.urbanpulse.processing.service.WorkService;
import es.grupo18.urbanpulse.reports.api.ReportETags;
import es.grupo18.urbanpulse.reports.dto.CreateReportRequest;
import es.grupo18.urbanpulse.reports.dto.ReportDTO;
import es.grupo18.urbanpulse.reports.dto.UpdateReportRequest;
import es.grupo18.urbanpulse.reports.model.ReportStatus;
import es.grupo18.urbanpulse.reports.service.ReportService;
import es.grupo18.urbanpulse.shared.error.ApiException;
import es.grupo18.urbanpulse.shared.mail.EmailSender;
import es.grupo18.urbanpulse.support.PhotoCommitFailures;
import es.grupo18.urbanpulse.support.PostgisDePruebas;

import tools.jackson.databind.json.JsonMapper;

import static es.grupo18.urbanpulse.support.PostgresAssertions.awaitBlocked;
import static es.grupo18.urbanpulse.support.PostgresAssertions.pid;
import static es.grupo18.urbanpulse.support.PostgresAssertions.sqlFailure;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource("classpath:application-test.properties")
@Testcontainers
@DirtiesContext
class ProcessingPostgresIT {
    @org.springframework.boot.test.context.TestConfiguration(proxyBeanMethods = false)
    static class TransactionConfig {
        @org.springframework.context.annotation.Bean
        PhotoCommitFailures transactionManager(jakarta.persistence.EntityManagerFactory factory) {
            return new PhotoCommitFailures(factory);
        }
    }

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
    es.grupo18.urbanpulse.organization.service.MunicipalOrganization memberships;

    @BeforeEach
    void fixture() {
        jdbc.execute(
                "truncate audit_outbox, incident_comments, work_evidence, assignments, department_referrals, incident_status_changes, report_information_responses, attachments, report_status_changes, report_reviews, priority_decisions, reports, incidents");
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
     *
     * @param instant instante posterior a la emisión de los tokens de la prueba
     */
    private void fixClock(Instant instant) {
        org.mockito.Mockito.doReturn(instant).when(clock).instant();
    }

    /**
     * Obtiene la precondición desde la representación HTTP del titular.
     *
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
     *
     * @param report         UUID del reporte
     * @param tag            precondición obtenida del servidor
     * @param body           documento PATCH
     * @param expectedStatus estado HTTP esperado
     * @return respuesta con su representación y cabeceras
     * @throws Exception si falla la petición de prueba
     */
    private org.springframework.mock.web.MockHttpServletResponse correct(UUID report, String tag, String body,
            int expectedStatus) throws Exception {
        return mvc
                .perform(patch("/api/v1/reports/" + report).header("Authorization", bearer(owner))
                        .header("If-Match", tag).contentType(APPLICATION_JSON).content(body))
                .andExpect(status().is(expectedStatus)).andReturn().getResponse();
    }

    /**
     * Lee los hechos persistidos del reporte en orden de fecha e identificador.
     *
     * @param report UUID del reporte
     * @return instantes de auditoría del recurso
     */
    private List<Instant> reportFacts(UUID report) {
        return jdbc.query(
                "select occurred_at from audit_outbox where payload::jsonb->>'resourceId'=? and payload::jsonb->>'action' in ('REPORT_CREATED','REPORT_UPDATED','REPORT_REVIEWED','REPORT_INFORMATION_RESPONDED') order by occurred_at,id",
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
        assertThat(jdbc.queryForObject("select latitude from reports where id=?", Double.class, report))
                .isEqualTo(36.71);
        assertThat(jdbc.queryForObject("select latitude from incidents where id=?", Double.class, target.incidentId()))
                .isEqualTo(36.7);
        assertThat(jdbc.queryForObject("select count(*) from incidents where id=?", Integer.class, source.incidentId()))
                .isZero();
        assertThat(correct(report, tag, changes, 200).getHeader("ETag")).isEqualTo(tag);
        correct(report, oldTag, changes, 412);
        correct(report, tag, "{\"categoryId\":null}", 409);
        assertThat(reportFacts(report)).containsExactly(frozen, latest.updatedAt());
        assertThat(jdbc.queryForObject(
                "select count(*) from audit_outbox where payload::jsonb->>'action'='REPORT_UPDATED' and payload::jsonb->>'resourceId'=?",
                Integer.class, report.toString())).isOne();
    }

    @org.springframework.beans.factory.annotation.Autowired
    es.grupo18.urbanpulse.audit.service.AuditAccessService auditAccess;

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
        var manager = as(operator, source.incidentId());
        fixClock(frozen.plusSeconds(60));
        var note = comments.post(manager, new Draft("Comprobar categoría", Visibility.INTERNAL));
        fixClock(frozen);
        String body = "{\"categoryId\":\"" + category + "\"}";
        String tag = correct(report, oldTag, body, 200).getHeader("ETag");
        assertThat(tag).isNotEqualTo(oldTag);
        assertThat(operational.get(manager.actor(), 0, source.incidentId()).updatedAt()).isAfter(note.createdAt());
        assertThat(correct(report, tag, body, 200).getHeader("ETag")).isEqualTo(tag);
        var classified = reports.get(operator.user().id(), 0, report);
        assertThat(classified.version()).isEqualTo(source.version());
        assertThat(classified.updatedAt()).isEqualTo(frozen);
        assertThat(classified.incidentVersion()).isEqualTo(1L);
        classificationFact(source.incidentId(), owner.user().id(), null, category, "REPORT_UPDATED");
        String cleared = correct(report, tag, "{\"categoryId\":null}", 200).getHeader("ETag");
        assertThat(cleared).isNotEqualTo(tag);
        assertThat(reports.get(operator.user().id(), 0, report).category()).isNull();
        var parent = operational.get(operator.user().id(), 0, source.incidentId());
        assertThat(parent.version()).isEqualTo(2);
        classificationFact(source.incidentId(), owner.user().id(), category, null, "REPORT_UPDATED");
        var requested = processing.review(operator.user().id(), 0, report,
                review("REQUEST_INFORMATION", "Indica el portal", 0));
        assertThat(requested.reviewedAt()).isAfter(parent.updatedAt());
        fixClock(frozen.plusSeconds(120));
        var reminder = comments.post(manager, new Draft("Pendiente de respuesta", Visibility.INTERNAL));
        fixClock(frozen);
        var response = processing.respond(owner.user().id(), 0, report,
                new InformationResponseRequest("Frente al portal doce", 1L));
        var rejected = processing.review(operator.user().id(), 0, report, review("REJECT", "Fuera de alcance", 2));
        assertThat(response.respondedAt()).isAfter(reminder.createdAt());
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
        assertThat(jdbc.queryForObject(
                "select count(*) from audit_outbox where payload::jsonb->>'action'='REPORT_REVIEWED'", Integer.class))
                        .isOne();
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
        assertThat(processing.responses(owner.user().id(), 0, id, null, 1).pagination().nextCursor()).isNotBlank();
        assertThat(processing.reviews(operator.user().id(), 0, id, null, 1).data().getFirst().id())
                .isEqualTo(second.id());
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
        assertThat(auditAccess.history(citizen.user().id(), 0, pending).history().includeIncidentEvents()).isTrue();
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
        var other = create(owner);
        for (String route : List.of("reviews/" + review.id(), "information-responses/" + response.id(),
                "priority-decisions/" + priority.id())) {
            String url = path(route);
            boolean decision = route.startsWith("priority-decisions");
            String wrong = decision ? url.replace(current().incidentId().toString(), other.incidentId().toString())
                    : url.replace(id.toString(), other.reportId().toString());
            mvc.perform(get(url).header("Authorization", bearer(operator))).andExpect(status().isOk())
                    .andExpect(jsonPath("$.id").value(route.substring(route.lastIndexOf('/') + 1)));
            mvc.perform(get(wrong).header("Authorization", bearer(operator))).andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("PROCESSING_RESOURCE_NOT_FOUND"));
        }
        for (String route : List.of("reviews", "information-responses", "priority-decisions")) {
            for (String query : List.of("?page=0", "?page=1", "?cursor=bad", "?pageSize=101",
                    "?userId=" + owner.user().id())) {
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
        assertThat(jdbc.queryForObject(
                "select payload from audit_outbox where payload::jsonb->>'action'='INCIDENT_PRIORITY_CHANGED'",
                String.class)).contains(operator.user().id().toString()).doesNotContain("Informe privado", "MANUAL");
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
        var desc = operational.directory(operator.user().id(), 0, 1, 100, IncidentDirectory.global(
                new IncidentDirectory.Filters(null, null, null, null, null, "priority,desc", null), null, null, null));
        assertThat(desc.data()).extracting(report -> report.priority()).containsExactly(IncidentPriority.CRITICAL,
                IncidentPriority.CRITICAL, IncidentPriority.HIGH, IncidentPriority.HIGH, IncidentPriority.MEDIUM,
                IncidentPriority.MEDIUM, IncidentPriority.LOW, IncidentPriority.LOW, null);
        var asc = operational.directory(operator.user().id(), 0, 1, 100, IncidentDirectory.global(
                new IncidentDirectory.Filters(null, null, null, null, null, "priority,asc", null), null, null, null));
        assertThat(asc.data().getFirst().priority()).isEqualTo(IncidentPriority.LOW);
        assertThat(asc.data().getLast().priority()).isNull();
        for (int i = 0; i < 8; i += 2) {
            assertThat(desc.data().get(i).incidentId().toString())
                    .isGreaterThan(desc.data().get(i + 1).incidentId().toString());
        }
        var page = operational.directory(operator.user().id(), 0, 2, 1, IncidentDirectory.global(
                new IncidentDirectory.Filters(null, null, null, null, IncidentPriority.HIGH, "priority,desc", null),
                null, null, null));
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
        try (var pool = Executors.newSingleThreadExecutor()) {
            var attempt = new TransactionTemplate(transactions).execute(tx -> {
                UUID actor = operator.user().id();
                jdbc.queryForObject("select id from users where id=? for update", UUID.class, actor);
                jdbc.update("delete from user_roles where user_id=? and role_code='OPERATOR'", actor);
                var queued = pool.submit(() -> assertStatus(() -> processing.review(actor, 0, id, validate(0)), 404));
                awaitBlocked(jdbc, pid(jdbc), queued);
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
                "alter table audit_outbox add constraint fail_processing check(payload::jsonb->>'action' not in ('REPORT_REVIEWED','INCIDENT_PRIORITY_CHANGED','REPORT_INFORMATION_RESPONDED')) not valid");
        try {
            assertThatThrownBy(() -> processing.review(operator.user().id(), 0, id, validate(0)))
                    .satisfies(sqlFailure("23514", "fail_processing"));
            assertThat(current().version()).isZero();
            assertThat(current().category()).isNull();
            assertThat(count("report_reviews")).isZero();
            assertThat(count("report_status_changes")).isZero();
        } finally {
            jdbc.execute("alter table audit_outbox drop constraint fail_processing");
        }
        processing.review(operator.user().id(), 0, id, review("REQUEST_INFORMATION", "Datos", 0));
        jdbc.execute(
                "alter table audit_outbox add constraint fail_processing check(payload::jsonb->>'action' <> 'REPORT_INFORMATION_RESPONDED') not valid");
        try {
            assertThatThrownBy(
                    () -> processing.respond(owner.user().id(), 0, id, new InformationResponseRequest("Respuesta", 1L)))
                            .satisfies(sqlFailure("23514", "fail_processing"));
            assertThat(count("report_information_responses")).isZero();
            assertThat(current().version()).isEqualTo(1);
        } finally {
            jdbc.execute("alter table audit_outbox drop constraint fail_processing");
        }
        processing.respond(owner.user().id(), 0, id, new InformationResponseRequest("Respuesta", 1L));
        assertThat(count("report_information_responses")).isOne();
        assertThat(jdbc.queryForObject("""
                select count(*) from audit_outbox where payload::jsonb->>'action'='REPORT_INFORMATION_RESPONDED'
                """, Integer.class)).isOne();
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
        assertThat(jdbc.queryForObject(
                "select count(*) from audit_outbox where payload::jsonb->>'action'='INCIDENT_CLASSIFIED'", Long.class))
                        .isZero();
        for (String text : new String[] { null, "ab", " ", "🚦".repeat(2001) }) {
            assertStatus(() -> processing.prioritize(operator.user().id(), 0, current().incidentId(),
                    new PriorityRequest(IncidentPriority.HIGH, text, 1L)), 422);
        }
        assertStatus(() -> processing.prioritize(operator.user().id(), 0, current().incidentId(),
                new PriorityRequest(null, "Motivo", 1L)), 422);
        processing.prioritize(operator.user().id(), 0, current().incidentId(),
                new PriorityRequest(IncidentPriority.LOW, "🚦".repeat(2000), 1L));
        assertThat(processing.priorities(operator.user().id(), 0, current().incidentId(), null, 20).data().getFirst()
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
            assertStatus(() -> processing.reviews(user.user().id(), 0, id, null, 20), 404);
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
                "alter table audit_outbox add constraint fail_priority check(payload::jsonb->>'action' <> 'INCIDENT_PRIORITY_CHANGED') not valid");
        try {
            assertThatThrownBy(
                    () -> processing.prioritize(operator.user().id(), 0, current().incidentId(), priority(1)))
                            .satisfies(sqlFailure("23514", "fail_priority"));
            assertThat(current().priority()).isNull();
            assertThat(current().version()).isEqualTo(1);
            assertThat(count("priority_decisions")).isZero();
        } finally {
            jdbc.execute("alter table audit_outbox drop constraint fail_priority");
        }
        processing.prioritize(operator.user().id(), 0, current().incidentId(), priority(1));
        assertThat(count("priority_decisions")).isOne();
        id = create(owner).reportId();
        jdbc.execute(
                "create function fail_review_commit() returns trigger language plpgsql as $$ begin raise exception 'synthetic failure'; end $$");
        jdbc.execute(
                "create constraint trigger fail_review_commit after insert on report_reviews deferrable initially deferred for each row execute function fail_review_commit()");
        try {
            mvc.perform(post(path("reviews")).header("Authorization", bearer(operator)).contentType(APPLICATION_JSON)
                    .content(validateBody(0))).andExpect(status().isInternalServerError())
                    .andExpect(result -> assertThat(result.getResolvedException())
                            .satisfies(sqlFailure("P0001", "synthetic failure")));
            assertThat(current().version()).isZero();
            assertThat(jdbc.queryForObject("select count(*) from report_reviews where report_id=?", Integer.class, id))
                    .isZero();
            assertThat(jdbc.queryForObject("select count(*) from report_status_changes where report_id=?",
                    Integer.class, id)).isZero();
        } finally {
            jdbc.execute("drop trigger fail_review_commit on report_reviews");
            jdbc.execute("drop function fail_review_commit()");
        }
        processing.review(operator.user().id(), 0, id, validate(0));
        assertThat(jdbc.queryForObject("select count(*) from report_reviews where report_id=?", Integer.class, id))
                .isOne();
    }

    @Test
    void categoryDeactivationLockPreventsValidationAgainstAnInactiveSnapshot() throws Exception {
        var blocker = new java.util.concurrent.atomic.AtomicInteger();
        var locked = new java.util.concurrent.CountDownLatch(1);
        var release = new java.util.concurrent.CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var deactivate = executor.submit(() -> new TransactionTemplate(transactions).executeWithoutResult(tx -> {
                jdbc.queryForObject("select id from categories where id=? for update", UUID.class, category);
                blocker.set(pid(jdbc));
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
            try {
                awaitBlocked(jdbc, blocker.get(), validate);
            } finally {
                release.countDown();
            }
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
            var page = processing.reviews(operator.user().id(), 0, id, null, 10);
            assertThat(page.data()).hasSize(10);
            assertThat(page.pagination().nextCursor()).isNotBlank();
            assertThat(statistics.getPrepareStatementCount()).isLessThanOrEqualTo(5);
            statistics.clear();
            assertThat(processing.responses(owner.user().id(), 0, id, null, 10).data()).hasSize(10);
            assertThat(statistics.getPrepareStatementCount()).isLessThanOrEqualTo(5);
        } finally {
            statistics.setStatisticsEnabled(false);
        }
    }

    /**
     * La Outbox conserva los motivos públicos sin copiar nombres, respuestas ni justificaciones internas.
     */
    @Test
    void historyInputsKeepPublicReasonsAndOmitPrivateText() throws Exception {
        String employeeName = "Revisor sintético privado";
        jdbc.update("update users set display_name=? where id=?", employeeName, operator.user().id());
        processing.review(operator.user().id(), 0, id, review("REQUEST_INFORMATION", "Aclare el punto exacto", 0));
        processing.respond(owner.user().id(), 0, id, new InformationResponseRequest("Entrada norte del parque", 1L));
        processing.review(operator.user().id(), 0, id, review("REJECT", "Fuera del ámbito municipal", 2));
        mvc.perform(get(path("history")).header("Authorization", bearer(owner))).andExpect(status().isNotFound());
        assertThat(auditAccess.history(owner.user().id(), 0, id).history().visibleReporter().id())
                .isEqualTo(owner.user().id());
        assertThat(jdbc.queryForList("""
                select payload::jsonb->'details'->>'reason' from audit_outbox
                where payload::jsonb->>'reportId'=? and payload::jsonb->>'action'='REPORT_REVIEWED'
                order by occurred_at,id
                """, String.class, id.toString())).containsExactly("Aclare el punto exacto",
                "Fuera del ámbito municipal");
        assertThat(jdbc.queryForObject("""
                select payload::jsonb->>'actorUserId' from audit_outbox
                where payload::jsonb->>'reportId'=? and payload::jsonb->>'action'='REPORT_INFORMATION_RESPONDED'
                """, String.class, id.toString())).isEqualTo(owner.user().id().toString());
        id = create(owner).reportId();
        processing.review(operator.user().id(), 0, id, validate(0));
        processing.prioritize(operator.user().id(), 0, current().incidentId(),
                new PriorityRequest(IncidentPriority.HIGH, "Justificación solo interna", 1L));
        assertThat(jdbc.queryForObject("""
                select payload::jsonb->'details'->>'priority' from audit_outbox
                where payload::jsonb->>'action'='INCIDENT_PRIORITY_CHANGED'
                """, String.class)).isEqualTo("HIGH");
        assertThat(jdbc.queryForList("select payload from audit_outbox", String.class))
                .allSatisfy(payload -> assertThat(payload).doesNotContain(employeeName, "Entrada norte del parque",
                        "Justificación solo interna"));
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
        var first = processing.referrals(actor, 0, parent, null, 20).data().getFirst();
        assertThat(first.fromDepartment()).isNull();
        assertThat(first.categoryId()).isEqualTo(category);
        assertThat(first.referredBy().id()).isEqualTo(actor);
        assertStatus(() -> processing.referrals(coordinator.user().id(), 0, parent, null, 20), 403);
        assertStatus(() -> processing.review(coordinator.user().id(), 0, id, validated.id()), 403);
        var hidden = create(owner);
        var move = move(hidden, parent, 3);
        duplicates.associate(actor, 0, hidden.reportId(), move);
        UUID staff = coordinator.user().id();
        assertThat(operational.get(staff, 0, parent).reportCount()).isNull();
        assertThat(reports.members(staff, 0, parent, 1, 1, null).pagination().totalItems()).isEqualTo(1);
        assertThat(reports.members(staff, 0, parent, 1, 10, ReportStatus.REPORTED).data()).isEmpty();
        for (String suffix : List.of("", "/review-outcome", "/information-responses", "/attachments")) {
            mvc.perform(
                    get("/api/v1/reports/" + hidden.reportId() + suffix).header("Authorization", bearer(coordinator)))
                    .andExpect(status().isNotFound());
        }
        mvc.perform(get("/api/v1/incidents/departmental").header("Authorization", bearer(coordinator)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data[0].validatedReportCount").value(1))
                .andExpect(jsonPath("$.data[0].reportCount").doesNotExist());
        mvc.perform(get("/api/v1/reports/" + id).header("Authorization", bearer(coordinator)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.reporter").doesNotExist());
        assertThat(auditAccess.history(staff, 0, id).history().identifyReporter()).isFalse();
        var priority = processing.prioritize(staff, 0, parent,
                new PriorityRequest(IncidentPriority.LOW, "Menor riesgo", 4L));
        assertThat(priority.departmentId()).isEqualTo(unit);
        assertThat(processing.priorities(staff, 0, parent, null, 10).data()).hasSize(2);
        UUID catalogAdmin = account("ADMIN").user().id();
        var off = new PatchDepartmentRequest();
        off.setActive(false);
        assertStatus(() -> departments.patch(catalogAdmin, 0, unit, off), 409);
        var transferred = processing.refer(actor, 0, parent, referral(next, 5));
        assertThat(transferred.priority()).isEqualTo(IncidentPriority.LOW);
        assertThat(jdbc.queryForList("""
                select payload::jsonb->>'action' from audit_outbox where payload::jsonb->>'incidentId'=?
                    and payload::jsonb->>'action' in ('DEPARTMENT_REFERRED','DEPARTMENT_TRANSFERRED')
                    and payload::jsonb->>'actorUserId'=? order by occurred_at,id
                """, String.class, parent.toString(), actor.toString())).containsExactly("DEPARTMENT_REFERRED",
                "DEPARTMENT_TRANSFERRED");
        assertThat(jdbc.queryForObject("""
                select payload::jsonb->'details'->>'fromDepartmentId' from audit_outbox
                where payload::jsonb->'details'->>'toDepartmentId'=?
                """, String.class, next.toString())).isEqualTo(unit.toString());
        assertThat(count("incident_status_changes")).isOne();
        assertThat(count("department_referrals")).isEqualTo(2);
        assertStatus(() -> operational.get(staff, 0, parent), 404);
        departments.patch(catalogAdmin, 0, unit, off);
        var extra = review("VALIDATE", null, 1);
        processing.review(actor, 0, hidden.reportId(), extra);
        var context = auditAccess.history(owner.user().id(), 0, hidden.reportId()).history();
        assertThat(context.departmentNames()).containsKey(next).doesNotContainKey(unit);
        assertThat(processing.referral(actor, 0, parent, first.id()).toDepartment().id()).isEqualTo(unit);
    }

    /** Conserva las decisiones del origen, exige categoría en Z03 y permite la asociación propia. */
    @Test
    void archiveAndClassificationAreAtomicAndIndependentOfTheRanking() {
        UUID actor = operator.user().id(), original = current().incidentId();
        processing.review(actor, 0, id, validate(0));
        classificationFact(original, actor, null, category, "REPORT_REVIEWED");
        var oldPriority = processing.prioritize(actor, 0, original, priority(1));
        ReportDTO target = create(operator);
        UUID destination = target.incidentId();
        jdbc.update("update incidents set latitude=-80 where id=?", destination);
        jdbc.update("update reports set latitude=-80 where id=?", target.reportId());
        assertThat(duplicates.candidates(actor, 0, id)).isEmpty();
        var req = move(reports.get(actor, 0, id), destination, 0);
        assertStatus(() -> duplicates.associate(actor, 0, id, req), 422);
        req.setCategoryId(category);
        var moved = duplicates.associate(actor, 0, id, req);
        assertThat(moved.incidentId()).isEqualTo(destination);
        classificationFact(destination, actor, null, category, "REPORT_REASSOCIATED");
        assertThat(moved.reportId()).isEqualTo(id);
        assertThat(moved.status()).isEqualTo(ReportStatus.VALIDATED);
        assertThat(moved.priority()).isNull();
        assertThat(moved.associatedAt()).isAfter(moved.createdAt());
        assertThat(jdbc.queryForObject(
                """
                        select count(distinct payload::jsonb->>'action') from audit_outbox where payload::jsonb->>'requestId'=(
                            select payload::jsonb->>'requestId' from audit_outbox where payload::jsonb->>'action'='REPORT_REASSOCIATED')
                        and payload::jsonb->>'action' in ('REPORT_REASSOCIATED','INCIDENT_ARCHIVED','INCIDENT_CLASSIFIED')
                        """,
                Integer.class)).isEqualTo(3);
        assertThat(jdbc.queryForObject("""
                select count(*) from audit_outbox where payload::jsonb->>'action'='REPORT_REASSOCIATED'
                    and payload::jsonb->>'reportId'=? and payload::jsonb->>'actorUserId'=? and occurred_at=?
                    and payload::jsonb->'details'->>'originIncidentId'=?
                    and payload::jsonb->'details'->>'destinationIncidentId'=?
                """, Integer.class, id.toString(), actor.toString(), java.sql.Timestamp.from(moved.associatedAt()),
                original.toString(), destination.toString())).isOne();
        assertThat(jdbc.queryForObject("select merged_into_id from incidents where id=?", UUID.class, original))
                .isEqualTo(destination);
        assertThat(jdbc.queryForObject("select incident_id from priority_decisions where id=?", UUID.class,
                oldPriority.id())).isEqualTo(original);
        assertStatus(() -> operational.get(actor, 0, original), 404);
        assertStatus(() -> processing.priorities(actor, 0, original, null, 10), 404);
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
                    .satisfies(sqlFailure("P0001", "simulated failure"));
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
                    .satisfies(sqlFailure("23514", "fail_test"));
        } finally {
            jdbc.execute("alter table incident_status_changes drop constraint fail_test");
        }
        assertThat(count("department_referrals")).isZero();
        assertThat(operational.get(actor, 0, source.incidentId()).version()).isEqualTo(2);
        processing.refer(actor, 0, source.incidentId(), referral(unit, 2));
        assertThat(count("department_referrals")).isOne();
    }

    /** Bloqueos del catálogo y del expediente serializan entrada, transferencia y prioridades incompatibles. */
    @Test
    void departmentDeactivationAndTransfersSerializeWithOperationalDecisions() throws Exception {
        UUID actor = operator.user().id(), parent = current().incidentId(), unit = department(), second = department();
        processing.review(actor, 0, id, validate(0));
        processing.prioritize(actor, 0, parent, priority(1));
        UUID catalogAdmin = account("ADMIN").user().id();
        var off = new PatchDepartmentRequest();
        off.setActive(false);
        var result = compete(() -> processing.refer(actor, 0, parent, referral(unit, 2)),
                () -> departments.patch(catalogAdmin, 0, unit, off));
        assertThat(result).contains(200);
        assertThat(result).anyMatch(v -> v == 409 || v == 422);
        if (operational.get(actor, 0, parent).assignedDepartment() == null) {
            var on = new PatchDepartmentRequest();
            on.setActive(true);
            departments.patch(catalogAdmin, 0, unit, on);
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
                .andExpect(status().isOk()).andExpect(header().doesNotExist("ETag"))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.incidentId").value(target.incidentId().toString()));
        var events = count("audit_outbox");
        mvc.perform(put(url).contentType(APPLICATION_JSON).header("Authorization", bearer(operator)).content(payload))
                .andExpect(status().isConflict());
        assertThat(count("audit_outbox")).isEqualTo(events);
        mvc.perform(get("/api/v1/reports/" + source.reportId()).header("Authorization", bearer(operator)))
                .andExpect(status().isOk()).andExpect(header().exists("ETag"));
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
        classificationFact(parent, actor, category, replacement, "DEPARTMENT_REFERRED");
        var decision = processing.referrals(actor, 0, parent, null, 1).data().getFirst();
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
        var adminScope = new Scope(account("ADMIN").user().id(), 0, unit);
        var results = compete(
                () -> processing.prioritize(userId, 0, parent,
                        new PriorityRequest(IncidentPriority.LOW, "Cambio local", 3L)),
                () -> memberships.end(adminScope, membership));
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
        var decision = processing.referrals(actor, 0, parent, null, 5).data().getFirst();
        var other = create(owner);
        mvc.perform(get("/api/v1/incidents/" + other.incidentId() + "/department-referrals/" + decision.id())
                .header("Authorization", bearer(operator))).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/incidents").param("departmentId", unit.toString()).param("unassigned", "false")
                .header("Authorization", bearer(operator))).andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/incidents").param("unassigned", "false").param("pageSize", "1").header("Authorization",
                bearer(operator))).andExpect(status().isOk()).andExpect(jsonPath("$.pagination.totalItems").value(1));
        for (String state : List.of("WORK_ASSIGNED", "IN_PROGRESS", "RESOLVED", "CLOSED")) {
            jdbc.update("""
                    update incidents set status=?, updated_at=now(),
                    resolved_at=case when ? in ('RESOLVED','CLOSED') then now() end,
                    closed_at=case when ?='CLOSED' then now() end where id=?
                    """, state, state, state, parent);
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
        var context = auditAccess.history(coordinator.user().id(), 0, id).history();
        assertThat(context.identifyReporter()).isFalse();
        assertThat(context.visibleReporter()).isNull();
        assertStatus(() -> auditAccess.history(technician.user().id(), 0, id), 404);
        for (String suffix : List.of("information-responses", "information-responses/" + response.id(),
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
        assertStatus(() -> auditAccess.history(coordinator.user().id(), 0, id), 401);
        mvc.perform(get(path("information-responses")).header("Authorization", bearer(coordinator)))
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
        memberships.end(new Scope(account("ADMIN").user().id(), 0, next), membership);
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

    /** Dos altas concurrentes producen un episodio. O08 conserva los demás permisos y el aceptante histórico. */
    @Test
    void municipalRevocationRetainsOtherRolesAndProtectsAssignedWork() throws Exception {
        UUID unit = department(), other = department(), parent = current().incidentId(),
                manager = account("ADMIN").user().id();
        var scope = new Scope(manager, 0, unit);
        var technician = account(null);
        UUID episode = technician(technician, unit);
        UUID elsewhere = technician(technician, other);
        coordinate(technician, unit);
        var team = memberships.create(scope, new CreateDepartmentRequest(" Brigada A ", " br-a ", null, null));
        var extra = memberships.create(scope, new CreateDepartmentRequest("Brigada B", "BR-B", null, null));
        assertThat(team.code()).isEqualTo("BR-A");
        assertThat(team.eligible()).isFalse();
        assertThat(team.id().version()).isEqualTo(7);
        var attempts = compete(() -> memberships.join(scope, team.id(), episode),
                () -> memberships.join(scope, team.id(), episode));
        assertThat(attempts).containsExactlyInAnyOrder(200, 409);
        var member = memberships.members(scope, team.id(), 1, 1, true, true).data().getFirst();
        memberships.join(scope, extra.id(), episode);
        assertStatus(() -> memberships.join(scope, extra.id(), elsewhere), 404);
        assertStatus(() -> memberships.join(scope, extra.id(),
                jdbc.queryForObject(
                        "select id from department_memberships where user_id=? and role_code='DEPARTMENT_COORDINATOR'",
                        UUID.class, technician.user().id())),
                422);
        processing.review(manager, 0, id, validate(0));
        processing.prioritize(manager, 0, parent, priority(1));
        processing.refer(manager, 0, parent, referral(unit, 2));
        String assign = """
                insert into assignments(incident_id,department_id,department_membership_id,team_id,assigned_by,reason,assigned_at)
                values(?,?,?,?,?,'Reparación urgente',now()) returning id
                """;
        UUID direct = jdbc.queryForObject(assign, UUID.class, parent, unit, episode, null, manager);
        jdbc.update("update incidents set status='WORK_ASSIGNED' where id=?", parent);
        assertStatus(() -> memberships.end(scope, episode), 409);
        assertThatThrownBy(() -> jdbc.queryForObject(assign, UUID.class, parent, unit, null, team.id(), manager))
                .isInstanceOf(DataIntegrityViolationException.class);
        jdbc.update(
                "update assignments set ended_at=now(),ended_by=?,outcome='REASSIGNED',end_reason='Turno de brigada' where id=?",
                manager, direct);
        for (Object[] targets : List.of(new Object[] { episode, team.id() }, new Object[] { null, null },
                new Object[] { elsewhere, null })) {
            assertThatThrownBy(
                    () -> jdbc.queryForObject(assign, UUID.class, parent, unit, targets[0], targets[1], manager))
                            .isInstanceOf(DataIntegrityViolationException.class);
        }
        UUID work = jdbc.queryForObject(assign, UUID.class, parent, unit, null, team.id(), manager);
        jdbc.update("update assignments set accepted_by=?, accepted_at=now() where id=?", technician.user().id(), work);
        assertStatus(() -> memberships.edit(scope, team.id(), new EditTeamRequest(0L, null, null, null, false)), 409);
        assertStatus(() -> memberships.leave(scope, team.id(), member.id()), 409);
        assertStatus(() -> memberships.end(scope, episode), 409);
        assertThat(memberships.members(scope, extra.id(), 1, 20, true, true).data()).hasSize(1);
        var substitute = account(null);
        UUID substituteEpisode = technician(substitute, unit);
        jdbc.update("update users set email_verified=false where id=?", substitute.user().id());
        assertStatus(() -> memberships.join(scope, team.id(), substituteEpisode), 422);
        jdbc.update("update users set email_verified=true,active=false where id=?", substitute.user().id());
        assertStatus(() -> memberships.join(scope, team.id(), substituteEpisode), 422);
        jdbc.update("update users set active=true where id=?", substitute.user().id());
        var second = memberships.join(scope, team.id(), substituteEpisode);
        jdbc.update("update users set email_verified=false where id=?", substitute.user().id());
        assertStatus(() -> memberships.end(scope, episode), 409);
        jdbc.update("update users set email_verified=true, active=false where id=?", substitute.user().id());
        assertStatus(() -> memberships.end(scope, episode), 409);
        jdbc.update("update users set active=true where id=?", substitute.user().id());
        var ended = memberships.end(scope, episode);
        assertThat(jdbc.queryForList("""
                select payload::jsonb->>'action' from audit_outbox where payload::jsonb->>'requestId' = (
                    select payload::jsonb->>'requestId' from audit_outbox where payload::jsonb->>'resourceId'=?
                    and payload::jsonb->>'action'='DEPARTMENT_MEMBERSHIP_ENDED') and payload::jsonb->>'actorUserId'=?
                """, String.class, episode.toString(), manager.toString())).containsExactlyInAnyOrder(
                "DEPARTMENT_MEMBERSHIP_ENDED", "TEAM_MEMBERSHIP_ENDED", "TEAM_MEMBERSHIP_ENDED");
        assertThat(ended.endedBy()).isEqualTo(manager);
        assertThat(memberships.member(scope, team.id(), member.id()).leftAt()).isEqualTo(ended.leftAt());
        assertThat(memberships.members(scope, extra.id(), 1, 1, false, false).data().getFirst().leftAt())
                .isEqualTo(ended.leftAt());
        assertThat(memberships.member(scope, team.id(), second.id()).eligible()).isTrue();
        assertThat(jdbc.queryForObject("select accepted_by from assignments where id=? and ended_at is null",
                UUID.class, work)).isEqualTo(technician.user().id());
        assertThat(
                jdbc.queryForObject("select count(*) from department_memberships where user_id=? and left_at is null",
                        Integer.class, technician.user().id())).isEqualTo(2);
        UUID newEpisode = technician(technician, unit);
        assertThat(memberships.members(scope, extra.id(), 1, 20, true, null).data()).isEmpty();
        var rejoined = memberships.join(scope, team.id(), newEpisode);
        assertThat(rejoined.id()).isNotEqualTo(member.id());
        assertThat(rejoined.joinedAt()).isAfter(ended.leftAt());
        assertThat(compete(() -> memberships.leave(scope, team.id(), rejoined.id()),
                () -> memberships.leave(scope, team.id(), second.id()))).containsExactlyInAnyOrder(200, 409);
        assertThat(memberships.members(scope, team.id(), 1, 20, true, true).pagination().totalItems()).isOne();
    }

    /** Comprueba los permisos HTTP reales, padres, filtros, privacidad y precondición de edición. */
    @Test
    void municipalCatalogChecksScopeVersionsFiltersAndHistoricalNames() throws Exception {
        UUID unit = department(), other = department();
        var coordinator = account(null);
        coordinate(coordinator, unit);
        var admin = account("ADMIN");
        var scope = new Scope(admin.user().id(), 0, unit);
        String collection = "/api/v1/departments/" + unit + "/teams";
        String payload = "{\"name\":\"Brigada A\",\"code\":\"BA\"}";
        mvc.perform(post(collection).contentType(APPLICATION_JSON).content(payload))
                .andExpect(status().isUnauthorized());
        mvc.perform(post(collection).header("Authorization", bearer(operator)).contentType(APPLICATION_JSON)
                .content(payload)).andExpect(status().isForbidden());
        for (String invalid : List.of("{\"name\":\"Brigada A\",\"code\":\"BA\",\"other\":0}",
                "{\"name\":12,\"code\":\"BA\"}", "{\"name\":\"Brigada A\",\"name\":\"Doble\",\"code\":\"BA\"}")) {
            mvc.perform(post(collection).header("Authorization", bearer(coordinator)).contentType(APPLICATION_JSON)
                    .content(invalid)).andExpect(status().isBadRequest());
        }
        mvc.perform(post(collection).header("Authorization", bearer(coordinator)).contentType(APPLICATION_JSON)
                .content("{\"name\":\"Brigada\",\"code\":\"BA\",\"description\":\"a\\u0000b\"}"))
                .andExpect(status().isUnprocessableContent());
        String location = mvc
                .perform(post(collection).header("Authorization", bearer(coordinator)).contentType(APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isCreated()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.eligible").value(false)).andReturn().getResponse().getHeader("Location");
        UUID team = UUID.fromString(location.substring(location.lastIndexOf('/') + 1));
        mvc.perform(get(location).header("Authorization", bearer(operator))).andExpect(status().isOk());
        mvc.perform(get(location.replace(unit.toString(), other.toString())).header("Authorization", bearer(admin)))
                .andExpect(status().isNotFound());
        mvc.perform(get(collection).header("Authorization", bearer(owner))).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/users").header("Authorization", bearer(coordinator)))
                .andExpect(status().isForbidden());
        mvc.perform(patch(location).header("Authorization", bearer(coordinator)).contentType(APPLICATION_JSON)
                .content("{\"expectedVersion\":0,\"active\":false}")).andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(1));
        mvc.perform(patch(location).header("Authorization", bearer(admin)).contentType(APPLICATION_JSON)
                .content("{\"expectedVersion\":0,\"active\":true}")).andExpect(status().isConflict());
        assertStatus(() -> memberships.create(scope, new CreateDepartmentRequest("brigada a", "XX", null, true)), 409);
        assertStatus(() -> memberships.create(scope, new CreateDepartmentRequest("Otra", "ba", null, true)), 409);
        memberships.create(new Scope(admin.user().id(), 0, other),
                new CreateDepartmentRequest("Brigada A", "ba", null, true));
        mvc.perform(get(collection).param("eligible", "yes").header("Authorization", bearer(operator)))
                .andExpect(status().isBadRequest());
        mvc.perform(get(collection).param("extra", "true").header("Authorization", bearer(operator)))
                .andExpect(status().isBadRequest());
        mvc.perform(get(collection).param("active", "false").param("pageSize", "1").header("Authorization",
                bearer(operator))).andExpect(status().isOk()).andExpect(jsonPath("$.pagination.totalItems").value(1))
                .andExpect(jsonPath("$.data[0].id").value(team.toString()));
        memberships.create(scope, new CreateDepartmentRequest("Zonas verdes", "ZV", null, true));
        memberships.create(scope, new CreateDepartmentRequest("Alumbrado", "AL", null, true));
        mvc.perform(get(collection).param("pageSize", "1").param("page", "2").header("Authorization", bearer(operator)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.pagination.totalItems").value(3))
                .andExpect(jsonPath("$.pagination.totalPages").value(3))
                .andExpect(jsonPath("$.data[0].id").value(team.toString()));
        mvc.perform(get(collection).param("pageSize", "1").param("page", "2").param("active", "true")
                .header("Authorization", bearer(operator))).andExpect(status().isOk())
                .andExpect(jsonPath("$.pagination.totalItems").value(2))
                .andExpect(jsonPath("$.data[0].name").value("Zonas verdes"));
        UUID episode = technician(owner, unit);
        mvc.perform(get("/api/v1/departments/" + unit + "/technicians").param("eligible", "true")
                .header("Authorization", bearer(coordinator))).andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].id").value(episode.toString()))
                .andExpect(jsonPath("$.data[0].email").doesNotExist())
                .andExpect(jsonPath("$.data[0].roles").doesNotExist());
        memberships.edit(scope, team, new EditTeamRequest(1L, null, null, null, true));
        String member = mvc
                .perform(post(location + "/members").header("Authorization", bearer(coordinator))
                        .contentType(APPLICATION_JSON).content("{\"departmentMembershipId\":\"" + episode + "\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getHeader("Location");
        mvc.perform(post(member.replace(unit.toString(), other.toString()) + "/termination").header("Authorization",
                bearer(operator))).andExpect(status().isNotFound());
        mvc.perform(get(member).header("Authorization", bearer(operator))).andExpect(status().isOk())
                .andExpect(jsonPath("$.email").doesNotExist());
        mvc.perform(post(member + "/termination").header("Authorization", bearer(coordinator)))
                .andExpect(status().isOk());
        mvc.perform(post(member + "/termination").header("Authorization", bearer(coordinator)))
                .andExpect(status().isConflict());
        assertThat(memberships.join(scope, team, episode).id().toString())
                .isNotEqualTo(member.substring(member.lastIndexOf('/') + 1));
        String termination = "/api/v1/departments/" + unit + "/memberships/" + episode + "/termination";
        mvc.perform(post(termination).header("Authorization", bearer(coordinator))).andExpect(status().isForbidden());
        mvc.perform(post(termination.replace(unit.toString(), other.toString())).header("Authorization", bearer(admin)))
                .andExpect(status().isNotFound());
        mvc.perform(post(termination).header("Authorization", bearer(admin))).andExpect(status().isOk());
        mvc.perform(post(termination).header("Authorization", bearer(admin))).andExpect(status().isConflict());
        jdbc.update("insert into user_roles values (?,'OPERATOR')", coordinator.user().id());
        String remote = collection.replace(unit.toString(), other.toString());
        mvc.perform(get(remote).header("Authorization", bearer(coordinator))).andExpect(status().isOk());
        mvc.perform(post(remote).header("Authorization", bearer(coordinator)).contentType(APPLICATION_JSON)
                .content(payload)).andExpect(status().isForbidden());
    }

    /** Prepara un episodio técnico concreto para los casos de organización. */
    private UUID technician(TokenDTO account, UUID department) {
        return jdbc.queryForObject("""
                insert into department_memberships(id,user_id,department_id,role_code,joined_at)
                values(uuidv7(),?,?,'TECHNICIAN',now()) returning id
                """, UUID.class, account.user().id(), department);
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

    @Autowired
    WorkService work;
    @Autowired
    UserService users;

    /** Prepara la versión 3 sin omitir validación, prioridad ni derivación. */
    private UUID route(ReportDTO source, UUID unit) {
        UUID actor = operator.user().id();
        processing.review(actor, 0, source.reportId(), validate(0));
        processing.prioritize(actor, 0, source.incidentId(), priority(1));
        processing.refer(actor, 0, source.incidentId(), referral(unit, 2));
        return source.incidentId();
    }

    /** Contexto de un actor de prueba con token recién emitido. */
    private WorkService.Scope as(TokenDTO actor, UUID parent) {
        return new WorkService.Scope(actor.user().id(), 0, parent);
    }

    /** Solicitud individual con referencia opcional a la asignación sustituida. */
    private WorkRequest direct(TokenDTO tech, long version, UUID previous) {
        return new WorkRequest(version, previous, tech.user().id(), null, null, "Reparación de calzada");
    }

    /** Acción técnica o de supervisión. */
    private WorkRequest action(long version, UUID previous, IncidentStatus target) {
        return new WorkRequest(version, previous, null, null, target, "Intervención comprobada");
    }

    /** Ejecuta la ruta HTTP y comprueba la referencia recuperable de los hechos. */
    private String send(TokenDTO actor, String url, String body, int expected) throws Exception {
        var response = mvc
                .perform(post(url).header("Authorization", bearer(actor)).contentType(APPLICATION_JSON).content(body))
                .andExpect(status().is(expected)).andReturn().getResponse();
        if (expected == 201) {
            String location = response.getHeader("Location");
            assertThat(location).startsWith(url + "/");
            mvc.perform(get(location).header("Authorization", bearer(operator))).andExpect(status().isOk());
            return location.substring(location.lastIndexOf('/') + 1);
        }
        return response.getContentAsString();
    }

    /** Validación uniforme de UUID en filtros y rutas de las tres colecciones operativas. */
    @Test
    void municipalRoutesRejectShortUuidGroups() throws Exception {
        String incident = "/api/v1/incidents/1-1-1-1-1";
        for (String path : List.of(incident + "/assignments", incident + "/comments",
                incident + "/assignments/" + UUID.randomUUID() + "/attachments")) {
            mvc.perform(get(path).header("Authorization", bearer(operator))).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("INVALID_PARAMETER"));
        }
        mvc.perform(get("/api/v1/incidents/assigned-to-me").param("departmentId", "1-1-1-1-1").header("Authorization",
                bearer(operator))).andExpect(status().isBadRequest());
    }

    private static final String DASHBOARD = "/api/v1/analytics/statistics";
    private static final String DIRECTORY = "/api/v1/analytics/incidents";
    private static final String PANEL_MAP = "/api/v1/map/incidents?scope=operational&minLat=36&minLon=-6"
            + "&maxLat=38&maxLon=-3&zoom=8";

    private ReportDTO createInProvince() {
        return reports.create(owner.user().id(), 0, new CreateReportRequest("Bache grande", "Pavimento deteriorado",
                new CoordinatesDTO(36.7213, -4.4214, null), null));
    }

    private void locateInitialIncident() {
        // El fixture general usa un punto fuera del contorno IGN. El viewport no sustituye al contorno.
        jdbc.update("update incidents set latitude=36.7213, longitude=-4.4214 where id=?", current().incidentId());
    }

    private String dashboard(TokenDTO reader, int expected) throws Exception {
        return mvc.perform(get(DASHBOARD).header("Authorization", bearer(reader)))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.total").value(expected)).andReturn().getResponse().getContentAsString();
    }

    private void panel(TokenDTO reader, int expected) throws Exception {
        dashboard(reader, expected);
        mvc.perform(get(DIRECTORY).header("Authorization", bearer(reader)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.pagination.totalItems").value(expected));
        mvc.perform(get(PANEL_MAP).header("Authorization", bearer(reader)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalIncidents").value(expected));
    }

    @Test
    void dashboardRechecksEvenWarmEntriesAndInvalidatesOnlyAfterCommit() throws Exception {
        locateInitialIncident();
        var admin = account("ADMIN");
        var warm = dashboard(operator, 1);
        assertThat(dashboard(admin, 1)).isEqualTo(warm);
        assertThat(json.readTree(warm).get("meanResolutionHours").isNull()).isTrue();
        assertThat(json.readTree(warm).at("/byPriority/0/key").isNull()).isTrue();
        assertThat(json.readTree(warm).at("/byCategory/0/key").isNull()).isTrue();
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            createInProvince();
            tx.setRollbackOnly();
        });
        assertThat(dashboard(operator, 1)).isEqualTo(warm);
        var extra = createInProvince();
        panel(operator, 2);
        duplicates.associate(operator.user().id(), 0, extra.reportId(), move(extra, current().incidentId(), 0));
        panel(admin, 1);
        jdbc.update("delete from user_roles where user_id=? and role_code='OPERATOR'", operator.user().id());
        for (String url : List.of(DASHBOARD, DIRECTORY, PANEL_MAP)) {
            mvc.perform(get(url)).andExpect(status().isUnauthorized());
            for (var reader : List.of(owner, account("AUDITOR"), operator)) {
                mvc.perform(get(url).header("Authorization", bearer(reader))).andExpect(status().isForbidden())
                        .andExpect(jsonPath("$.total").doesNotExist()).andExpect(jsonPath("$.items").doesNotExist());
            }
        }
        jdbc.update("update users set email_verified=false where id=?", admin.user().id());
        mvc.perform(get(DASHBOARD).header("Authorization", bearer(admin))).andExpect(status().isForbidden());
        jdbc.update("update users set active=false where id=?", admin.user().id());
        mvc.perform(get(DASHBOARD).header("Authorization", bearer(admin))).andExpect(status().isUnauthorized());
    }

    @Test
    void dashboardUnionsCurrentMembershipsWithoutPublicOrUnassignedRows() throws Exception {
        locateInitialIncident();
        var admin = account("ADMIN");
        var mixed = account(null);
        var tech = account(null);
        var other = account(null);
        UUID first = department(), second = department();
        coordinate(mixed, first);
        technician(mixed, second);
        technician(other, second);
        UUID parent = route(current(), first);
        UUID another = route(createInProvince(), second);
        createInProvince();
        panel(operator, 3);
        panel(mixed, 1);
        panel(other, 0);
        var manager = as(admin, another);
        var job = work.assign(manager, direct(mixed, 3, null));
        panel(mixed, 2);
        panel(other, 0);
        var replacement = work.assign(manager, direct(other, 4, job.id()));
        panel(mixed, 1);
        panel(other, 1);
        mvc.perform(get(DIRECTORY).param("departmentId", second.toString()).header("Authorization", bearer(mixed)))
                .andExpect(jsonPath("$.pagination.totalItems").value(0));
        work.accept(as(other, another), replacement.id(), action(5, null, null));
        work.change(as(other, another), action(6, replacement.id(), IncidentStatus.IN_PROGRESS));
        work.change(as(other, another), action(7, replacement.id(), IncidentStatus.RESOLVED));
        panel(other, 0);
        var org = new Scope(admin.user().id(), 0, first);
        UUID team = memberships.create(org, new CreateDepartmentRequest("Brigada", "BR", null, null)).id();
        var member = memberships.join(org, team, technician(tech, first));
        memberships.join(org, team, technician(other, first));
        work.assign(as(admin, parent), new WorkRequest(3, null, null, team, null, "Revisión"));
        panel(tech, 1);
        memberships.leave(org, team, member.id());
        panel(tech, 0);
        panel(other, 1);
        jdbc.update("update department_memberships set left_at=now() where user_id=? and department_id=?",
                mixed.user().id(), first);
        panel(mixed, 0);
    }

    @Test
    void dashboardCivilBoundariesFiltersSortingAndErrors() throws Exception {
        locateInitialIncident();
        UUID unit = department(), parent = route(current(), unit);
        var added = createInProvince();
        jdbc.update("update incidents set created_at='2026-03-28T23:00:00Z' where id=?", parent);
        jdbc.update("update incidents set created_at='2026-03-29T22:00:00Z' where id=?", added.incidentId());
        var authHeader = bearer(operator);
        for (String url : List.of(DASHBOARD, DIRECTORY, PANEL_MAP)) {
            String total = url.equals(DASHBOARD) ? "$.total" : url.equals(DIRECTORY)
                    ? "$.pagination.totalItems" : "$.totalIncidents";
            mvc.perform(get(url).header("Authorization", authHeader).param("from", "2026-03-29")
                    .param("to", "2026-03-29")).andExpect(status().isOk()).andExpect(jsonPath(total).value(1));
            mvc.perform(get(url).header("Authorization", authHeader).param("from", "2026-03-28")
                    .param("to", "2026-03-30").param("categoryId", category.toString()).param("priority", "HIGH")
                    .param("status", "ASSIGNED_TO_DEPARTMENT").param("departmentId", unit.toString()))
                    .andExpect(status().isOk()).andExpect(jsonPath(total).value(1));
            for (String query : List.of("from=2026-01-01", "from=2026-01-01&to=2026-04-01", "to=2026-10-25",
                    "from=2026-02-29&to=2026-03-01", "districtId=0", "priority=HIGH&priority=LOW",
                    "from=2026-03-02&to=2026-03-01")) {
                mvc.perform(get(url + (url.contains("?") ? "&" : "?") + query).header("Authorization", authHeader))
                        .andExpect(status().isBadRequest());
            }
        }
        mvc.perform(get(DASHBOARD + "?from=2026-03-28&to=2026-03-30").header("Authorization", authHeader))
                .andExpect(jsonPath("$.active").value(2)).andExpect(jsonPath("$.urgentActive").value(1))
                .andExpect(jsonPath("$.createdDaily[0].count").value(0))
                .andExpect(jsonPath("$.createdDaily[1].count").value(1))
                .andExpect(jsonPath("$.createdDaily[2].count").value(1));
        jdbc.update("update incidents set created_at='2026-10-25T22:59:59.999999Z' where id=?", parent);
        mvc.perform(get(DASHBOARD + "?from=2026-10-25&to=2026-10-25").header("Authorization", authHeader))
                .andExpect(jsonPath("$.total").value(1));
        mvc.perform(get(DIRECTORY + "?pageSize=1&sort=priority,desc&page=2").header("Authorization", authHeader))
                .andExpect(jsonPath("$.data[0].incidentId").value(added.incidentId().toString()))
                .andExpect(jsonPath("$.pagination.totalPages").value(2));
        for (String suffix : List.of("pageSize=101", "page=0", "sort=unknown")) {
            mvc.perform(get(DIRECTORY + "?" + suffix).header("Authorization", authHeader))
                    .andExpect(status().isBadRequest());
        }
        for (String suffix : List.of("priority=LOW", "scope=invalid")) {
            mvc.perform(get(PANEL_MAP.replace("scope=operational", suffix)).header("Authorization", authHeader))
                    .andExpect(status().isBadRequest());
        }
    }

    @Test
    void dashboardKeepsFirstResolutionAfterReopening() throws Exception {
        var admin = account("ADMIN");
        var tech = account(null);
        UUID unit = department(), parent = route(current(), unit);
        technician(tech, unit);
        var job = work.assign(as(admin, parent), direct(tech, 3, null));
        work.accept(as(tech, parent), job.id(), action(4, null, null));
        work.change(as(tech, parent), action(5, job.id(), IncidentStatus.IN_PROGRESS));
        fixClock(Instant.now().plusSeconds(7200));
        work.change(as(tech, parent), action(6, job.id(), IncidentStatus.RESOLVED));
        work.change(as(admin, parent), action(7, null, IncidentStatus.ASSIGNED_TO_DEPARTMENT));
        fixClock(Instant.now());
        var result = json.readTree(dashboard(operator, 1));
        assertThat(result.get("active").asInt()).isOne();
        assertThat(result.get("resolutionSample").asInt()).isOne();
        assertThat(result.get("meanResolutionHours").asDouble()).isBetween(1.99, 2.01);
    }

    /** Ciclo individual completo, con pérdida de ámbito y expediente cerrado terminal. */
    @Test
    void workHttpCycleAndStrictVariants() throws Exception {
        var admin = account("ADMIN");
        var unrelated = account(null);
        UUID unit = department(), parent = route(current(), unit);
        technician(owner, unit);
        technician(unrelated, unit);
        String path = "/api/v1/incidents/" + parent, jobs = path + "/assignments", changes = path + "/status-changes";
        String tag = ownerTag(id);
        var original = current();
        int audits = count("audit_outbox");
        String body = "{\"expectedIncidentVersion\":3,\"technicianId\":\"" + owner.user().id()
                + "\",\"reason\":\" Refuerzo de turno \"}";
        for (String invalid : List.of(body.replace(":3", ":3.0"), body.replace(":3", ":\"3\""),
                body.replace(":3", ":3,\"teamId\":null"), body.replace(":3", ":3,\"expectedIncidentVersion\":3"),
                body.replace(":3", ":3,\"other\":1"), body.replace(owner.user().id().toString(), "123")))
            send(admin, jobs, invalid, 400);
        send(operator, jobs, body, 403);
        send(unrelated, jobs, body, 404);
        send(admin, jobs, body.replace(" Refuerzo de turno ", " x "), 422);
        String job = send(admin, jobs, body, 201);
        String accept = jobs + "/" + job + "/acceptance";
        String start = "{\"expectedIncidentVersion\":4,\"assignmentId\":\"" + job + "\",\"toStatus\":\"IN_PROGRESS\"}";
        send(owner, changes, start, 409);
        send(owner, changes, start.replace(":4", ":4,\"reason\":null"), 400);
        send(admin, accept, "{\"expectedIncidentVersion\":4}", 403);
        send(owner, jobs + "/" + UUID.randomUUID() + "/acceptance", "{\"expectedIncidentVersion\":4}", 404);
        mvc.perform(get("/api/v1/incidents/assigned-to-me").param("accepted", "false")
                .param("departmentId", unit.toString()).param("sort", "priority,desc").param("pageSize", "1")
                .header("Authorization", bearer(owner))).andExpect(status().isOk())
                .andExpect(jsonPath("$.pagination.totalItems").value(1))
                .andExpect(jsonPath("$.data[0].currentAssignment.id").value(job))
                .andExpect(jsonPath("$.data[0].reportCount").doesNotExist());
        mvc.perform(get(path).header("Authorization", bearer(owner))).andExpect(status().isOk())
                .andExpect(jsonPath("$.currentAssignment.accepted").value(false));
        mvc.perform(get(path + "/priority-decisions").header("Authorization", bearer(owner)))
                .andExpect(status().isNotFound());
        mvc.perform(get(jobs).header("Authorization", bearer(owner))).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1));
        String assignedTag = ownerTag(id);
        send(owner, accept, "{\"expectedIncidentVersion\":4}", 200);
        assertThat(ownerTag(id)).isEqualTo(assignedTag);
        assertThat(send(owner, accept, "{\"expectedIncidentVersion\":4}", 409)).contains("PROCESSING_VERSION_MISMATCH");
        assertThat(send(owner, accept, "{\"expectedIncidentVersion\":5}", 409)).contains("ALREADY_ACCEPTED");
        send(owner, changes, start.replace(":4", ":5"), 201);
        mvc.perform(get(changes).header("Authorization", bearer(owner))).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(2));
        send(owner, changes,
                start.replace(":4", ":6,\"resolutionNotes\":\"Firme renovado\"").replace("IN_PROGRESS", "RESOLVED"),
                201);
        mvc.perform(get(path).header("Authorization", bearer(owner))).andExpect(status().isNotFound());
        String close = "{\"expectedIncidentVersion\":7,\"toStatus\":\"CLOSED\",\"reason\":\"Revisión completa\"}";
        send(admin, changes, close, 201);
        send(admin, changes, close.replace(":7", ":8"), 409);
        send(admin, jobs, body.replace(":3", ":8"), 409);
        assertThat(operational.get(admin.user().id(), 0, parent).status()).isEqualTo(IncidentStatus.CLOSED);
        assertThat(ownerTag(id)).isNotEqualTo(tag);
        assertThat(current().version()).isEqualTo(original.version());
        assertThat(current().updatedAt()).isEqualTo(original.updatedAt());
        assertThat(count("audit_outbox")).isEqualTo(audits + 7);
        assertThat(count("incident_status_changes")).isEqualTo(5);
    }

    /** Cambiar de destino no transfiere la aceptación ni descongela el enrutamiento. */
    @Test
    void workReassignmentAndWithdrawalFreezeRouting() throws Exception {
        var admin = account("ADMIN");
        var first = account(null);
        var second = account(null);
        UUID unit = department(), parent = route(current(), unit);
        technician(first, unit);
        technician(second, unit);
        technician(admin, unit);
        var supervisor = as(admin, parent);
        assertStatus(() -> work.assign(supervisor, direct(admin, 3, null)), 403);
        assertThat(compete(() -> work.assign(supervisor, direct(first, 3, null)),
                () -> work.assign(supervisor, direct(first, 3, null)))).containsExactlyInAnyOrder(200, 409);
        UUID a = operational.get(supervisor.actor(), 0, parent).currentAssignment().id();
        assertStatus(() -> work.assign(supervisor, direct(first, 4, a)), 409);
        var b = work.assign(supervisor, direct(second, 4, a));
        work.accept(as(second, parent), b.id(), action(5, null, null));
        var c = work.assign(supervisor, direct(first, 6, b.id()));
        assertThat(c.acceptedAt()).isNull();
        assertThat(count("incident_status_changes")).isEqualTo(2);
        work.accept(as(first, parent), c.id(), action(7, null, null));
        work.change(as(first, parent), action(8, c.id(), IncidentStatus.IN_PROGRESS));
        var d = work.assign(supervisor, direct(second, 9, c.id()));
        assertThat(d.acceptedBy()).isNull();
        assertStatus(() -> work.withdraw(supervisor, c.id(), action(10, null, null)), 409);
        assertThat(work.withdraw(supervisor, d.id(), action(10, null, null)).outcome()).isEqualTo("WITHDRAWN");
        assertStatus(() -> processing.refer(supervisor.actor(), 0, parent, referral(unit, 11)), 409);
        assertStatus(() -> processing.prioritize(supervisor.actor(), 0, parent, priority(11)), 409);
        assertThat(count("assignments")).isEqualTo(4);
        assertThat(count("incident_status_changes")).isEqualTo(5);
    }

    /** La baja de los dos últimos miembros se serializa y solo retira una vez el trabajo colectivo. */
    @Test
    void workCollectiveAcceptanceAndUrgentWithdrawal() throws Exception {
        var admin = account("ADMIN");
        var a = account(null);
        var b = account(null);
        UUID unit = department(), parent = route(current(), unit);
        var org = new Scope(admin.user().id(), 0, unit);
        UUID team = memberships.create(org, new CreateDepartmentRequest("Brigada", "BR", null, null)).id();
        memberships.join(org, team, technician(a, unit));
        memberships.join(org, team, technician(b, unit));
        var job = work.assign(as(admin, parent), new WorkRequest(3, null, null, team, null, "Turno de tarde"));
        assertThat(compete(() -> work.accept(as(a, parent), job.id(), action(4, null, null)),
                () -> work.accept(as(b, parent), job.id(), action(4, null, null)))).containsExactlyInAnyOrder(200, 409);
        var off = new AdminUpdateUserRequest(false);
        assertThat(compete(() -> users.updateUser(org.actor(), 0, a.user().id(), off),
                () -> users.updateUser(org.actor(), 0, b.user().id(), off))).containsOnly(200);
        assertThat(jdbc.queryForObject("select outcome from assignments where accepted_at is not null", String.class))
                .isEqualTo("WITHDRAWN");
        assertThat(operational.get(org.actor(), 0, parent).version()).isEqualTo(6);
        assertThat(jdbc.queryForList("""
                select payload::jsonb->>'action' from audit_outbox where payload::jsonb->>'requestId' = (
                    select payload::jsonb->>'requestId' from audit_outbox where payload::jsonb->>'resourceId'=?
                    and payload::jsonb->>'action'='WORK_ENDED') and payload::jsonb->>'actorUserId'=?
                """, String.class, job.id().toString(), org.actor().toString()))
                .containsExactlyInAnyOrder("USER_DEACTIVATED", "WORK_ENDED", "INCIDENT_STATUS_CHANGED");
        assertThat(jdbc.queryForList("""
                select payload::jsonb->>'action' from audit_outbox where payload::jsonb->>'resourceId' in (?,?)
                """, String.class, team.toString(), job.id().toString())).containsExactlyInAnyOrder("TEAM_CREATED",
                "WORK_ASSIGNED", "WORK_ACCEPTED", "WORK_ENDED");
        users.updateUser(org.actor(), 0, a.user().id(), new AdminUpdateUserRequest(true));
        assertStatus(() -> operational.get(a.user().id(), 0, parent), 401);
        assertStatus(() -> operational.get(a.user().id(), 1, parent), 404);
        assertThat(count("incident_status_changes")).isEqualTo(3);
    }

    /** Una resolución anterior no habilita el cierre de la última por su propio autor. */
    @Test
    void workReopenLateReviewAndSeparationWithBackwardsClock() {
        var admin = account("ADMIN");
        var tech = account("ADMIN");
        UUID unit = department(), parent = route(current(), unit);
        technician(tech, unit);
        var manager = as(admin, parent);
        var executor = as(tech, parent);
        var late = create(owner);
        fixClock(Instant.now().minusSeconds(60));
        var first = work.assign(manager, direct(tech, 3, null));
        work.accept(executor, first.id(), action(4, null, null));
        work.change(executor, action(5, first.id(), IncidentStatus.IN_PROGRESS));
        duplicates.associate(operator.user().id(), 0, late.reportId(), move(late, parent, 6));
        var resolution = work.change(executor, action(7, first.id(), IncidentStatus.RESOLVED));
        assertStatus(() -> work.change(executor, action(8, null, IncidentStatus.CLOSED)), 403);
        assertStatus(() -> work.change(manager, action(8, null, IncidentStatus.CLOSED)), 409);
        var next = create(owner);
        assertStatus(() -> duplicates.associate(operator.user().id(), 0, next.reportId(), move(next, parent, 8)), 409);
        processing.review(operator.user().id(), 0, late.reportId(), review("VALIDATE", null, 1));
        var resolved = operational.get(manager.actor(), 0, parent);
        assertThat(resolved.resolvedAt()).isEqualTo(resolution.changedAt());
        assertThat(resolved.status()).isEqualTo(IncidentStatus.RESOLVED);
        work.change(executor, action(9, null, IncidentStatus.ASSIGNED_TO_DEPARTMENT));
        assertThat(operational.get(manager.actor(), 0, parent).resolvedAt()).isNull();
        duplicates.associate(operator.user().id(), 0, next.reportId(), move(next, parent, 10));
        var second = work.assign(manager, direct(tech, 11, null));
        work.accept(executor, second.id(), action(12, null, null));
        work.change(executor, action(13, second.id(), IncidentStatus.IN_PROGRESS));
        var latest = work.change(executor, action(14, second.id(), IncidentStatus.RESOLVED));
        assertThat(latest.changedAt()).isAfter(resolution.changedAt());
        processing.review(operator.user().id(), 0, next.reportId(), review("REJECT", "Duplicado sin objeto", 1));
        work.change(manager, action(16, null, IncidentStatus.CLOSED));
        var closed = operational.get(manager.actor(), 0, parent);
        assertThat(closed.resolvedAt()).isEqualTo(latest.changedAt());
        assertThat(closed.closedAt()).isAfter(latest.changedAt());
    }

    /** Inyecta fallos SQL antes y después del cambio de trabajo y comprueba el rollback completo. */
    @Test
    void workRollbackReplacementStateAndAccount() {
        var admin = account("ADMIN");
        var tech = account(null);
        var other = account(null);
        UUID unit = department(), parent = route(current(), unit);
        technician(tech, unit);
        technician(other, unit);
        var supervisor = as(admin, parent);
        var job = work.assign(supervisor, direct(tech, 3, null));
        jdbc.execute("alter table assignments add constraint fail_new check(ended_at is not null) not valid");
        try {
            assertThatThrownBy(() -> work.assign(supervisor, direct(other, 4, job.id())))
                    .isInstanceOf(DataIntegrityViolationException.class);
        } finally {
            jdbc.execute("alter table assignments drop constraint fail_new");
        }
        assertThat(operational.get(supervisor.actor(), 0, parent).currentAssignment().id()).isEqualTo(job.id());
        jdbc.execute("alter table incident_status_changes add constraint fail_fact check(false) not valid");
        try {
            assertThatThrownBy(() -> work.withdraw(supervisor, job.id(), action(4, null, null)))
                    .isInstanceOf(DataIntegrityViolationException.class);
            assertThatThrownBy(
                    () -> users.updateUser(supervisor.actor(), 0, tech.user().id(), new AdminUpdateUserRequest(false)))
                            .isInstanceOf(DataIntegrityViolationException.class);
        } finally {
            jdbc.execute("alter table incident_status_changes drop constraint fail_fact");
        }
        assertThat(operational.get(tech.user().id(), 0, parent).version()).isEqualTo(4);
        assertThat(count("assignments")).isOne();
        assertThat(count("incident_status_changes")).isEqualTo(2);
    }

    /** La misma baja cubre varias unidades y conserva la aceptación del equipo con relevo. */
    @Test
    void workWithdrawalAcrossDepartmentsAndSurvivingTeam() {
        var admin = account("ADMIN");
        var tech = account(null);
        var other = account(null);
        UUID unit = department(), second = department();
        var org = new Scope(admin.user().id(), 0, unit);
        UUID team = memberships.create(org, new CreateDepartmentRequest("Guardia", "GR", null, null)).id();
        memberships.join(org, team, technician(tech, unit));
        memberships.join(org, team, technician(other, unit));
        technician(tech, second);
        UUID a = route(current(), unit), b = route(create(owner), second), c = route(create(owner), unit);
        work.assign(as(admin, a), direct(tech, 3, null));
        work.assign(as(admin, b), direct(tech, 3, null));
        var teamJob = work.assign(as(admin, c), new WorkRequest(3, null, null, team, null, "Turno nocturno"));
        fixClock(teamJob.assignedAt().plusSeconds(120));
        var accepted = work.accept(as(tech, c), teamJob.id(), action(4, null, null));
        fixClock(teamJob.assignedAt());
        users.updateUser(org.actor(), 0, tech.user().id(), new AdminUpdateUserRequest(false));
        assertThat(jdbc.queryForObject("select count(*) from assignments where outcome='WITHDRAWN'", Integer.class))
                .isEqualTo(2);
        assertThat(jdbc.queryForObject("select count(distinct ended_at) from assignments", Integer.class)).isOne();
        var securityTime = jdbc.queryForObject("select updated_at from users where id=?", java.sql.Timestamp.class,
                tech.user().id());
        assertThat(securityTime.toInstant()).isAfter(accepted.acceptedAt());
        assertThat(jdbc.queryForList("select distinct ended_at from assignments where outcome='WITHDRAWN'",
                java.sql.Timestamp.class)).containsExactly(securityTime);
        assertThat(operational.get(other.user().id(), 0, c).currentAssignment().accepted()).isTrue();
        users.updateUser(org.actor(), 0, tech.user().id(), new AdminUpdateUserRequest(true));
        assertThat(operational.assigned(tech.user().id(), 1, 1, 20, null, null, null, true, null).data())
                .extracting(row -> row.incidentId()).containsExactly(c);
        work.change(as(other, c), action(5, teamJob.id(), IncidentStatus.IN_PROGRESS));
        work.change(as(other, c), action(6, teamJob.id(), IncidentStatus.RESOLVED));
    }

    /** Cada par compite sobre la misma versión. Un único cambio efectivo decide el estado siguiente. */
    @Test
    void workCompetesWithRoutingAndExecution() throws Exception {
        var admin = account("ADMIN");
        var tech = account(null);
        var next = account(null);
        UUID unit = department(), parent = route(current(), unit);
        technician(tech, unit);
        technician(next, unit);
        var manager = as(admin, parent);
        var executor = as(tech, parent);
        var job = work.assign(manager, direct(tech, 3, null));
        assertThat(compete(() -> processing.refer(manager.actor(), 0, parent, referral(unit, 4)),
                () -> processing.prioritize(manager.actor(), 0, parent, priority(4)))).containsOnly(409);
        var acceptance = compete(() -> work.accept(executor, job.id(), action(4, null, null)),
                () -> work.withdraw(manager, job.id(), action(4, null, null)));
        assertThat(acceptance).contains(200).containsAnyOf(404, 409);
        var snapshot = operational.get(manager.actor(), 0, parent);
        assertThat(snapshot.version()).isEqualTo(5);
        if (snapshot.currentAssignment() == null) {
            var repeat = work.assign(manager, direct(tech, 5, null));
            work.accept(executor, repeat.id(), action(6, null, null));
        }
        var active = operational.get(manager.actor(), 0, parent);
        UUID key = active.currentAssignment().id();
        long version = active.version();
        var start = compete(() -> work.change(executor, action(version, key, IncidentStatus.IN_PROGRESS)),
                () -> work.assign(manager, direct(next, version, key)));
        assertThat(start).contains(200).containsAnyOf(404, 409);
        var progress = operational.get(manager.actor(), 0, parent);
        assertThat(progress.version()).isEqualTo(version + 1);
        if (start.getFirst() != 200) {
            var replacement = progress.currentAssignment();
            assertThat(replacement.accepted()).isFalse();
            work.accept(as(next, parent), replacement.id(), action(version + 1, null, null));
            work.change(as(next, parent), action(version + 2, replacement.id(), IncidentStatus.IN_PROGRESS));
        }
        var executing = operational.get(manager.actor(), 0, parent);
        var actor = start.getFirst() == 200 ? executor : as(next, parent);
        UUID last = executing.currentAssignment().id();
        var resolution = compete(() -> work.change(actor, action(executing.version(), last, IncidentStatus.RESOLVED)),
                () -> work.withdraw(manager, last, action(executing.version(), null, null)));
        assertThat(resolution).contains(200).containsAnyOf(404, 409);
        var result = operational.get(manager.actor(), 0, parent);
        assertThat(result.currentAssignment()).isNull();
        assertThat(result.version()).isEqualTo(executing.version() + 1);
        assertThat(result.status()).isEqualTo(
                resolution.getFirst() == 200 ? IncidentStatus.RESOLVED : IncidentStatus.ASSIGNED_TO_DEPARTMENT);
    }

    /** La retirada del último ejecutor y la revocación del episodio no dejan adscripciones huérfanas. */
    @Test
    void workTeamTopologyRacesAndSelfAssignment() throws Exception {
        var admin = account("ADMIN");
        var tech = account(null);
        UUID unit = department(), parent = route(current(), unit);
        var org = new Scope(admin.user().id(), 0, unit);
        var manager = as(admin, parent);
        UUID team = memberships.create(org, new CreateDepartmentRequest("Equipo Norte", "EN", null, null)).id();
        var self = memberships.join(org, team, technician(admin, unit));
        var request = new WorkRequest(3, null, null, team, null, "Turno de noche");
        assertStatus(() -> work.assign(manager, request), 403);
        memberships.leave(org, team, self.id());
        UUID episode = technician(tech, unit);
        var member = memberships.join(org, team, episode);
        var race = compete(() -> memberships.leave(org, team, member.id()), () -> work.assign(manager, request));
        if (race.getFirst() == 200) {
            assertThat(race.getLast()).isEqualTo(422);
            assertThat(count("assignments")).isZero();
        } else {
            assertThat(race).containsExactly(409, 200);
            var current = operational.get(manager.actor(), 0, parent).currentAssignment();
            work.withdraw(manager, current.id(), action(4, null, null));
            memberships.leave(org, team, member.id());
        }
        var result = compete(() -> memberships.end(org, episode), () -> memberships.join(org, team, episode));
        assertThat(result.getFirst()).isEqualTo(200);
        assertThat(result.getLast()).isIn(200, 409, 422);
        assertThat(memberships.members(org, team, 1, 20, true, null).data()).isEmpty();
    }

    /** La baja siempre prevalece sobre una acción técnica, salvo el trabajo ya resuelto. */
    @Test
    void workUrgentDeactivationAgainstEveryExecutionStep() throws Exception {
        var admin = account("ADMIN");
        UUID unit = department();
        for (int step = 0; step < 4; step++) {
            var tech = account(null);
            technician(tech, unit);
            UUID parent = route(create(owner), unit);
            var manager = as(admin, parent);
            var executor = as(tech, parent);
            var job = step == 0 ? null : work.assign(manager, direct(tech, 3, null));
            if (step > 1)
                work.accept(executor, java.util.Objects.requireNonNull(job).id(), action(4, null, null));
            if (step > 2)
                work.change(executor,
                        action(5, java.util.Objects.requireNonNull(job).id(), IncidentStatus.IN_PROGRESS));
            Callable<?> operation = switch (step) {
            case 0 -> () -> work.assign(manager, direct(tech, 3, null));
            case 1 -> () -> work.accept(executor, java.util.Objects.requireNonNull(job).id(), action(4, null, null));
            case 2 -> () -> work.change(executor,
                    action(5, java.util.Objects.requireNonNull(job).id(), IncidentStatus.IN_PROGRESS));
            default -> () -> work.change(executor,
                    action(6, java.util.Objects.requireNonNull(job).id(), IncidentStatus.RESOLVED));
            };
            var race = compete(operation,
                    () -> users.updateUser(manager.actor(), 0, executor.actor(), new AdminUpdateUserRequest(false)));
            assertThat(race.getLast()).isEqualTo(200);
            assertThat(race.getFirst()).isIn(200, step == 0 ? 422 : 401);
            var result = operational.get(manager.actor(), 0, parent);
            assertThat(result.currentAssignment()).isNull();
            assertThat(result.status()).isEqualTo(step == 3 && race.getFirst() == 200 ? IncidentStatus.RESOLVED
                    : IncidentStatus.ASSIGNED_TO_DEPARTMENT);
            if (step == 0) {
                var retry = compete(
                        () -> users.updateUser(manager.actor(), 0, executor.actor(), new AdminUpdateUserRequest(true)),
                        () -> work.assign(manager, direct(tech, result.version(), null)));
                assertThat(retry.getFirst()).isEqualTo(200);
                assertThat(retry.getLast()).isIn(200, 422);
                assertThat(operational.get(manager.actor(), 0, parent).currentAssignment() != null)
                        .isEqualTo(retry.getLast() == 200);
            }
        }
    }

    /** El bloqueo del expediente decide si el tardío entra antes de resolver. El cierre espera revisión completa. */
    @Test
    void workResolutionAndClosureSerializeWithLateReports() throws Exception {
        var admin = account("ADMIN");
        var tech = account(null);
        UUID unit = department(), parent = route(current(), unit);
        technician(tech, unit);
        var manager = as(admin, parent);
        var executor = as(tech, parent);
        var job = work.assign(manager, direct(tech, 3, null));
        work.accept(executor, job.id(), action(4, null, null));
        work.change(executor, action(5, job.id(), IncidentStatus.IN_PROGRESS));
        var pending = create(owner);
        UUID reviewer = operator.user().id();
        duplicates.associate(reviewer, 0, pending.reportId(), move(pending, parent, 6));
        var late = create(owner);
        var race = compete(() -> duplicates.associate(reviewer, 0, late.reportId(), move(late, parent, 7)),
                () -> work.change(executor, action(7, job.id(), IncidentStatus.RESOLVED)));
        assertThat(race).containsExactlyInAnyOrder(200, 409);
        if (race.getFirst() == 200) {
            work.change(executor, action(8, job.id(), IncidentStatus.RESOLVED));
            processing.review(reviewer, 0, late.reportId(), review("VALIDATE", null, 1));
        }
        long previous = operational.get(manager.actor(), 0, parent).version();
        var reviewRace = compete(() -> work.change(manager, action(previous, null, IncidentStatus.CLOSED)),
                () -> processing.review(reviewer, 0, pending.reportId(),
                        review("REQUEST_INFORMATION", "Lugar preciso", 1)));
        assertThat(reviewRace).containsExactly(409, 200);
        var replyRace = compete(() -> work.change(manager, action(previous + 1, null, IncidentStatus.CLOSED)),
                () -> processing.respond(owner.user().id(), 0, pending.reportId(),
                        new InformationResponseRequest("Calle central", 2L)));
        assertThat(replyRace).containsExactly(409, 200);
        processing.review(reviewer, 0, pending.reportId(), review("VALIDATE", null, 3));
        var extra = create(owner);
        long closing = operational.get(manager.actor(), 0, parent).version();
        assertThat(compete(() -> work.change(manager, action(closing, null, IncidentStatus.CLOSED)),
                () -> duplicates.associate(reviewer, 0, extra.reportId(), move(extra, parent, closing))))
                        .containsExactly(200, 409);
        assertThat(operational.get(manager.actor(), 0, parent).status()).isEqualTo(IncidentStatus.CLOSED);
        assertThat(reports.get(reviewer, 0, extra.reportId()).incidentId()).isEqualTo(extra.incidentId());
    }

    /** El interés propio y la competencia de departamento se evalúan de nuevo con cada escritura. */
    @Test
    void workContextualSupervisionAndHistoricalChildren() throws Exception {
        var admin = account("ADMIN");
        var coord = account(null);
        var other = account(null);
        var tech = account(null);
        UUID unit = department(), parent = route(current(), unit);
        coordinate(coord, unit);
        coordinate(other, department());
        technician(tech, unit);
        technician(owner, unit);
        var manager = as(coord, parent);
        assertStatus(() -> work.assign(as(other, parent), direct(tech, 3, null)), 404);
        var job = work.assign(manager, direct(tech, 3, null));
        var own = create(coord);
        duplicates.associate(operator.user().id(), 0, own.reportId(), move(own, parent, 4));
        jdbc.update("insert into user_roles values (?, 'ADMIN')", manager.actor());
        assertStatus(() -> work.withdraw(manager, job.id(), action(5, null, null)), 403);
        var replacement = work.assign(as(admin, parent), direct(owner, 5, job.id()));
        String url = "/api/v1/incidents/" + parent + "/assignments";
        mvc.perform(get(url + "/" + job.id()).header("Authorization", bearer(owner))).andExpect(status().isNotFound());
        mvc.perform(get(url + "/" + job.id()).header("Authorization", bearer(coord))).andExpect(status().isOk());
        var firstPage = mvc.perform(get(url).param("pageSize", "1").header("Authorization", bearer(admin)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data[0].id").value(replacement.id().toString()))
                .andReturn().getResponse();
        String cursor = json.readTree(firstPage.getContentAsByteArray()).get("pagination").get("nextCursor").asString();
        mvc.perform(get(url).param("pageSize", "1").param("cursor", cursor).header("Authorization", bearer(admin)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pagination.nextCursor").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.data[0].id").value(job.id().toString()));
        mvc.perform(get(url).param("pageSize", "1").param("cursor", cursor).header("Authorization", bearer(tech)))
                .andExpect(status().isNotFound());
        mvc.perform(get(url).header("Authorization", bearer(tech))).andExpect(status().isNotFound());
        mvc.perform(get(url).param("extra", "1").header("Authorization", bearer(admin)))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/incidents/assigned-to-me").header("Authorization", bearer(admin)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.pagination.totalItems").value(0));
        String body = "{\"expectedIncidentVersion\":6,\"reason\":\"Retirada de prueba\"}";
        send(admin, url + "/" + replacement.id() + "/termination", body, 200);
        assertThat(operational.get(manager.actor(), 0, parent).currentAssignment()).isNull();
    }

    @Autowired
    CommentService comments;
    @Autowired
    WorkEvidenceService evidence;
    @Autowired
    AttachmentService citizenPhotos;
    @MockitoBean
    ObjectStorageService storage;

    /** Almacén aislado que comprueba la ausencia de transacciones durante I/O. */
    private ConcurrentHashMap<String, byte[]> bucket() {
        var objects = new ConcurrentHashMap<String, byte[]>();
        doAnswer(call -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            objects.put(call.getArgument(0), call.getArgument(1));
            return null;
        }).when(storage).upload(anyString(), any(), anyString());
        when(storage.download(anyString())).thenAnswer(call -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            return objects.get(call.<String>getArgument(0));
        });
        doAnswer(call -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            objects.remove(call.<String>getArgument(0));
            return null;
        }).when(storage).delete(anyString());
        return objects;
    }

    /** Imagen de entrada pequeña y válida generada sin servicios externos. */
    private MockMultipartFile photo() throws Exception {
        var output = new java.io.ByteArrayOutputStream();
        javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(3, 3, java.awt.image.BufferedImage.TYPE_INT_RGB),
                "png", output);
        return new MockMultipartFile("file", "../zona.png", "image/png", output.toByteArray());
    }

    /** La misma asignación autoriza el mapa, el reporte validado y sus fotos, sin ampliar escrituras. */
    @Test
    void stageThreeTechnicalScopeAcrossResources() throws Exception {
        bucket();
        var tech = account(null);
        var admin = account("ADMIN");
        var stranger = account(null);
        UUID unit = department();
        technician(tech, unit);
        var source = reports.create(owner.user().id(), 0, new CreateReportRequest("Aviso de acceso",
                "Pavimento municipal hundido", new CoordinatesDTO(36.7213, -4.4212, null), null));
        var uploaded = citizenPhotos.attachPhoto(owner.user().id(), 0, source.reportId(), photo(),
                "Antes de la reparación");
        UUID parent = route(source, unit);
        var job = work.assign(as(admin, parent), direct(tech, 3, null));
        var late = create(stranger);
        duplicates.associate(operator.user().id(), 0, late.reportId(), move(late, parent, 4));
        String report = "/api/v1/reports/" + source.reportId();
        String photos = report + "/attachments/" + uploaded.id();
        mvc.perform(get(report).header("Authorization", bearer(tech))).andExpect(status().isOk())
                .andExpect(jsonPath("$.reporter").doesNotExist());
        mvc.perform(get(photos).header("Authorization", bearer(tech))).andExpect(status().isOk())
                .andExpect(jsonPath("$.uploadedBy").doesNotExist())
                .andExpect(jsonPath("$.originalFilename").value("evidencia.png"));
        mvc.perform(get(report + "/attachments").header("Authorization", bearer(tech)))
                .andExpect(jsonPath("$[0].originalFilename").value("evidencia.png"));
        String disposition = mvc.perform(get(photos + "/content").header("Authorization", bearer(tech)))
                .andExpect(status().isOk()).andReturn().getResponse().getHeader("Content-Disposition");
        assertThat(disposition).contains("evidencia.png").doesNotContain("zona.png");
        mvc.perform(get("/api/v1/incidents/" + parent + "/reports").header("Authorization", bearer(tech)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.pagination.totalItems").value(1));
        assertStatus(() -> reports.get(tech.user().id(), 0, late.reportId()), 404);
        mvc.perform(delete(photos).header("Authorization", bearer(tech))).andExpect(status().isForbidden());
        var box = new MapQuery(36.719, -4.424, 36.724, -4.419, 18, null, null);
        var exact = onlyMarker(tech, box);
        assertThat(exact.coordinatePrecision()).isEqualTo("EXACT");
        assertThat(exact.canAccessPrivateDetail()).isTrue();
        assertThat(onlyMarker(owner, box).canAccessPrivateDetail()).isFalse();
        assertThat(maps.find(tech.user().id(), 0, new MapQuery(36.719, -4.424, 36.724, -4.419, 13, null, null))
                .totalIncidents()).isOne();
        when(storage.download(anyString())).thenAnswer(call -> {
            work.withdraw(as(admin, parent), job.id(), action(5, null, null));
            return new byte[(int) uploaded.sizeBytes()];
        });
        mvc.perform(get(photos + "/content").header("Authorization", bearer(tech))).andExpect(status().isNotFound());
        assertThat(onlyMarker(tech, box)).isEqualTo(onlyMarker(stranger, box));
        assertThat(onlyMarker(tech, box).coordinatePrecision()).isEqualTo("APPROXIMATE");
        assertStatus(() -> reports.get(tech.user().id(), 0, source.reportId()), 404);
        assertThat(reports.get(stranger.user().id(), 0, late.reportId()).reporter()).isNotNull();
    }

    /** Comunicaciones institucionales desde la asociación, autoría reservada y origen archivado. */
    @Test
    void stageThreeCommentsAndArchive() throws Exception {
        var admin = account("ADMIN");
        var tech = account(null);
        UUID unit = department(), parent = current().incidentId();
        technician(tech, unit);
        var manager = as(admin, parent);
        comments.post(manager, new Draft("Nota inicial", Visibility.INTERNAL));
        assertStatus(() -> comments.post(manager, new Draft("Aviso previo", Visibility.PUBLIC)), 409);
        mvc.perform(get(path("comments")).header("Authorization", bearer(owner))).andExpect(status().isForbidden());
        assertThat(operational.get(manager.actor(), 0, parent).version()).isZero();
        route(current(), unit);
        var first = comments.post(manager, new Draft("  Inicio previsto  ", Visibility.PUBLIC));
        assertThat(jdbc.queryForList(
                "select payload from audit_outbox where payload::jsonb->>'action'='COMMENT_CREATED'", String.class))
                        .hasSize(2)
                        .allSatisfy(payload -> assertThat(payload)
                                .contains(manager.actor().toString(), parent.toString(), "visibility")
                                .doesNotContain("Inicio previsto", "Nota inicial", "Aviso previo"));
        assertThatThrownBy(
                () -> jdbc.update("update incident_comments set visibility='INTERNAL' where id=?", first.id()))
                        .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("delete from incident_comments where id=?", first.id()))
                .isInstanceOf(DataIntegrityViolationException.class);
        var job = work.assign(manager, direct(tech, 3, null));
        var late = create(owner);
        var source = late.incidentId();
        comments.post(as(admin, source), new Draft("Contexto de origen", Visibility.INTERNAL));
        duplicates.associate(manager.actor(), 0, late.reportId(), move(late, parent, 4));
        processing.review(manager.actor(), 0, late.reportId(), review("VALIDATE", null, 1));
        assertThat(jdbc.queryForObject("select merged_into_id from incidents where id=?", UUID.class, source))
                .isEqualTo(parent);
        assertStatus(() -> comments.list(as(admin, source), null, 20), 404);
        String url = "/api/v1/incidents/" + parent + "/comments";
        var comment = send(tech, url, "{\"body\":\"Sin acceso al tramo\",\"visibility\":\"INTERNAL\"}", 201);
        mvc.perform(get(url + "/" + comment).header("Authorization", bearer(tech))).andExpect(status().isOk())
                .andExpect(jsonPath("$.authorId").value(tech.user().id().toString()));
        send(tech, url, "{\"body\":\"Aviso externo\",\"visibility\":\"PUBLIC\"}", 403);
        send(admin, url, "{\"body\":\"Texto\",\"visibility\":\"INTERNAL\",\"authorId\":null}", 400);
        comments.post(manager, new Draft("🚦".repeat(4000), Visibility.INTERNAL));
        for (String invalid : List.of("🚦".repeat(4001), "  ", "a\u0000b", "a\u0007b"))
            assertStatus(() -> comments.post(manager, new Draft(invalid, Visibility.PUBLIC)), 422);
        for (String invalid : List.of(" ", "\u2003", "m".repeat(4001))) {
            assertThatThrownBy(() -> jdbc.update("""
                    insert into incident_comments(incident_id,author_id,visibility,body,created_at)
                    values(?,?,'PUBLIC',?,now())
                    """, parent, manager.actor(), invalid)).isInstanceOf(DataIntegrityViolationException.class);
        }
        var second = comments.post(manager, new Draft("Intervención en curso", Visibility.PUBLIC));
        var notices = comments.notices(owner.user().id(), 0, late.reportId(), null, 1);
        assertThat(notices.pagination().nextCursor()).isNull();
        assertThat(notices.data().getFirst().id()).isEqualTo(second.id());
        assertThat(comments.notices(owner.user().id(), 0, id, null, 1).data().getFirst().id()).isEqualTo(first.id());
        var visible = mvc.perform(get(path("comments")).header("Authorization", bearer(owner)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(visible).doesNotContain("authorId", admin.user().id().toString(), "Sin acceso al tramo");
        assertThat(operational.get(manager.actor(), 0, parent).version()).isEqualTo(6);
        jdbc.update("insert into user_roles values (?, 'OPERATOR')", owner.user().id());
        assertStatus(() -> comments.post(as(owner, parent), new Draft("Interés propio", Visibility.PUBLIC)), 403);
        assertThat(compete(() -> comments.post(as(tech, parent), new Draft("Cambio de turno", Visibility.INTERNAL)),
                () -> work.withdraw(manager, job.id(), action(6, null, null))).getLast()).isEqualTo(200);
        assertStatus(() -> comments.list(as(tech, parent), null, 20), 404);
    }

    /** Una incorporación tardía solo ve comunicaciones publicadas después, incluso si retrocede el reloj. */
    @Test
    void lateAssociationAfterClockRollbackExcludesEarlierNotices() {
        var admin = account("ADMIN");
        UUID parent = route(current(), department());
        var manager = as(admin, parent);
        var late = create(owner);
        Instant initial = clock.instant();
        fixClock(initial.plusSeconds(60));
        var previous = comments.post(manager, new Draft("Aviso para los titulares iniciales", Visibility.PUBLIC));
        fixClock(initial);
        var associated = duplicates.associate(manager.actor(), 0, late.reportId(), move(late, parent, 3));
        assertThat(associated.associatedAt()).isAfter(previous.createdAt());
        processing.review(manager.actor(), 0, late.reportId(), review("VALIDATE", null, 1));
        var next = comments.post(manager, new Draft("Aviso después de la incorporación", Visibility.PUBLIC));
        assertThat(comments.notices(owner.user().id(), 0, late.reportId(), null, 20).data())
                .extracting(notice -> notice.id()).containsExactly(next.id());
    }

    @Autowired
    private es.grupo18.urbanpulse.organization.service.DepartmentMembershipService departmentMemberships;

    /** La asignación individual y el fin del episodio encierran todos sus hechos incluso al atrasar el reloj. */
    @Test
    void directWorkUsesDepartmentEpisodeTime() {
        var admin = account("ADMIN");
        var tech = account(null);
        UUID unit = department(), parent = route(current(), unit);
        var org = new Scope(admin.user().id(), 0, unit);
        var baseline = current().updatedAt();
        var joined = baseline.plusSeconds(120);
        fixClock(joined);
        var role = es.grupo18.urbanpulse.identity.model.RoleCode.TECHNICIAN;
        var episode = departmentMemberships.assign(null, tech.user().id(), unit, role).getId();
        fixClock(baseline);
        var job = work.assign(as(admin, parent), direct(tech, 3, null));
        assertThat(job.assignedAt()).isAfter(joined);
        assertThat(work.accept(as(tech, parent), job.id(), action(4, null, null)).acceptedAt())
                .isAfter(job.assignedAt());
        fixClock(joined.plusSeconds(120));
        var ended = work.withdraw(as(admin, parent), job.id(), action(5, null, null));
        fixClock(baseline);
        var revoked = memberships.end(org, episode);
        assertThat(revoked.leftAt()).isAfter(ended.endedAt());
        var rejoined = departmentMemberships.assign(null, tech.user().id(), unit, role);
        assertThat(rejoined.getId()).isNotEqualTo(episode);
        assertThat(rejoined.getJoinedAt()).isAfter(revoked.leftAt());
        assertThat(jdbc.queryForObject("select department_membership_id from assignments where id=?", UUID.class,
                job.id())).isEqualTo(episode);
    }

    /** Un equipo conserva su aceptación cuando cambia la composición y el reloj retrocede. */
    @Test
    void collectiveWorkUsesCurrentMembershipTime() throws Exception {
        bucket();
        var admin = account("ADMIN");
        var first = account(null);
        var next = account(null);
        UUID unit = department(), parent = route(current(), unit);
        var org = new Scope(admin.user().id(), 0, unit);
        UUID firstEpisode = technician(first, unit), nextEpisode = technician(next, unit);
        var baseline = current().updatedAt();
        fixClock(baseline.plusSeconds(60));
        UUID team = memberships.create(org, new CreateDepartmentRequest("Brigada", "BG", null, true)).id();
        var original = memberships.join(org, team, firstEpisode);
        fixClock(baseline);
        var job = work.assign(as(admin, parent), new WorkRequest(3, null, null, team, null, "Turno municipal"));
        assertThat(job.assignedAt()).isAfter(original.joinedAt());
        fixClock(baseline.plusSeconds(120));
        var accepted = work.accept(as(first, parent), job.id(), action(4, null, null));
        fixClock(baseline.plusSeconds(180));
        var successor = memberships.join(org, team, nextEpisode);
        fixClock(baseline);
        var left = memberships.leave(org, team, original.id());
        assertThat(left.leftAt()).isAfter(accepted.acceptedAt());
        var actor = as(next, parent);
        var notice = comments.post(actor, new Draft("Inspección en curso", Visibility.INTERNAL));
        assertThat(notice.createdAt()).isAfter(successor.joinedAt());
        var photo = evidence.upload(actor, job.id(), photo(), null);
        assertThat(photo.createdAt()).isAfter(notice.createdAt());
        var started = work.change(actor, action(5, job.id(), IncidentStatus.IN_PROGRESS));
        assertThat(started.changedAt()).isAfter(photo.createdAt());
        var resolved = work.change(actor, action(6, job.id(), IncidentStatus.RESOLVED));
        assertThat(memberships.end(org, nextEpisode).leftAt()).isAfter(resolved.changedAt());
        assertThat(jdbc.queryForObject("select accepted_by from assignments where id=?", UUID.class, job.id()))
                .isEqualTo(first.user().id());
        var patch = new EditTeamRequest(0L, null, null, null, false);
        assertThat(memberships.edit(org, team, patch).updatedAt()).isAfter(resolved.changedAt());
        memberships.edit(org, team, new EditTeamRequest(1L, "Nueva brigada", "NUE", null, null));
        memberships.edit(org, team, new EditTeamRequest(2L, "Nueva brigada", "NUE", null, null));
        assertThat(jdbc.queryForList("""
                select payload from audit_outbox where payload::jsonb->>'resourceId'=?
                  and payload::jsonb->>'action'='TEAM_UPDATED' and payload::jsonb->'details'->>'codeChanged'='true'
                """, String.class, team.toString())).singleElement()
                .satisfies(body -> assertThat(body).contains("nameChanged").doesNotContain("Nueva brigada", "NUE"));

    }

    /** La prioridad y las derivaciones posteriores al comentario respetan el historial público del reporte. */
    @Test
    void noticesPrecedePriorityReferralAndTransfer() {
        var admin = account("ADMIN");
        UUID parent = current().incidentId(), unit = department();
        var manager = as(admin, parent);
        processing.review(manager.actor(), 0, id, validate(0));
        var baseline = current().updatedAt();
        fixClock(baseline.plusSeconds(90));
        var first = comments.post(manager, new Draft("Aviso de inspección", Visibility.PUBLIC));
        fixClock(baseline);
        var priority = processing.prioritize(manager.actor(), 0, parent, priority(1));
        assertThat(priority.decidedAt()).isAfter(first.createdAt());
        fixClock(baseline.plusSeconds(180));
        var second = comments.post(manager, new Draft("Derivación prevista", Visibility.PUBLIC));
        fixClock(baseline);
        var routed = processing.refer(manager.actor(), 0, parent, referral(unit, 2));
        assertThat(routed.updatedAt()).isAfter(second.createdAt());
        assertThat(processing.refer(manager.actor(), 0, parent, referral(unit, 3)).updatedAt())
                .isEqualTo(routed.updatedAt());
        fixClock(baseline.plusSeconds(240));
        var third = comments.post(manager, new Draft("Cambio de unidad", Visibility.PUBLIC));
        fixClock(baseline);
        assertThat(processing.refer(manager.actor(), 0, parent, referral(department(), 3)).updatedAt())
                .isAfter(third.createdAt());
        assertThat(count("department_referrals")).isEqualTo(2);
        assertThat(count("incident_status_changes")).isOne();
    }

    /** La retirada urgente espera una reasociación que ya ha modificado el padre y conserva su nueva fecha. */
    @Test
    void queuedWithdrawalFollowsCommittedReassociation() throws Exception {
        var admin = account("ADMIN");
        var tech = account(null);
        UUID unit = department(), parent = route(current(), unit);
        technician(tech, unit);
        var job = work.assign(as(admin, parent), direct(tech, 3, null));
        var late = create(owner);
        var baseline = job.assignedAt();
        var tx = new TransactionTemplate(transactions);
        try (var pool = Executors.newSingleThreadExecutor()) {
            var queued = tx.execute(outer -> {
                fixClock(baseline.plusSeconds(180));
                var moved = duplicates.associate(operator.user().id(), 0, late.reportId(), move(late, parent, 4));
                fixClock(baseline);
                var result = pool.submit(() -> users.updateUser(admin.user().id(), 0, tech.user().id(),
                        new AdminUpdateUserRequest(false)));
                awaitBlocked(jdbc, pid(jdbc), result);
                assertThat(moved.associatedAt()).isAfter(baseline);
                return result;
            });
            queued.get(10, TimeUnit.SECONDS);
        }
        Instant movedAt = reports.get(owner.user().id(), 0, late.reportId()).associatedAt();
        Instant ended = jdbc
                .queryForObject("select ended_at from assignments where id=?", java.sql.Timestamp.class, job.id())
                .toInstant();
        assertThat(ended).isAfter(movedAt);
        assertThat(jdbc
                .queryForObject("select updated_at from users where id=?", java.sql.Timestamp.class, tech.user().id())
                .toInstant()).isEqualTo(ended);
    }

    /** La baja que espera una aceptación relee el hecho confirmado bajo el bloqueo de topología. */
    @Test
    void queuedTeamLeaveFollowsAcceptance() throws Exception {
        var admin = account("ADMIN");
        var tech = account(null);
        var relief = account(null);
        UUID unit = department(), parent = route(current(), unit);
        var org = new Scope(admin.user().id(), 0, unit);
        UUID team = memberships.create(org, new CreateDepartmentRequest("Guardia", "BG", null, true)).id();
        var member = memberships.join(org, team, technician(tech, unit));
        memberships.join(org, team, technician(relief, unit));
        var job = work.assign(as(admin, parent), new WorkRequest(3, null, null, team, null, "Turno municipal"));
        var baseline = job.assignedAt();
        try (var pool = Executors.newSingleThreadExecutor()) {
            var queued = new TransactionTemplate(transactions).execute(tx -> {
                fixClock(baseline.plusSeconds(120));
                work.accept(as(tech, parent), job.id(), action(4, null, null));
                fixClock(baseline);
                var result = pool.submit(() -> memberships.leave(org, team, member.id()));
                awaitBlocked(jdbc, pid(jdbc), result);
                return result;
            });
            var left = queued.get(10, TimeUnit.SECONDS);
            var active = operational.get(relief.user().id(), 0, parent).currentAssignment();
            assertThat(active.id()).isEqualTo(job.id());
            assertThat(left.leftAt()).isAfter(active.acceptedAt());
        }
    }

    /** Las retiradas ordinarias y urgentes respetan las evidencias aun con el reloj atrasado. */
    @Test
    void withdrawalAfterClockRollbackFollowsLastPhoto() throws Exception {
        bucket();
        var admin = account("ADMIN");
        var tech = account(null);
        UUID unit = department(), parent = route(current(), unit);
        technician(tech, unit);
        var manager = as(admin, parent);
        var executor = as(tech, parent);
        Instant initial = clock.instant();
        var first = work.assign(manager, direct(tech, 3, null));
        work.accept(executor, first.id(), action(4, null, null));
        fixClock(initial.plusSeconds(60));
        var uploaded = evidence.upload(executor, first.id(), photo(), null);
        fixClock(initial);
        var withdrawn = work.withdraw(manager, first.id(), action(5, null, null));
        assertThat(withdrawn.endedAt()).isAfter(uploaded.createdAt());

        var second = work.assign(manager, direct(tech, 6, null));
        work.accept(executor, second.id(), action(7, null, null));
        var last = evidence.upload(executor, second.id(), photo(), null);
        fixClock(initial.plusSeconds(120));
        evidence.delete(executor, second.id(), last.id());
        fixClock(initial);
        users.updateUser(manager.actor(), 0, tech.user().id(), new AdminUpdateUserRequest(false));
        Instant ended = jdbc
                .queryForObject("select ended_at from assignments where id=?", java.sql.Timestamp.class, second.id())
                .toInstant();
        assertThat(ended).isAfter(initial.plusSeconds(120).truncatedTo(java.time.temporal.ChronoUnit.MICROS));
        users.updateUser(manager.actor(), 0, tech.user().id(), new AdminUpdateUserRequest(true));
        assertThat(jdbc
                .queryForObject("select updated_at from users where id=?", java.sql.Timestamp.class, tech.user().id())
                .toInstant()).isAfter(ended);
    }

    /** La proyección pública distingue retiradas y reaperturas, incluso con dos resoluciones. */
    @Test
    void stageThreePublicTracking() {
        var admin = account("ADMIN");
        var tech = account(null);
        UUID unit = department(), parent = route(current(), unit);
        technician(tech, unit);
        var manager = as(admin, parent);
        var actor = as(tech, parent);
        var job = work.assign(manager, direct(tech, 3, null));
        work.accept(actor, job.id(), action(4, null, null));
        work.withdraw(manager, job.id(), action(5, null, null));
        for (int version : List.of(6, 11)) {
            var next = work.assign(manager, direct(tech, version, null));
            work.accept(actor, next.id(), action(version + 1, null, null));
            work.change(actor, action(version + 2, next.id(), IncidentStatus.IN_PROGRESS));
            work.change(actor, action(version + 3, next.id(), IncidentStatus.RESOLVED));
            work.change(manager, action(version + 4, null,
                    version == 6 ? IncidentStatus.ASSIGNED_TO_DEPARTMENT : IncidentStatus.CLOSED));
        }
        var publicActions = jdbc.queryForList("""
                select case when payload::jsonb->'details'->>'fromStatus'='RESOLVED'
                            and payload::jsonb->'details'->>'toStatus'='ASSIGNED_TO_DEPARTMENT' then 'REOPENED'
                            else payload::jsonb->'details'->>'toStatus' end
                from audit_outbox where payload::jsonb->>'incidentId'=?
                    and payload::jsonb->>'action'='INCIDENT_STATUS_CHANGED'
                    and payload::jsonb->'details'->>'fromStatus'<>'PENDING' order by occurred_at,id
                """, String.class, parent.toString());
        assertThat(publicActions).containsExactly("WORK_ASSIGNED", "ASSIGNED_TO_DEPARTMENT", "WORK_ASSIGNED",
                "IN_PROGRESS", "RESOLVED", "REOPENED", "WORK_ASSIGNED", "IN_PROGRESS", "RESOLVED", "CLOSED");
        assertThat(jdbc.queryForList("select payload from audit_outbox where payload::jsonb->>'incidentId'=?",
                String.class, parent.toString()))
                        .allSatisfy(payload -> assertThat(payload).doesNotContain("resolutionNotes", "endReason"));
        assertThat(current().closedAt()).isAfter(current().resolvedAt());
        assertStatus(() -> comments.post(manager, new Draft("Después del cierre", Visibility.INTERNAL)), 409);
    }

    /** Rutas privadas de evidencia, cinco plazas y lectura histórica limitada al trabajo. */
    @Test
    void stageThreeWorkPhotosRolesAndLifecycle() throws Exception {
        var objects = bucket();
        var admin = account("ADMIN");
        var tech = account(null);
        var other = account(null);
        UUID unit = department(), parent = route(current(), unit);
        var org = new Scope(admin.user().id(), 0, unit);
        UUID team = memberships.create(org, new CreateDepartmentRequest("Equipo Sur", "SUR", null, null)).id();
        var member = memberships.join(org, team, technician(tech, unit));
        memberships.join(org, team, technician(other, unit));
        var manager = as(admin, parent);
        var one = as(tech, parent);
        var two = as(other, parent);
        var job = work.assign(manager, new WorkRequest(3, null, null, team, null, "Turno de obra"));
        var image = photo();
        String path = "/api/v1/incidents/" + parent + "/assignments/" + job.id() + "/attachments";
        assertStatus(() -> evidence.upload(one, job.id(), image, null), 409);
        assertStatus(() -> evidence.upload(manager, job.id(), image, null), 403);
        work.accept(one, job.id(), action(4, null, null));
        var response = mvc
                .perform(multipart(path).file(image).param("description", "Bordillo reparado").header("Authorization",
                        bearer(other)))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.storageKey").doesNotExist())
                .andExpect(jsonPath("$.fileName").value("zona.png"))
                .andExpect(jsonPath("$.uploadedBy").value(two.actor().toString())).andReturn().getResponse();
        String location = response.getHeader("Location");
        UUID key = UUID.fromString(location.substring(location.lastIndexOf('/') + 1));
        mvc.perform(get(location + "/content").header("Authorization", bearer(tech))).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"));
        assertStatus(() -> evidence.delete(one, job.id(), key), 403);
        assertStatus(() -> evidence.delete(as(operator, parent), job.id(), key), 403);
        assertStatus(() -> evidence.detail(one, UUID.randomUUID(), key), 404);
        mvc.perform(get(location).header("Authorization", bearer(owner))).andExpect(status().isNotFound());
        var spoofed = new MockMultipartFile("file", "image.jpg", "image/jpeg", image.getBytes());
        assertStatus(() -> evidence.upload(two, job.id(), spoofed, null), 422);
        for (int i = 1; i < 4; i++)
            evidence.upload(one, job.id(), image, null);
        var gate = new CyclicBarrier(2);
        doAnswer(call -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            objects.put(call.getArgument(0), call.getArgument(1));
            gate.await(10, TimeUnit.SECONDS);
            return null;
        }).when(storage).upload(anyString(), any(), anyString());
        assertThat(compete(() -> evidence.upload(one, job.id(), image, null),
                () -> evidence.upload(two, job.id(), image, null))).containsExactlyInAnyOrder(200, 409);
        assertThat(objects).hasSize(5);
        assertThat(evidence.list(manager, job.id())).hasSize(5);
        var invalid = Mockito.mock(org.springframework.web.multipart.MultipartFile.class);
        assertStatus(() -> evidence.upload(one, job.id(), invalid, null), 409);
        Mockito.verifyNoInteractions(invalid);
        mvc.perform(delete(location).header("Authorization", bearer(other))).andExpect(status().isNoContent());
        mvc.perform(delete(location).header("Authorization", bearer(other))).andExpect(status().isNotFound());
        assertThat(objects).hasSize(5);
        assertThat(jdbc.queryForList("""
                select payload from audit_outbox where payload::jsonb->>'resourceId'=? order by occurred_at,id
                """, String.class, key.toString())).hasSize(2)
                .allSatisfy(payload -> assertThat(payload).contains(job.id().toString(), two.actor().toString())
                        .doesNotContain("Bordillo reparado", "zona.png", "storageKey"))
                .satisfiesExactly(created -> assertThat(created).contains("TECHNICAL_EVIDENCE_CREATED"),
                        deleted -> assertThat(deleted).contains("TECHNICAL_EVIDENCE_DELETED"));
        memberships.leave(org, team, member.id());
        assertStatus(() -> evidence.list(one, job.id()), 404);
        var preserved = evidence.list(two, job.id()).getFirst();
        assertThat(operational.get(manager.actor(), 0, parent).version()).isEqualTo(5);
        var next = work.assign(manager, direct(other, 5, job.id()));
        assertStatus(() -> evidence.content(two, job.id(), preserved.id()), 404);
        assertThat(evidence.list(two, next.id())).isEmpty();
        assertThat(evidence.content(manager, job.id(), preserved.id()).data()).isNotEmpty();
        assertStatus(() -> evidence.delete(manager, job.id(), preserved.id()), 409);
    }

    /** Una autorización previa al PUT caduca durante retirada o revocación. */
    @Test
    void stageThreeRevocationDuringPutAndGet() throws Exception {
        var objects = bucket();
        var admin = account("ADMIN");
        var tech = account(null);
        var substitute = account(null);
        UUID unit = department(), parent = route(current(), unit);
        technician(tech, unit);
        technician(substitute, unit);
        var manager = as(admin, parent);
        var actor = as(tech, parent);
        var job = work.assign(manager, direct(tech, 3, null));
        work.accept(actor, job.id(), action(4, null, null));
        var image = photo();
        var first = evidence.upload(actor, job.id(), image, null);
        when(storage.download(anyString())).thenAnswer(call -> {
            work.assign(manager, direct(substitute, 5, job.id()));
            return objects.get(call.<String>getArgument(0));
        });
        assertStatus(() -> evidence.content(actor, job.id(), first.id()), 404);
        var next = operational.get(manager.actor(), 0, parent).currentAssignment().id();
        var second = as(substitute, parent);
        work.accept(second, next, action(6, null, null));
        doAnswer(call -> {
            objects.put(call.getArgument(0), call.getArgument(1));
            users.updateUser(manager.actor(), 0, second.actor(), new AdminUpdateUserRequest(false));
            return null;
        }).when(storage).upload(anyString(), any(), anyString());
        assertStatus(() -> evidence.upload(second, next, image, null), 401);
        assertThat(objects).hasSize(1);
        assertThat(evidence.list(manager, next)).isEmpty();
        assertThat(evidence.list(manager, job.id())).containsExactly(first);
    }

    /** El gestor altera la comunicación del desenlace, sin simular la escritura ni la lectura de las referencias. */
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(PhotoCommitFailures.Failure.class)
    void bothUploadsKeepObjectsAfterAmbiguousOrConfirmedCommit(PhotoCommitFailures.Failure failure) throws Exception {
        var objects = bucket();
        var admin = account("ADMIN");
        var tech = account(null);
        UUID unit = department(), parent = route(current(), unit);
        technician(tech, unit);
        var scope = as(tech, parent);
        var job = work.assign(as(admin, parent), direct(tech, 3, null));
        work.accept(scope, job.id(), action(4, null, null));
        var report = create(owner).reportId();
        var image = photo();
        for (Runnable upload : List.<Runnable>of(
                () -> citizenPhotos.attachPhoto(owner.user().id(), 0, report, image, null),
                () -> evidence.upload(scope, job.id(), image, null))) {
            var manager = (PhotoCommitFailures) transactions;
            manager.failNextWrite(failure);
            try {
                assertThatThrownBy(upload::run).isInstanceOfSatisfying(ApiException.class, error -> {
                    assertThat(error.status().value()).isEqualTo(503);
                    assertThat(error.getCause()).hasMessage(failure.name());
                    if (failure == PhotoCommitFailures.Failure.DIAGNOSTIC_UNAVAILABLE)
                        assertThat(error.getCause().getSuppressed()).singleElement()
                                .satisfies(e -> assertThat(e).hasMessage("diagnostic"));
                });
                assertThat(manager.diagnosticStarted()).isEqualTo(failure != PhotoCommitFailures.Failure.AFTER_COMMIT);
            } finally {
                manager.resetFailure();
            }
        }
        assertThat(objects).hasSize(2);
        org.mockito.Mockito.verify(storage, org.mockito.Mockito.never()).delete(anyString());
        var citizen = citizenPhotos.getAttachments(owner.user().id(), 0, report);
        var technical = evidence.list(scope, job.id());
        int expected = failure == PhotoCommitFailures.Failure.NO_REFERENCE ? 0 : 1;
        assertThat(jdbc.queryForObject("""
                select count(*) from audit_outbox where payload::jsonb->>'action'
                    in ('ATTACHMENT_CREATED','TECHNICAL_EVIDENCE_CREATED')
                """, Integer.class)).isEqualTo(2 * expected);
        assertThat(citizen).hasSize(expected);
        assertThat(technical).hasSize(expected);
        if (expected > 0) {
            assertThat(citizenPhotos.getAttachmentContent(owner.user().id(), 0, report, citizen.getFirst().id()).data())
                    .isNotEmpty();
            assertThat(evidence.content(scope, job.id(), technical.getFirst().id()).data()).isNotEmpty();
        }
    }

    /** Un fallo en almacenamiento o en la inserción mantiene el trabajo y la versión. */
    @Test
    void stageThreeStorageAndSqlFailures() throws Exception {
        var objects = bucket();
        var admin = account("ADMIN");
        var tech = account(null);
        UUID unit = department(), parent = route(current(), unit);
        technician(tech, unit);
        var manager = as(admin, parent);
        var actor = as(tech, parent);
        var job = work.assign(manager, direct(tech, 3, null));
        work.accept(actor, job.id(), action(4, null, null));
        var image = photo();
        jdbc.execute("alter table work_evidence add constraint fail_photo check (false) not valid");
        try {
            assertThatThrownBy(() -> evidence.upload(actor, job.id(), image, null))
                    .isInstanceOf(DataIntegrityViolationException.class);
            assertThat(objects).isEmpty();
            doThrow(new IllegalStateException("synthetic cleanup")).when(storage).delete(anyString());
            assertThatThrownBy(() -> evidence.upload(actor, job.id(), image, null))
                    .isInstanceOf(DataIntegrityViolationException.class).hasStackTraceContaining("fail_photo")
                    .satisfies(e -> assertThat(e.getSuppressed()).singleElement()
                            .satisfies(secondary -> assertThat(secondary).hasMessage("synthetic cleanup")));
        } finally {
            jdbc.execute("alter table work_evidence drop constraint fail_photo");
        }
        doThrow(new IllegalStateException("synthetic transport")).when(storage).upload(anyString(), any(), anyString());
        assertStatus(() -> evidence.upload(actor, job.id(), image, null), 503);
        assertThat(evidence.list(manager, job.id())).isEmpty();
        work.change(actor, action(5, job.id(), IncidentStatus.IN_PROGRESS));
        work.change(actor, action(6, job.id(), IncidentStatus.RESOLVED));
    }

    /** Un PUT en vuelo pierde su autorización si termina el episodio, se resuelve o se reasigna el trabajo. */
    @Test
    void stageThreePutLosesTeamResolutionOrAssignment() throws Exception {
        var admin = account("ADMIN");
        var tech = account(null);
        var alternate = account(null);
        UUID unit = department();
        var org = new Scope(admin.user().id(), 0, unit);
        var team = memberships.create(org, new CreateDepartmentRequest("Centro", "CTR", null, null));
        var member = memberships.join(org, team.id(), technician(tech, unit));
        technician(alternate, unit);
        var altEpisode = jdbc.queryForObject(
                "select id from department_memberships where user_id=? and department_id=? and role_code='TECHNICIAN'",
                UUID.class, alternate.user().id(), unit);
        memberships.join(org, team.id(), altEpisode);
        var image = photo();
        for (int variant = 0; variant < 3; variant++) {
            var objects = bucket();
            UUID parent = route(create(owner), unit);
            var manager = as(admin, parent);
            var executor = as(variant == 0 ? tech : alternate, parent);
            var job = work.assign(manager, new WorkRequest(3, null, null, team.id(), null, "Turno urbano"));
            work.accept(executor, job.id(), action(4, null, null));
            work.change(executor, action(5, job.id(), IncidentStatus.IN_PROGRESS));
            var stored = new CountDownLatch(1);
            var release = new CountDownLatch(1);
            doAnswer(call -> {
                objects.put(call.getArgument(0), call.getArgument(1));
                stored.countDown();
                assertThat(release.await(15, TimeUnit.SECONDS)).isTrue();
                return null;
            }).when(storage).upload(anyString(), any(), anyString());
            try (var pool = Executors.newSingleThreadExecutor()) {
                var confirm = pool.submit(() -> {
                    try {
                        evidence.upload(executor, job.id(), image, null);
                        return 201;
                    } catch (ApiException ex) {
                        return ex.status().value();
                    }
                });
                try {
                    assertThat(stored.await(10, TimeUnit.SECONDS)).isTrue();
                    if (variant == 0)
                        memberships.end(org, member.departmentMembershipId());
                    if (variant == 1)
                        work.change(executor, action(6, job.id(), IncidentStatus.RESOLVED));
                    if (variant == 2)
                        work.assign(manager, direct(alternate, 6, job.id()));
                } finally {
                    release.countDown();
                }
                assertThat(confirm.get(15, TimeUnit.SECONDS)).isEqualTo(404);
            }
            assertThat(evidence.list(manager, job.id())).isEmpty();
            assertThat(objects).isEmpty();
        }
    }

    /** Una baja confirmada durante la descarga impide devolver los bytes; el objeto sigue almacenado. */
    @Test
    void stageThreeDeletedDuringDownloadAndSupervisorInterest() throws Exception {
        var objects = bucket();
        var admin = account("ADMIN");
        var tech = account(null);
        UUID unit = department(), parent = route(current(), unit);
        technician(tech, unit);
        var manager = as(admin, parent);
        var actor = as(tech, parent);
        var job = work.assign(manager, direct(tech, 3, null));
        work.accept(actor, job.id(), action(4, null, null));
        var photo = evidence.upload(actor, job.id(), photo(), null);
        coordinate(owner, unit);
        assertStatus(() -> evidence.delete(as(owner, parent), job.id(), photo.id()), 403);
        when(storage.download(anyString())).thenAnswer(call -> {
            evidence.delete(manager, job.id(), photo.id());
            return objects.get(call.<String>getArgument(0));
        });
        assertStatus(() -> evidence.content(actor, job.id(), photo.id()), 404);
        assertThat(objects).hasSize(1);
        assertThat(jdbc.queryForObject("select deleted_by from work_evidence where id=?", UUID.class, photo.id()))
                .isEqualTo(manager.actor());
        assertThat(operational.get(manager.actor(), 0, parent).version()).isEqualTo(5);
    }

    /** La validación tardía usa la fecha de asociación y el expediente de destino para todo el seguimiento. */
    @Test
    void stageThreeTrackingOfLateAndRejectedReports() {
        var admin = account("ADMIN");
        var tech = account(null);
        UUID unit = department(), parent = route(current(), unit);
        technician(tech, unit);
        var manager = as(admin, parent);
        var actor = as(tech, parent);
        var job = work.assign(manager, direct(tech, 3, null));
        work.accept(actor, job.id(), action(4, null, null));
        var pending = create(tech);
        duplicates.associate(manager.actor(), 0, pending.reportId(), move(pending, parent, 5));
        assertThat(reports.get(actor.actor(), 0, pending.reportId()).reporter()).isNotNull();
        assertThat(auditAccess.history(actor.actor(), 0, pending.reportId()).history().includeIncidentEvents())
                .isFalse();
        work.change(actor, action(6, job.id(), IncidentStatus.IN_PROGRESS));
        var rejected = create(owner);
        duplicates.associate(manager.actor(), 0, rejected.reportId(), move(rejected, parent, 7));
        processing.review(manager.actor(), 0, rejected.reportId(), review("REJECT", "Otra actuación", 1));
        work.change(actor, action(9, job.id(), IncidentStatus.RESOLVED));
        processing.review(manager.actor(), 0, pending.reportId(), review("VALIDATE", null, 1));
        var scope = auditAccess.history(actor.actor(), 0, pending.reportId()).history();
        assertThat(scope.includeIncidentEvents()).isTrue();
        assertThat(scope.associatedAt()).isAfter(job.assignedAt());
        assertThat(auditAccess.history(owner.user().id(), 0, rejected.reportId()).history().includeIncidentEvents())
                .isFalse();
        assertStatus(() -> reports.get(actor.actor(), 0, rejected.reportId()), 404);
    }

    /** El cierre y la colaboración se ordenan sobre el mismo padre, sin incrementar la versión por comentar. */
    @Test
    void stageThreeCommentsSerializeWithClosure() throws Exception {
        var admin = account("ADMIN");
        var tech = account(null);
        UUID unit = department(), parent = route(current(), unit);
        technician(tech, unit);
        var manager = as(admin, parent);
        var actor = as(tech, parent);
        var job = work.assign(manager, direct(tech, 3, null));
        work.accept(actor, job.id(), action(4, null, null));
        work.change(actor, action(5, job.id(), IncidentStatus.IN_PROGRESS));
        work.change(actor, action(6, job.id(), IncidentStatus.RESOLVED));
        var race = compete(() -> comments.post(as(operator, parent), new Draft("Parte definitivo", Visibility.PUBLIC)),
                () -> work.change(manager, action(7, null, IncidentStatus.CLOSED)));
        assertThat(race.getLast()).isEqualTo(200);
        assertThat(race.getFirst()).isIn(200, 409);
        assertThat(comments.notices(owner.user().id(), 0, id, null, 20).data().size())
                .isEqualTo(race.getFirst() == 200 ? 1 : 0);
        assertThat(operational.get(manager.actor(), 0, parent).version()).isEqualTo(8);
        assertStatus(() -> comments.post(manager, new Draft("Otro parte", Visibility.INTERNAL)), 409);
    }

    @Test
    void priorityWithinCoordinatorEpisodeEvenWhenClockMovesBackwards() {
        var admin = account("ADMIN");
        var coordinator = account(null);
        UUID authority = admin.user().id(), actor = coordinator.user().id();
        UUID unit = department(), other = department(), parent = route(current(), unit);
        var otherParent = route(create(owner), other);
        var base = clock.instant();
        var role = es.grupo18.urbanpulse.identity.model.RoleCode.DEPARTMENT_COORDINATOR;
        fixClock(base.plusSeconds(120));
        var episode = departmentMemberships.assign(authority, actor, unit, role);
        departmentMemberships.assign(authority, actor, other, role);
        fixClock(base);
        var low = new PriorityRequest(IncidentPriority.LOW, "Riesgo inferior", 3L);
        var first = processing.prioritize(actor, 0, parent, low);
        assertThat(first.decidedAt()).isAfter(episode.getJoinedAt());
        fixClock(base.plusSeconds(360));
        var unrelated = processing.prioritize(actor, 0, otherParent, low);
        fixClock(base);
        var revoked = memberships.end(new Scope(authority, 0, unit), episode.getId());
        assertThat(revoked.leftAt()).isAfter(first.decidedAt()).isBefore(unrelated.decidedAt());
        // Sin vínculo con la unidad se oculta incluso la existencia del expediente.
        assertStatus(() -> processing.prioritize(actor, 0, parent, priority(4)), 404);
        assertThat(jdbc.queryForObject("""
                select count(*) from audit_outbox where payload::jsonb->'details'->>'decisionId'=?
                and occurred_at=? and payload::jsonb->>'actorUserId'=?
                """, Integer.class, first.id().toString(), java.sql.Timestamp.from(first.decidedAt()),
                actor.toString())).isOne();
        assertThat(jdbc.queryForObject("""
                select count(*) from audit_outbox where payload::jsonb->>'action'='DEPARTMENT_MEMBERSHIP_ENDED'
                and payload::jsonb->>'resourceId'=? and occurred_at=?
                """, Integer.class, episode.getId().toString(), java.sql.Timestamp.from(revoked.leftAt()))).isOne();
        assertThat(processing.prioritize(authority, 0, parent, priority(4)).decidedBy().id()).isEqualTo(authority);
    }

    @Test
    void municipalOutboxCollisionIsInternalAndRollsBackTeamAndMembership() throws Exception {
        var admin = account("ADMIN");
        UUID unit = department();
        var scope = new Scope(admin.user().id(), 0, unit);
        UUID episode = technician(account(null), unit);
        var team = memberships.create(scope, new CreateDepartmentRequest("Base", "BA", null, true));
        String teams = "/api/v1/departments/" + unit + "/teams";
        String members = teams + "/" + team.id() + "/members";
        String body = "{\"departmentMembershipId\":\"" + episode + "\"}";
        var before = count("audit_outbox");
        jdbc.execute("""
                create function fail_team_event() returns trigger language plpgsql as $$
                begin
                    raise unique_violation using constraint='audit_outbox_pkey', message='forced event collision';
                end $$;
                create trigger fail_team_event before insert on audit_outbox
                    for each row execute function fail_team_event()
                """);
        try {
            for (var operation : List.of(post(teams).content("{\"name\":\"Anulada\",\"code\":\"AN\"}"),
                    post(members).content(body))) {
                mvc.perform(operation.header("Authorization", bearer(admin)).contentType(APPLICATION_JSON))
                        .andExpect(status().isInternalServerError())
                        .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
                        .andExpect(jsonPath("$.detail").value("Error interno."));
            }
        } finally {
            jdbc.execute("drop trigger fail_team_event on audit_outbox; drop function fail_team_event()");
        }
        assertThat(count("audit_outbox")).isEqualTo(before);
        assertThat(memberships.teams(scope, 1, 20, null, null).pagination().totalItems()).isOne();
        assertThat(memberships.members(scope, team.id(), 1, 20, null, null).data()).isEmpty();
        mvc.perform(post(members).header("Authorization", bearer(admin)).contentType(APPLICATION_JSON).content(body))
                .andExpect(status().isCreated());
        mvc.perform(post(members).header("Authorization", bearer(admin)).contentType(APPLICATION_JSON).content(body))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("TEAM_MEMBERSHIP_DUPLICATE"));
    }

    @Test
    void referralMappingMatchesUnicodeBoundsAndPreservesTime() throws Exception {
        var entity = es.grupo18.urbanpulse.processing.model.DepartmentReferral.class;
        var reasonColumn = entity.getDeclaredField("reason").getAnnotation(jakarta.persistence.Column.class);
        assertThat(reasonColumn.nullable()).isFalse();
        assertThat(reasonColumn.length()).isEqualTo(2000);
        assertThat(entity.getDeclaredField("referredAt").getAnnotation(jakarta.persistence.Column.class).nullable())
                .isFalse();
        UUID parent = current().incidentId(), actor = operator.user().id();
        processing.review(actor, 0, id, validate(0));
        processing.prioritize(actor, 0, parent, priority(1));
        for (String invalid : new String[] { null, "x".repeat(2001), "\0motivo", "motivo\0", "\uD800abc" }) {
            var request = referral(department(), 2);
            request.setReason(invalid);
            assertStatus(() -> processing.refer(actor, 0, parent, request), 422);
        }
        assertThat(count("department_referrals")).isZero();
        long version = 2;
        for (int length : new int[] { 3, 256, 2000 }) {
            String text = "🚦".repeat(length);
            UUID target = department();
            var request = referral(target, version++);
            request.setReason(" " + text + " ");
            processing.refer(actor, 0, parent, request);
            var row = jdbc.queryForMap("select id, referred_at from department_referrals where to_department_id=?",
                    target);
            var dto = processing.referral(actor, 0, parent, (UUID) row.get("id"));
            assertThat(dto.reason()).isEqualTo(text);
            assertThat(dto.referredAt()).isEqualTo(((java.sql.Timestamp) row.get("referred_at")).toInstant());
        }
    }

    @Test
    void administrativeDatesAdvanceOnlyOnChangeAndChildrenCannotPredateParents() {
        var admin = account("ADMIN");
        UUID actor = admin.user().id();
        UUID tech = account(null).user().id();
        Instant base = clock.instant().plusSeconds(120).truncatedTo(ChronoUnit.MICROS);
        fixClock(base.plusNanos(999));
        UUID unit = departments.create(actor, 0, new CreateDepartmentRequest("Reloj", "TIEMPO", null, true)).id();
        fixClock(base.minusSeconds(240));
        var inactive = new PatchDepartmentRequest(null, null, null, false);
        departments.patch(actor, 0, unit, inactive);
        departments.patch(actor, 0, unit, inactive);
        departments.patch(actor, 0, unit, new PatchDepartmentRequest(null, null, null, true));
        departments.patch(actor, 0, unit, new PatchDepartmentRequest("Reloj nuevo", null, null, null));
        assertThat(jdbc.queryForList("""
                select occurred_at from audit_outbox where payload::jsonb->>'resourceId'=? order by occurred_at
                """, java.sql.Timestamp.class, unit.toString())).extracting(timestamp -> timestamp.toInstant())
                .containsExactly(base, base.plusNanos(1000), base.plusNanos(2000), base.plusNanos(3000));
        assertThat(jdbc.queryForObject("select updated_at from departments where id=?", java.sql.Timestamp.class, unit)
                .toInstant()).isEqualTo(base.plusNanos(3000));
        var team = memberships.create(new Scope(actor, 0, unit),
                new CreateDepartmentRequest("Guardia", "GU", null, true));
        assertThat(team.updatedAt()).isAfter(base);
        var granted = departmentMemberships.assign(actor, tech, unit,
                es.grupo18.urbanpulse.identity.model.RoleCode.TECHNICIAN);
        assertThat(granted.getJoinedAt()).isAfter(base);
    }

    @Test
    void membershipCursorsExposeRealEpisodesToOwnerAndAdminForTermination() throws Exception {
        var admin = account("ADMIN");
        UUID actor = admin.user().id(), user = owner.user().id(), unit = department(), other = department();
        String mine = "/api/v1/users/me/department-memberships";
        String adminPath = mine.replace("/me/", "/" + user + "/");
        String end = "/api/v1/departments/" + unit + "/memberships/";
        mvc.perform(get(mine).header("Authorization", bearer(owner))).andExpect(status().isOk())
                .andExpect(jsonPath("$.data").isEmpty()).andExpect(jsonPath("$.pagination.pageSize").value(20));
        var role = es.grupo18.urbanpulse.identity.model.RoleCode.DEPARTMENT_COORDINATOR;
        for (int n = 0; n < 3; n++) {
            var episode = departmentMemberships.assign(actor, user, unit, role);
            if (n < 2)
                memberships.end(new Scope(actor, 0, unit), episode.getId());
        }
        // Tres altas históricas de unidades distintas con igual instante ejercitan el segundo criterio de orden.
        for (int n = 0; n < 3; n++)
            jdbc.update("""
                    insert into department_memberships(id,user_id,department_id,role_code,joined_at,left_at)
                    values(uuidv7(),?,?,'TECHNICIAN','2026-01-01T10:00:00Z','2026-01-02T10:00:00Z')
                    """, user, department());
        var expected = jdbc.queryForList("""
                select id from department_memberships where user_id=? order by joined_at desc, id asc
                """, UUID.class, user);
        assertThat(expected).hasSize(6).doesNotHaveDuplicates();
        String cursor = null;
        for (var access : java.util.Map.of(mine, owner, adminPath, admin).entrySet()) {
            var found = new java.util.ArrayList<UUID>();
            for (int i = 0; i < expected.size(); i++) {
                var query = get(access.getKey()).param("pageSize", "1").header("Authorization",
                        bearer(access.getValue()));
                if (cursor != null)
                    query.param("cursor", cursor);
                var body = mvc.perform(query).andExpect(status().isOk()).andExpect(jsonPath("$.data.length()").value(1))
                        .andExpect(jsonPath("$.data[0].department.id").isString())
                        .andExpect(jsonPath("$.pagination.totalItems").doesNotExist()).andReturn().getResponse();
                var result = json.readTree(body.getContentAsByteArray());
                found.add(UUID.fromString(result.get("data").get(0).get("id").asString()));
                var next = result.get("pagination").get("nextCursor");
                cursor = next.isNull() ? null : next.asString();
                if (i == 0) {
                    mvc.perform(get(access.getKey()).param("pageSize", "1").param("cursor", cursor)
                            .param("active", "false").header("Authorization", bearer(access.getValue())))
                            .andExpect(status().isBadRequest());
                    mvc.perform(get(access.getKey()).param("pageSize", "1").param("cursor", cursor)
                            .header("Authorization", bearer(operator)))
                            .andExpect(access.getKey().equals(mine) ? status().isBadRequest() : status().isForbidden());
                }
            }
            assertThat(cursor).isNull();
            assertThat(found).containsExactlyElementsOf(expected);
        }
        mvc.perform(get(adminPath).header("Authorization", bearer(owner))).andExpect(status().isForbidden());
        mvc.perform(get(adminPath.replace(user.toString(), UUID.randomUUID().toString())).header("Authorization",
                bearer(admin))).andExpect(status().isNotFound());
        var latest = mvc.perform(get(adminPath).param("active", "true").header("Authorization", bearer(admin)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].role").value("DEPARTMENT_COORDINATOR"))
                .andExpect(jsonPath("$.data[0].department.id").value(unit.toString())).andReturn().getResponse();
        String episode = json.readTree(latest.getContentAsByteArray()).get("data").get(0).get("id").asString();
        String termination = end + episode + "/termination";
        mvc.perform(post(termination.replace(unit.toString(), other.toString())).header("Authorization", bearer(admin)))
                .andExpect(status().isNotFound());
        mvc.perform(post(termination).header("Authorization", bearer(admin))).andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(episode)).andExpect(jsonPath("$.leftAt").isString());
        mvc.perform(post(termination).header("Authorization", bearer(admin))).andExpect(status().isConflict());
        mvc.perform(get(mine).param("active", "false").header("Authorization", bearer(owner)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.length()").value(6));
        jdbc.update("update users set active=false where id=?", user);
        mvc.perform(get(mine).header("Authorization", bearer(owner))).andExpect(status().isUnauthorized());
        mvc.perform(get(adminPath).header("Authorization", bearer(admin))).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(6));
    }

    @Test
    void processingCursorsUseTheCorrectDateAndUuidAndScopeEveryChild() throws Exception {
        UUID staff = operator.user().id(), parent = current().incidentId();
        for (int n = 0; n < 5; n++) {
            processing.review(staff, 0, id, review("REQUEST_INFORMATION", "Pregunto " + n, n * 2));
            processing.respond(owner.user().id(), 0, id, new InformationResponseRequest("Respondo " + n, n * 2L + 1));
        }
        processing.review(staff, 0, id, validate(10));
        for (int n = 0; n < 5; n++) {
            var priority = n % 2 == 0 ? IncidentPriority.HIGH : IncidentPriority.MEDIUM;
            processing.prioritize(staff, 0, parent, new PriorityRequest(priority, "Riesgo " + n, 11L + n));
        }
        for (int n = 0; n < 5; n++)
            processing.refer(staff, 0, parent, referral(department(), 16 + n));
        String incident = "/api/v1/incidents/" + parent;
        String reviews = path("reviews");
        String responses = path("information-responses");
        var firstReview = assertCursorTraversal(reviews, operator, jdbc.queryForList(
                "select id from report_reviews where report_id=? order by reviewed_at desc,id desc", UUID.class, id));
        assertCursorTraversal(responses, owner, jdbc.queryForList(
                "select id from report_information_responses where report_id=? order by responded_at desc,id desc",
                UUID.class, id));
        assertCursorTraversal(incident + "/priority-decisions", operator,
                jdbc.queryForList(
                        "select id from priority_decisions where incident_id=? order by decided_at desc,id desc",
                        UUID.class, parent));
        assertCursorTraversal(incident + "/department-referrals", operator,
                jdbc.queryForList(
                        "select id from department_referrals where incident_id=? order by referred_at desc,id desc",
                        UUID.class, parent));
        for (String url : List.of(responses, reviews.replace(id.toString(), create(owner).reportId().toString()))) {
            mvc.perform(get(url).param("pageSize", "2").param("cursor", firstReview).header("Authorization",
                    bearer(operator))).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("INVALID_PARAMETER"));
        }
        jdbc.update("update reports set associated_at=updated_at where id=?", id);
        mvc.perform(get(reviews).param("pageSize", "2").param("cursor", firstReview).header("Authorization",
                bearer(operator))).andExpect(status().isBadRequest());
        jdbc.update("delete from user_roles where user_id=? and role_code='OPERATOR'", staff);
        mvc.perform(get(reviews).param("pageSize", "2").param("cursor", firstReview).header("Authorization",
                bearer(operator))).andExpect(status().isNotFound());
    }

    private String assertCursorTraversal(String path, TokenDTO actor, List<UUID> expected) throws Exception {
        var seen = new java.util.ArrayList<UUID>();
        String cursor = null, first = null;
        do {
            var request = get(path).param("pageSize", "2").header("Authorization", bearer(actor));
            if (cursor != null)
                request.param("cursor", cursor);
            var result = mvc.perform(request).andExpect(status().isOk())
                    .andExpect(jsonPath("$.pagination.pageSize").value(2))
                    .andExpect(jsonPath("$.pagination.totalItems").doesNotExist()).andReturn().getResponse();
            var root = json.readTree(result.getContentAsByteArray());
            assertThat(root.get("data").size()).isBetween(1, 2);
            for (var entry : root.get("data"))
                seen.add(UUID.fromString(entry.get("id").asString()));
            assertThat(seen).hasSizeLessThanOrEqualTo(expected.size());
            var next = root.get("pagination").get("nextCursor");
            cursor = next.isNull() ? null : next.asString();
            if (first == null)
                first = cursor;
        } while (cursor != null);
        assertThat(seen).containsExactlyElementsOf(expected);
        return first;
    }

    private void classificationFact(UUID incident, UUID actor, UUID before, UUID after, String paired) {
        var facts = jdbc.queryForList("""
                select o.payload from audit_outbox o join incidents i on i.id=? where
                    o.payload::jsonb->>'action'='INCIDENT_CLASSIFIED' and o.payload::jsonb->>'incidentId'=i.id::text
                    and o.payload::jsonb->'details'->>'version'=i.version::text and o.occurred_at=i.updated_at
                    and o.payload::jsonb->>'actorUserId'=? and exists(
                       select 1 from audit_outbox p where p.payload::jsonb->>'action'=?
                         and p.payload::jsonb->>'requestId'=o.payload::jsonb->>'requestId'
                         and p.occurred_at=o.occurred_at)
                """, String.class, incident, actor.toString(), paired);
        assertThat(facts).hasSize(1);
        var details = json.readTree(facts.getFirst()).get("details");
        assertThat(details.has("previousCategoryId")).isEqualTo(before != null);
        assertThat(details.has("categoryId")).isEqualTo(after != null);
        if (before != null)
            assertThat(details.get("previousCategoryId").asString()).isEqualTo(before.toString());
        if (after != null)
            assertThat(details.get("categoryId").asString()).isEqualTo(after.toString());
    }

    @Test
    void failureOfClassificationOutboxRollsBackReviewAndTransition() {
        var initial = current();
        var count = jdbc.queryForObject("select count(*) from audit_outbox", Integer.class);
        jdbc.execute("""
                alter table audit_outbox add constraint reject_test_classification
                check (payload::jsonb->>'action'<>'INCIDENT_CLASSIFIED')
                """);
        try {
            assertThatThrownBy(() -> processing.review(operator.user().id(), 0, id, validate(0)))
                    .hasStackTraceContaining("reject_test_classification");
            assertThat(current()).isEqualTo(initial);
            assertThat(jdbc.queryForObject("select count(*) from report_reviews", Integer.class)).isZero();
            assertThat(jdbc.queryForObject("select count(*) from report_status_changes", Integer.class)).isZero();
            assertThat(jdbc.queryForObject("select count(*) from audit_outbox", Integer.class)).isEqualTo(count);
        } finally {
            jdbc.execute("alter table audit_outbox drop constraint reject_test_classification");
        }
    }

    @Test
    void workAndCommentsCursorsKeepTheirOrderAndVisibility() throws Exception {
        var admin = account("ADMIN");
        UUID unit = department(), parent = route(current(), unit);
        var tech = account(null);
        technician(tech, unit);
        technician(owner, unit);
        var manager = as(admin, parent);
        var assignment = work.assign(manager, direct(tech, 3, null));
        for (int n = 0; n < 4; n++)
            assignment = work.assign(manager, direct(n % 2 == 0 ? owner : tech, 4 + n, assignment.id()));
        work.accept(as(tech, parent), assignment.id(), action(8, null, null));
        work.change(as(tech, parent), action(9, assignment.id(), IncidentStatus.IN_PROGRESS));
        for (int n = 0; n < 7; n++)
            comments.post(manager, new Draft("Parte " + n, n % 3 == 0 ? Visibility.INTERNAL : Visibility.PUBLIC));
        String base = "/api/v1/incidents/" + parent;
        var assignments = assertCursorTraversal(base + "/assignments", admin,
                jdbc.queryForList("select id from assignments where incident_id=? order by assigned_at desc,id desc",
                        UUID.class, parent));
        var changes = assertCursorTraversal(base + "/status-changes", admin,
                jdbc.queryForList(
                        "select id from incident_status_changes where incident_id=? order by changed_at desc,id desc",
                        UUID.class, parent));
        assertCursorTraversal(base + "/comments", admin, jdbc.queryForList(
                "select id from incident_comments where incident_id=? order by created_at,id", UUID.class, parent));
        String personal = assertCursorTraversal(path("comments"), owner, jdbc.queryForList(
                "select id from incident_comments where incident_id=? and visibility='PUBLIC' order by created_at,id",
                UUID.class, parent));
        for (String cursor : List.of(assignments, changes)) {
            mvc.perform(get(base + "/comments").param("cursor", cursor).param("pageSize", "2").header("Authorization",
                    bearer(admin))).andExpect(status().isBadRequest());
        }
        var issued = jdbc.queryForObject("select min(created_at) from incident_comments where incident_id=?",
                java.sql.Timestamp.class, parent);
        jdbc.update("update reports set associated_at=?, updated_at=? where id=?", issued, issued, id);
        mvc.perform(get(path("comments")).param("cursor", personal).param("pageSize", "2").header("Authorization",
                bearer(owner))).andExpect(status().isBadRequest());
    }
}
