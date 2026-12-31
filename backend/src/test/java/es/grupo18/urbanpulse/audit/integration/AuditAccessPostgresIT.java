package es.grupo18.urbanpulse.audit.integration;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.*;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.junit.jupiter.*;
import org.testcontainers.postgresql.PostgreSQLContainer;
import es.grupo18.urbanpulse.auth.dto.*;
import es.grupo18.urbanpulse.auth.service.AuthService;
import es.grupo18.urbanpulse.duplicates.dto.ReassociationRequest;
import es.grupo18.urbanpulse.duplicates.service.DuplicateService;
import es.grupo18.urbanpulse.identity.dto.AdminUpdateUserRequest;
import es.grupo18.urbanpulse.identity.model.RoleCode;
import es.grupo18.urbanpulse.identity.service.UserService;
import es.grupo18.urbanpulse.incidents.dto.CoordinatesDTO;
import es.grupo18.urbanpulse.incidents.model.IncidentPriority;
import es.grupo18.urbanpulse.organization.dto.CreateDepartmentRequest;
import es.grupo18.urbanpulse.organization.service.DepartmentMembershipService;
import es.grupo18.urbanpulse.organization.service.MunicipalOrganization;
import es.grupo18.urbanpulse.processing.dto.PriorityRequest;
import es.grupo18.urbanpulse.processing.dto.ReferralRequest;
import es.grupo18.urbanpulse.processing.dto.ReviewRequest;
import es.grupo18.urbanpulse.processing.dto.WorkRequest;
import es.grupo18.urbanpulse.processing.model.ReviewDecision;
import es.grupo18.urbanpulse.processing.service.ProcessingService;
import es.grupo18.urbanpulse.processing.service.WorkService;
import es.grupo18.urbanpulse.reports.dto.*;
import es.grupo18.urbanpulse.reports.service.ReportService;
import es.grupo18.urbanpulse.shared.mail.EmailSender;
import es.grupo18.urbanpulse.support.PostgisDePruebas;

/**
 * Comprueba la delegación del historial y del catálogo con la identidad y los
 * permisos reales del backend.
 */
@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(locations = "classpath:application-test.properties", properties = {
        "AUDIT_SERVICE_KEY=internal-test-technical-key-at-least-32",
        "CONTEXT_SERVICE_KEY=only-test-context-technical-key-at-least-32" })
