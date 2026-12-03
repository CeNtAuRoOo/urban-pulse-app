package es.grupo18.urbanpulse.audit.integration;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.*;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.junit.jupiter.*;
import org.testcontainers.postgresql.PostgreSQLContainer;
import es.grupo18.urbanpulse.auth.dto.*;
import es.grupo18.urbanpulse.auth.service.AuthService;
import es.grupo18.urbanpulse.incidents.dto.CoordinatesDTO;
import es.grupo18.urbanpulse.reports.dto.*;
import es.grupo18.urbanpulse.reports.service.ReportService;
import es.grupo18.urbanpulse.shared.mail.EmailSender;
import es.grupo18.urbanpulse.support.PostgisDePruebas;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(locations = "classpath:auth-test.properties", properties = "AUDIT_SERVICE_KEY=internal-test-technical-key-at-least-32")
@Testcontainers
class AuditAccessPostgresIT {
    static final String KEY = "internal-test-technical-key-at-least-32", BASE = "/internal/v1/audit-access";
    @Container static final PostgreSQLContainer POSTGRES = PostgisDePruebas.nuevo();
    @DynamicPropertySource static void database(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", POSTGRES::getJdbcUrl); r.add("spring.datasource.username", POSTGRES::getUsername);
        r.add("spring.datasource.password", POSTGRES::getPassword);
    }
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired AuthService auth;
    @Autowired ReportService reports;
    @MockitoBean EmailSender email;