@Testcontainers
@DirtiesContext
class AuditAccessPostgresIT {
    static final String KEY = "internal-test-technical-key-at-least-32", BASE = "/internal/v1/audit-access";
    @Container
    static final PostgreSQLContainer POSTGRES = PostgisDePruebas.nuevo();

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry r) {
        r.add("URBANPULSE_METRICS_TOKEN", () -> "0ab3".repeat(16));
        r.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        r.add("spring.datasource.username", POSTGRES::getUsername);
        r.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired
    MockMvc mvc;
    @Autowired
    JwtEncoder encoder;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    AuthService auth;
    @Autowired
    ReportService reports;
    @MockitoBean
    EmailSender email;
    @Autowired
    DuplicateService duplicates;
    @Autowired
    ProcessingService processing;
    @Autowired
    WorkService work;
    @Autowired
    MunicipalOrganization organization;
    @Autowired
    DepartmentMembershipService memberships;
    @Autowired
    UserService users;

    @Test
    void scrapingIsIndependentOfBusinessIdentity() throws Exception {
        String path = "/actuator/prometheus";
        String scrape = "Scrape " + "0ab3".repeat(16);
        String bearer = bearer(account(null));
        mvc.perform(get(path)).andExpect(status().isForbidden());
        mvc.perform(get(path).header("Authorization", bearer)).andExpect(status().isForbidden());
        mvc.perform(get(path).header("Authorization", scrape, scrape)).andExpect(status().isForbidden());
        mvc.perform(get(path).header("Authorization", "Scrape invalid")).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/users/me").header("Authorization", scrape)).andExpect(status().isUnauthorized());
        mvc.perform(get("/actuator/env").header("Authorization", scrape)).andExpect(status().is4xxClientError());
        mvc.perform(get("/actuator").header("Authorization", bearer)).andExpect(status().is4xxClientError());
        var response = mvc.perform(get(path).header("Authorization", scrape))
                .andExpect(status().isOk()).andReturn().getResponse();
        assertThat(response.getContentType()).startsWith("text/plain");
        assertThat(response.getContentAsString()).contains("jvm_memory_used_bytes", "hikaricp_connections")
                .contains("urbanpulse_outbox_pending", "urbanpulse_outbox_oldest_seconds")
                .doesNotContain("http_server_requests_active", scrape.substring(7), bearer.substring(7));
    }

    @Test
    void contextRevalidatesTheReaderAndIsolatesTechnicalKeys() throws Exception {
        var path = "/internal/v1/context-access/me";
        var headerName = "X-UrbanPulse-Service-Key";
        var key = "only-test-context-technical-key-at-least-32";
        var user = account(null);
        var id = user.user().id();
        var request = get(path).header(headerName, key).header("Authorization", bearer(user));
        mvc.perform(get(path).header(headerName, KEY).header("Authorization", bearer(user)))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("SERVICE_FORBIDDEN"));
        mvc.perform(get(BASE + "/me").header(headerName, key)).andExpect(status().isForbidden());
        mvc.perform(get(path).header(headerName, key)).andExpect(status().isUnauthorized());
        mvc.perform(request).andExpect(status().isOk()).andExpect(jsonPath("$.userId").value(id.toString()))
                .andExpect(jsonPath("$.roles").doesNotExist()).andExpect(header().string("Cache-Control", "no-store"));
        jdbc.update("update users set email_verified=false where id=?", id);
        mvc.perform(request).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("EMAIL_NOT_VERIFIED"));
        jdbc.update("update users set email_verified=true, active=false where id=?", id);
        mvc.perform(request).andExpect(status().isUnauthorized());
        jdbc.update("update users set active=true where id=?", id);
        jdbc.update("delete from user_roles where user_id=?", id);
        mvc.perform(request).andExpect(status().isUnauthorized());
        jdbc.update("insert into user_roles values (?, 'CITIZEN')", id);
        jdbc.update("update users set token_version=token_version+1 where id=?", id);
        mvc.perform(request).andExpect(status().isUnauthorized());
    }

    @Test
    void contextRejectsExpiredBearerDuplicateKeyAndBrowserPreflight() throws Exception {
        var path = "/internal/v1/context-access/me";
        var headerName = "X-UrbanPulse-Service-Key";
        var key = "only-test-context-technical-key-at-least-32";
        var user = account(null);
        var now = Instant.now();
        var claims = JwtClaimsSet.builder().issuer("urbanpulse-tests").subject(user.user().id().toString())
                .issuedAt(now.minusSeconds(7500)).expiresAt(now.minusSeconds(300)).claim("ver", 0).build();
        var expired = encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims));
        mvc.perform(get(path).header(headerName, key).header("Authorization", "Bearer " + expired.getTokenValue()))
                .andExpect(status().isUnauthorized());
        mvc.perform(get(path).header(headerName, key, key).header("Authorization", bearer(user)))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("SERVICE_FORBIDDEN"));
        mvc.perform(options(path).header("Origin", "http://localhost:8888")
                .header("Access-Control-Request-Method", "GET"))
                .andExpect(header().doesNotExist("Access-Control-Allow-Origin"));
    }

    @Test
    void actuatorExposesOnlyProbeStatusWithoutServiceCredentials() throws Exception {
        for (String probe : java.util.List.of("liveness", "readiness")) {
            mvc.perform(get("/actuator/health/" + probe)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("UP"))
                    .andExpect(jsonPath("$.components").doesNotExist());
        }
        mvc.perform(get(BASE + "/health")).andExpect(status().isForbidden());
    }

    @Test
    void technicalIdentityIsIndependentOfUserBearerAndPublicApiStaysUsable() throws Exception {
        var user = account("ADMIN");
        mvc.perform(get(BASE + "/me").header("Authorization", bearer(user))).andExpect(status().isForbidden());
        mvc.perform(get(BASE + "/me").header("X-UrbanPulse-Service-Key", "wrong").header("Authorization", bearer(user)))
                .andExpect(status().isForbidden());
        mvc.perform(get(BASE + "/me").header("X-UrbanPulse-Service-Key", KEY)).andExpect(status().isUnauthorized());
        mvc.perform(get(BASE + "/health").header("X-UrbanPulse-Service-Key", KEY)).andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/users/me").header("Authorization", bearer(user))).andExpect(status().isOk());
        mvc.perform(post(BASE + "/me").header("X-UrbanPulse-Service-Key", KEY).header("Authorization", bearer(user)))
                .andExpect(status().isForbidden());
    }

    @Test
    void backendResolvesCurrentPermissionsTokenVersionAndEmail() throws Exception {
        var user = account("ADMIN");
        me(user).andExpect(status().isOk()).andExpect(jsonPath("$.auditRead").value(true))
                .andExpect(jsonPath("$.history").doesNotExist())
                .andExpect(header().string("Cache-Control", "no-store")).andExpect(jsonPath("$.email").doesNotExist());
        jdbc.update("delete from user_roles where user_id=? and role_code='ADMIN'", user.user().id());
        me(user).andExpect(status().isOk()).andExpect(jsonPath("$.auditRead").value(false));
        jdbc.update("update users set email_verified=false where id=?", user.user().id());
        me(user).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("EMAIL_NOT_VERIFIED"));
        jdbc.update("update users set email_verified=true,token_version=token_version+1 where id=?", user.user().id());
        me(user).andExpect(status().isUnauthorized());
        mvc.perform(get(BASE + "/me").header("X-UrbanPulse-Service-Key", KEY).header("Authorization", "Bearer invalid"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void auditorGrantsOnlyGeneralReadAndCanLoseItWithoutReplacingBearer() throws Exception {
        var user = account(null);
        var own = create(user);
        var other = create(account(null));
        var id = user.user().id();
        jdbc.update("insert into user_roles values (?, 'AUDITOR')", id);
        me(user).andExpect(status().isOk()).andExpect(jsonPath("$.auditRead").value(true));
        history(user, own.reportId()).andExpect(status().isOk());
        history(user, other.reportId()).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/users").header("Authorization", bearer(user))).andExpect(status().isForbidden());
        jdbc.update("insert into user_roles values (?, 'OPERATOR')", id);
        history(user, other.reportId()).andExpect(status().isOk());
        jdbc.update("delete from user_roles where user_id=? and role_code='AUDITOR'", id);
        me(user).andExpect(status().isOk()).andExpect(jsonPath("$.auditRead").value(false));
        history(user, other.reportId()).andExpect(status().isOk());
    }

    @Test
    void accountDeactivationRevokesInternalAccess() throws Exception {
        var user = account(null);
        jdbc.update("update users set active=false where id=?", user.user().id());
        me(user).andExpect(status().isUnauthorized());
    }

    @Test
    void ownerStaffAndStrangerUseExistingReportAccess() throws Exception {
        var owner = account(null);
        var stranger = account(null);
        var operator = account("OPERATOR");
        var report = create(owner);
        history(owner, report.reportId()).andExpect(status().isOk())
                .andExpect(jsonPath("$.history.reportId").value(report.reportId().toString()))
                .andExpect(jsonPath("$.history.incidentId").value(report.incidentId().toString()))
                .andExpect(jsonPath("$.history.includeIncidentEvents").value(false))
                .andExpect(jsonPath("$.history.identifyReporter").value(true))
                .andExpect(jsonPath("$.history.visibleReporter.id").value(owner.user().id().toString()));
        history(operator, report.reportId()).andExpect(status().isOk());
        history(stranger, report.reportId()).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("REPORT_NOT_FOUND"));
        history(owner, UUID.randomUUID()).andExpect(status().isNotFound());
    }

    @Test
    void coordinatorContextHidesOwnerAndRevokesWithMembership() throws Exception {
        var owner = account(null);
        var coordinator = account(null);
        var report = create(owner);
        UUID department = jdbc.queryForObject("insert into departments(name,code) values (?,?) returning id",
                UUID.class,
                "Unidad " + UUID.randomUUID(), "D" + UUID.randomUUID().toString().substring(0, 10).toUpperCase());
        UUID category = jdbc.queryForObject("insert into categories(name,description) values (?,?) returning id",
                UUID.class,
                "Categoría " + UUID.randomUUID(), "Descripción de prueba");
        jdbc.update(
                "insert into department_memberships(id,user_id,department_id,role_code,joined_at) values(uuidv7(),?,?,'DEPARTMENT_COORDINATOR',now())",
                coordinator.user().id(), department);
        history(coordinator, report.reportId()).andExpect(status().isNotFound());
        jdbc.update(
                "update incidents set assigned_department_id=?,category_id=?,priority='HIGH',status='ASSIGNED_TO_DEPARTMENT',version=version+1 where id=?",
                department, category, report.incidentId());
        jdbc.update("update reports set status='VALIDATED',version=version+1 where id=?", report.reportId());
        jdbc.update(
                "insert into department_referrals(id,incident_id,to_department_id,referred_by_user_id,category_id,reason,referred_at) values(uuidv7(),?,?,?,?,'Derivación de prueba',(select associated_at from reports where id=?))",
                report.incidentId(), department, owner.user().id(), category, report.reportId());
        var response = history(coordinator, report.reportId()).andExpect(status().isOk())
                .andExpect(jsonPath("$.history.identifyReporter").value(false))
                .andExpect(jsonPath("$.history.visibleReporter").doesNotExist())
                .andExpect(jsonPath("$.history.includeIncidentEvents").value(true)).andReturn();
        assertThat(response.getResponse().getContentAsString()).contains(department.toString())
                .doesNotContain(owner.user().id().toString());
        jdbc.update("update department_memberships set left_at=now() where user_id=?", coordinator.user().id());
        history(coordinator, report.reportId()).andExpect(status().isNotFound());
    }

    /**
     * La reasignación revoca la lectura técnica y la baja urgente conserva el
     * acceso del titular.
     */
    @Test
    void delegatedHistoryFollowsIndividualAssignmentAndAccountStatus() throws Exception {
        var owner = account(null);
        var admin = account("ADMIN");
        var technician = account(null);
        var report = create(owner);
        var unit = route(admin, report);
        var manager = new WorkService.Scope(admin.user().id(), 0, report.incidentId());
        memberships.assign(null, technician.user().id(), unit, RoleCode.TECHNICIAN);
        memberships.assign(null, owner.user().id(), unit, RoleCode.TECHNICIAN);
        history(technician, report.reportId()).andExpect(status().isNotFound());
        var first = work.assign(manager, new WorkRequest(3, null, technician.user().id(), null, null, "Inspección"));
        assertTechnicalContext(technician, report);
        var late = create(owner);
        var move = new ReassociationRequest();
        move.setSourceIncidentId(late.incidentId());
        move.setIncidentId(report.incidentId());
        move.setExpectedReportVersion(late.version());
        move.setExpectedSourceIncidentVersion(late.incidentVersion());
        move.setExpectedTargetIncidentVersion(4L);
        duplicates.associate(manager.actor(), 0, late.reportId(), move);
        history(technician, late.reportId()).andExpect(status().isNotFound());
        var second = work.assign(manager, new WorkRequest(5, first.id(), owner.user().id(), null, null, "Nuevo turno"));
        history(technician, report.reportId()).andExpect(status().isNotFound());
        var current = work.assign(manager,
                new WorkRequest(6, second.id(), technician.user().id(), null, null, "Fin del turno"));
        history(owner, report.reportId()).andExpect(status().isOk())
                .andExpect(jsonPath("$.history.visibleReporter.id").value(owner.user().id().toString()));
        users.updateUser(manager.actor(), 0, technician.user().id(), new AdminUpdateUserRequest(false));
        history(technician, report.reportId()).andExpect(status().isUnauthorized());
        assertThat(jdbc.queryForObject("select outcome from assignments where id=?", String.class, current.id()))
                .isEqualTo("WITHDRAWN");
    }

    /**
     * La salida con relevo retira solo la competencia técnica y conserva la lectura
     * global de un operador.
     */
    @Test
    void delegatedTeamContextRequiresCurrentMembershipOrAnIndependentRole() throws Exception {
        var admin = account("ADMIN");
        var technician = account(null);
        var operator = account("OPERATOR");
        var report = create(account(null));
        var unit = route(admin, report);
        var org = new MunicipalOrganization.Scope(admin.user().id(), 0, unit);
        var team = organization.create(org, new CreateDepartmentRequest("Guardia", "BG", null, true));
        var member = organization.join(org, team.id(),
                memberships.assign(null, technician.user().id(), unit, RoleCode.TECHNICIAN).getId());
        organization.join(org, team.id(),
                memberships.assign(null, operator.user().id(), unit, RoleCode.TECHNICIAN).getId());
        var manager = new WorkService.Scope(admin.user().id(), 0, report.incidentId());
        var job = work.assign(manager, new WorkRequest(3, null, null, team.id(), null, "Inspección del equipo"));
        assertTechnicalContext(technician, report);
        organization.leave(org, team.id(), member.id());
        history(technician, report.reportId()).andExpect(status().isNotFound());
        work.withdraw(manager, job.id(), new WorkRequest(4, null, null, null, null, "Vuelta a la bandeja"));
        history(operator, report.reportId()).andExpect(status().isOk()).andExpect(jsonPath("$.auditRead").value(false))
                .andExpect(jsonPath("$.history.identifyReporter").value(true));
    }

    /**
     * Comprueba la proyección técnica mínima en la primera distribución.
     *
     * @param technician ejecutor vigente
     * @param report     reporte validado de otro titular
     * @throws Exception si falla la petición interna
     */
    private void assertTechnicalContext(TokenDTO technician, ReportDTO report) throws Exception {
        history(technician, report.reportId()).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.auditRead").value(false))
                .andExpect(jsonPath("$.history.incidentId").value(report.incidentId().toString()))
                .andExpect(jsonPath("$.history.reportVersion").value(1))
                .andExpect(jsonPath("$.history.incidentVersion").value(4))
                .andExpect(jsonPath("$.history.includeIncidentEvents").value(true))
                .andExpect(jsonPath("$.history.identifyReporter").value(false))
                .andExpect(jsonPath("$.history.visibleReporter").doesNotExist());
    }

    /**
     * Prepara un expediente distribuible mediante las tres decisiones municipales
     * ordinarias.
     *
     * @param admin  responsable de las decisiones
     * @param report reporte inicial
     * @return departamento al que se deriva el expediente
     */
    private UUID route(TokenDTO admin, ReportDTO report) {
        UUID actor = admin.user().id();
        UUID unit = jdbc.queryForObject("insert into departments(name,code) values (?,?) returning id", UUID.class,
                "Unidad " + UUID.randomUUID(), "D" + UUID.randomUUID().toString().substring(0, 8).toUpperCase());
        var review = new ReviewRequest();
        review.setDecision(ReviewDecision.VALIDATE);
        review.setCategoryId(jdbc.queryForObject("insert into categories(name) values (?) returning id",
                UUID.class, "Categoría " + UUID.randomUUID()));
        review.setExpectedReportVersion(0L);
        review.setExpectedIncidentVersion(0L);
        processing.review(actor, 0, report.reportId(), review);
        processing.prioritize(actor, 0, report.incidentId(),
                new PriorityRequest(IncidentPriority.HIGH, "Riesgo vial", 1L));
        var referral = new ReferralRequest();
        referral.setDepartmentId(unit);
        referral.setExpectedIncidentVersion(2L);
        referral.setReason("Competencia municipal");
        processing.refer(actor, 0, report.incidentId(), referral);
        return unit;
    }

    private org.springframework.test.web.servlet.ResultActions me(TokenDTO token) throws Exception {
        return mvc.perform(
                get(BASE + "/me").header("X-UrbanPulse-Service-Key", KEY).header("Authorization", bearer(token)));
    }

    private org.springframework.test.web.servlet.ResultActions history(TokenDTO token, UUID id) throws Exception {
        return mvc.perform(get(BASE + "/reports/" + id + "/history-context").header("X-UrbanPulse-Service-Key", KEY)
                .header("Authorization", bearer(token)));
    }

    private TokenDTO account(String role) {
        var token = auth
                .register(new RegisterRequest("Usuario sintético", UUID.randomUUID() + "@example.org", "password-123"));
        jdbc.update("update users set email_verified=true where id=?", token.user().id());
        if (role != null)
            jdbc.update("insert into user_roles values (?,?)", token.user().id(), role);
        return token;
    }

    private ReportDTO create(TokenDTO user) {
        return reports.create(user.user().id(), 0, new CreateReportRequest("Bache grande", "Pavimento deteriorado",
                new CoordinatesDTO(36.7, -4.4, null), null));
    }

    private String bearer(TokenDTO token) {
        return "Bearer " + token.accessToken();
    }

    @Test
    void historyContextIncludesAllDistinctDestinationsOrFailsClosed() throws Exception {
        var owner = account(null);
        var report = create(owner);
        jdbc.update("update reports set status='VALIDATED', version=version+1 where id=?", report.reportId());
        var category = jdbc.queryForObject("insert into categories(name) values (?) returning id", UUID.class,
                "Contexto " + UUID.randomUUID());
        var mapper = tools.jackson.databind.json.JsonMapper.builder().build();
        var empty = history(owner, report.reportId()).andExpect(status().isOk()).andReturn().getResponse();
        assertThat(mapper.readTree(empty.getContentAsByteArray()).at("/history/departmentNames").size()).isZero();
        int previous = 0;
        for (int targets : new int[] { 410, 1_000, 1_001 }) {
            jdbc.update("""
                    with destinations as (
                        insert into departments(name,code)
                        select lpad(i::text,4,'0') || repeat('🚦"\\',38) || 'íá', 'XC_' || i
                        from generate_series(?,?) i returning id
                    )
                    insert into department_referrals
                        (id,incident_id,to_department_id,referred_by_user_id,category_id,reason,referred_at)
                    select uuidv7(), r.incident_id, d.id, r.reporter_user_id, ?, 'Derivación de prueba', r.associated_at
                    from destinations d cross join reports r cross join generate_series(1,2)
                    where r.id=?
                    """, previous + 1, targets, category, report.reportId());
            previous = targets;
            var result = history(owner, report.reportId());
            if (targets <= 1_000) {
                var bytes = result.andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
                assertThat(bytes.length).isBetween(65_537, 1_572_864);
                var names = mapper.readTree(bytes).at("/history/departmentNames");
                assertThat(names.size()).isEqualTo(targets);
                names.forEach(value -> assertThat(value.asString().codePoints().count()).isEqualTo(120));
            } else {
                result.andExpect(status().isServiceUnavailable())
                        .andExpect(jsonPath("$.code").value("SERVICE_UNAVAILABLE"))
                        .andExpect(jsonPath("$.history").doesNotExist());
            }
        }
    }

    @Test
    void onlyAuthenticatedTechnicalRequestsCanPropagateAnHttpRequestId() throws Exception {
        String header = "X-UrbanPulse-Request-Id", incoming = UUID.randomUUID().toString();
        mvc.perform(get(BASE + "/me").header(header, incoming).header("X-UrbanPulse-Service-Key", KEY))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.requestId").value(incoming));
        for (var call : java.util.List.of(get(BASE + "/me").header(header, incoming),
                get(BASE + "/me").header(header, incoming, incoming).header("X-UrbanPulse-Service-Key", KEY),
                get("/api/v1/users/me").header(header, incoming))) {
            mvc.perform(call).andExpect(jsonPath("$.requestId").exists())
                    .andExpect(jsonPath("$.requestId").value(org.hamcrest.Matchers.not(incoming)));
        }
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options(BASE + "/me")
                .header("Origin", "http://localhost:8888").header("Access-Control-Request-Method", "GET"))
                .andExpect(header().doesNotExist("Access-Control-Allow-Origin"));
    }

    @Test
    void canonicalIdIsCheckedAfterBothCredentials() throws Exception {
        var admin = account("ADMIN");
        var id = create(admin).reportId();
        String shortPath = BASE + "/reports/1-1-1-1-1/history-context";
        mvc.perform(get(shortPath).header("Authorization", bearer(admin))).andExpect(status().isForbidden());
        mvc.perform(get(shortPath).header("X-UrbanPulse-Service-Key", KEY)).andExpect(status().isUnauthorized());
        mvc.perform(get(shortPath).header("X-UrbanPulse-Service-Key", KEY).header("Authorization", bearer(admin)))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_PARAMETER"));
        mvc.perform(get(BASE + "/reports/" + id.toString().toUpperCase(java.util.Locale.ROOT) + "/history-context")
                .header("X-UrbanPulse-Service-Key", KEY).header("Authorization", bearer(admin)))
                .andExpect(status().isOk());
        history(admin, UUID.randomUUID()).andExpect(status().isNotFound());
    }
}