    @Test void technicalIdentityIsIndependentOfUserBearerAndPublicApiStaysUsable() throws Exception {
        var user = account("ADMIN");
        mvc.perform(get(BASE + "/me").header("Authorization", bearer(user))).andExpect(status().isForbidden());
        mvc.perform(get(BASE + "/me").header("X-UrbanPulse-Service-Key", "wrong").header("Authorization", bearer(user))).andExpect(status().isForbidden());
        mvc.perform(get(BASE + "/me").header("X-UrbanPulse-Service-Key", KEY)).andExpect(status().isUnauthorized());
        mvc.perform(get(BASE + "/health").header("X-UrbanPulse-Service-Key", KEY)).andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/users/me").header("Authorization", bearer(user))).andExpect(status().isOk());
        mvc.perform(post(BASE + "/me").header("X-UrbanPulse-Service-Key", KEY).header("Authorization", bearer(user))).andExpect(status().isForbidden());
    }
    @Test void backendResolvesCurrentPermissionsTokenVersionAndEmail() throws Exception {
        var user = account("ADMIN");
        me(user).andExpect(status().isOk()).andExpect(jsonPath("$.auditRead").value(true)).andExpect(jsonPath("$.history").doesNotExist())
            .andExpect(header().string("Cache-Control", "no-store")).andExpect(jsonPath("$.email").doesNotExist());
        jdbc.update("delete from user_roles where user_id=? and role_code='ADMIN'", user.user().id());
        me(user).andExpect(status().isOk()).andExpect(jsonPath("$.auditRead").value(false));
        jdbc.update("update users set email_verified=false where id=?", user.user().id());
        me(user).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("EMAIL_NOT_VERIFIED"));
        jdbc.update("update users set email_verified=true,token_version=token_version+1 where id=?", user.user().id());
        me(user).andExpect(status().isUnauthorized());
        mvc.perform(get(BASE + "/me").header("X-UrbanPulse-Service-Key", KEY).header("Authorization", "Bearer invalid")).andExpect(status().isUnauthorized());
    }
    @Test void accountDeactivationRevokesInternalAccess() throws Exception {
        var user = account(null);
        jdbc.update("update users set active=false where id=?", user.user().id());
        me(user).andExpect(status().isUnauthorized());
    }
    @Test void ownerStaffAndStrangerUseExistingReportAccess() throws Exception {
        var owner = account(null); var stranger = account(null); var operator = account("OPERATOR");
        var report = create(owner);
        history(owner, report.reportId()).andExpect(status().isOk()).andExpect(jsonPath("$.history.reportId").value(report.reportId().toString()))
            .andExpect(jsonPath("$.history.incidentId").value(report.incidentId().toString()))
            .andExpect(jsonPath("$.history.includeIncidentEvents").value(false)).andExpect(jsonPath("$.history.identifyReporter").value(true))
            .andExpect(jsonPath("$.history.visibleReporter.id").value(owner.user().id().toString()));
        history(operator, report.reportId()).andExpect(status().isOk());
        history(stranger, report.reportId()).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("REPORT_NOT_FOUND"));
        history(owner, UUID.randomUUID()).andExpect(status().isNotFound());
    }
    @Test void coordinatorContextHidesOwnerAndRevokesWithMembership() throws Exception {
        var owner = account(null); var coordinator = account(null); var report = create(owner);
        UUID department = jdbc.queryForObject("insert into departments(name,code) values (?,?) returning id", UUID.class,
            "Unidad " + UUID.randomUUID(), "D" + UUID.randomUUID().toString().substring(0, 10).toUpperCase());
        UUID category = jdbc.queryForObject("insert into categories(name,description) values (?,?) returning id", UUID.class,
            "Categoría " + UUID.randomUUID(), "Descripción de prueba");
        jdbc.update("insert into department_memberships(id,user_id,department_id,role_code,joined_at) values(uuidv7(),?,?,'DEPARTMENT_COORDINATOR',now())", coordinator.user().id(), department);
        history(coordinator, report.reportId()).andExpect(status().isNotFound());
        jdbc.update("update incidents set assigned_department_id=?,category_id=?,priority='HIGH',status='ASSIGNED_TO_DEPARTMENT',version=version+1 where id=?", department, category, report.incidentId());
        jdbc.update("update reports set status='VALIDATED',version=version+1 where id=?", report.reportId());
        jdbc.update("insert into department_referrals(id,incident_id,to_department_id,referred_by_user_id,category_id,reason,referred_at) values(uuidv7(),?,?,?,?,'Derivación de prueba',(select associated_at from reports where id=?))", report.incidentId(), department, owner.user().id(), category, report.reportId());
        var response = history(coordinator, report.reportId()).andExpect(status().isOk()).andExpect(jsonPath("$.history.identifyReporter").value(false))
            .andExpect(jsonPath("$.history.visibleReporter").doesNotExist()).andExpect(jsonPath("$.history.includeIncidentEvents").value(true)).andReturn();
        assertThat(response.getResponse().getContentAsString()).contains(department.toString()).doesNotContain(owner.user().id().toString());
        jdbc.update("update department_memberships set left_at=now() where user_id=?", coordinator.user().id());
        history(coordinator, report.reportId()).andExpect(status().isNotFound());
    }
    private org.springframework.test.web.servlet.ResultActions me(TokenDTO token) throws Exception {
        return mvc.perform(get(BASE + "/me").header("X-UrbanPulse-Service-Key", KEY).header("Authorization", bearer(token)));
    }
    private org.springframework.test.web.servlet.ResultActions history(TokenDTO token, UUID id) throws Exception {
        return mvc.perform(get(BASE + "/reports/" + id + "/history-context").header("X-UrbanPulse-Service-Key", KEY).header("Authorization", bearer(token)));
    }
    private TokenDTO account(String role) {
        var token = auth.register(new RegisterRequest("Usuario sintético", UUID.randomUUID() + "@example.org", "password-123"));
        jdbc.update("update users set email_verified=true where id=?", token.user().id());
        if (role != null) jdbc.update("insert into user_roles values (?,?)", token.user().id(), role);
        return token;
    }
    private ReportDTO create(TokenDTO user) { return reports.create(user.user().id(), 0, new CreateReportRequest("Bache grande", "Pavimento deteriorado", new CoordinatesDTO(36.7, -4.4, null), null)); }
    private String bearer(TokenDTO token) { return "Bearer " + token.accessToken(); }
}
