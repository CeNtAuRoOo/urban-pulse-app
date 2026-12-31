package es.grupo18.urbanpulse.organization.integration;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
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

import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import es.grupo18.urbanpulse.auth.dto.RegisterRequest;
import es.grupo18.urbanpulse.auth.service.AuthService;
import es.grupo18.urbanpulse.categories.dto.CreateCategoryRequest;
import es.grupo18.urbanpulse.categories.dto.PatchCategoryRequest;
import es.grupo18.urbanpulse.categories.service.CategoryService;
import es.grupo18.urbanpulse.identity.dto.AdminUpdateUserRequest;
import es.grupo18.urbanpulse.identity.dto.UpdateMyProfileRequest;
import es.grupo18.urbanpulse.identity.service.UserService;
import es.grupo18.urbanpulse.organization.dto.CreateDepartmentRequest;
import es.grupo18.urbanpulse.organization.dto.PatchDepartmentRequest;
import es.grupo18.urbanpulse.organization.repository.DepartmentRepository;
import es.grupo18.urbanpulse.organization.service.DepartmentService;
import es.grupo18.urbanpulse.organization.service.DuplicateDepartmentException;
import es.grupo18.urbanpulse.shared.error.ApiException;
import es.grupo18.urbanpulse.shared.mail.EmailSender;
import es.grupo18.urbanpulse.shared.pagination.PageMetadata;
import es.grupo18.urbanpulse.support.PostgisDePruebas;
import es.grupo18.urbanpulse.support.PostgresAssertions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource("classpath:application-test.properties")
@Testcontainers
@DirtiesContext
@Import(DepartmentPostgresIT.StableClockConfiguration.class)
class DepartmentPostgresIT {
    @TestConfiguration(proxyBeanMethods = false)
    static class StableClockConfiguration {
        @Bean
        @Primary
        Clock testClock() {
            // These tests exercise roles, not elapsed time. Keep JWT issuance and
            // validation independent of host/VM clock corrections.
            return Clock.fixed(Instant.parse("2026-11-14T12:00:00Z"), ZoneOffset.UTC);
        }
    }

    private UUID admin;
    private UUID secondAdmin;

    @org.junit.jupiter.api.BeforeEach
    void administrators() {
        admin = administrator();
        secondAdmin = administrator();
    }

    private UUID administrator() {
        UUID id = jdbc.queryForObject("""
                insert into users(id,display_name,email,password_hash,email_verified,created_at,updated_at)
                values(uuidv7(),'Administración', ?, repeat('x',60), true, now(), now()) returning id
                """, UUID.class, UUID.randomUUID() + "@example.org");
        jdbc.update("insert into user_roles values (?, 'CITIZEN'), (?, 'ADMIN')", id, id);
        return id;
    }

    @Container
    static final PostgreSQLContainer POSTGRES = PostgisDePruebas.nuevo();

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired
    DepartmentService service;
    @Autowired
    DepartmentRepository repository;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    MockMvc mvc;
    @Autowired
    AuthService auth;
    @MockitoBean
    EmailSender emailSender;

    @org.junit.jupiter.api.BeforeAll
    static void initialSchemaStartsWithoutDepartments(@Autowired JdbcTemplate jdbc) {
        assertThat(jdbc.queryForObject("select count(*) from departments", Integer.class)).isZero();
        assertThat(jdbc.queryForList("select version from flyway_schema_history where success order by installed_rank",
                String.class)).containsExactlyElementsOf(PostgisDePruebas.MIGRACIONES);
        assertThat(jdbc.queryForList("select table_name from information_schema.tables where table_schema='public'",
                String.class)).contains("users", "roles", "user_roles", "email_verifications", "departments",
                        "department_memberships", "staff_invitations", "audit_outbox");
    }

    @Test
    void realJwtUsesCurrentDatabaseRolesAndVerification() throws Exception {
        var token = auth.register(new RegisterRequest("Administradora", "departments@example.org", "password-123"));
        String bearer = "Bearer " + token.accessToken();
        String url = "/api/v1/departments";
        mvc.perform(get(url).header("Authorization", bearer)).andExpect(status().isForbidden());
        jdbc.update("update users set email_verified=true where id=?", token.user().id());
        mvc.perform(get(url).header("Authorization", bearer)).andExpect(status().isOk());
        String body = "{\"name\":\"HTTP unit\",\"code\":\"HTTP\"}";
        mvc.perform(post(url).header("Authorization", bearer).contentType(APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden());
        jdbc.update("insert into user_roles values (?, 'ADMIN')", token.user().id());
        var result = mvc.perform(post(url).header("Authorization", bearer).contentType(APPLICATION_JSON).content(body))
                .andExpect(status().isCreated()).andReturn();
        String location = result.getResponse().getHeader("Location");
        mvc.perform(post(url).header("Authorization", bearer).contentType(APPLICATION_JSON).content(body))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("DEPARTMENT_DUPLICATE"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content()
                        .contentTypeCompatibleWith("application/problem+json"));
        mvc.perform(get(url + "/" + UUID.randomUUID()).header("Authorization", bearer)).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("DEPARTMENT_NOT_FOUND"));
        mvc.perform(patch(location).header("Authorization", bearer).contentType(APPLICATION_JSON)
                .content("{\"code\":\"\\u0000OK\"}")).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        mvc.perform(patch(location).header("Authorization", bearer).contentType(APPLICATION_JSON)
                .content("{\"active\":false}")).andExpect(status().isOk()).andExpect(jsonPath("$.active").value(false));
        for (int repeat = 0; repeat < 2; repeat++) {
            mvc.perform(patch(location).header("Authorization", bearer).contentType(APPLICATION_JSON)
                    .content("{\"description\":\"Texto no transportable\"}")).andExpect(status().isOk());
        }
        assertThat(jdbc.queryForList("""
                select payload from audit_outbox where payload::jsonb->>'actorUserId'=?
                  and payload::jsonb->>'action'='DEPARTMENT_UPDATED'
                  and payload::jsonb->'details'->>'descriptionChanged'='true'
                """, String.class, token.user().id().toString())).singleElement()
                .satisfies(bodyText -> assertThat(bodyText).doesNotContain("Texto no transportable", "nameChanged"));
        jdbc.update("delete from user_roles where user_id=? and role_code='ADMIN'", token.user().id());
        mvc.perform(patch(location).header("Authorization", bearer).contentType(APPLICATION_JSON)
                .content("{\"active\":true}")).andExpect(status().isForbidden());
    }

    @Test
    void unicodeBoundsMatchPostgresForCreateAndPatch() throws Exception {
        var token = auth.register(
                new RegisterRequest("Administradora Unicode", "department-unicode@example.org", "password-123"));
        jdbc.update("update users set email_verified=true where id=?", token.user().id());
        jdbc.update("insert into user_roles values (?, 'ADMIN')", token.user().id());
        String bearer = "Bearer " + token.accessToken();
        String symbol = "\uD83D\uDE00";
        String url = "/api/v1/departments";
        mvc.perform(post(url).header("Authorization", bearer).contentType(APPLICATION_JSON)
                .content("{\"name\":\"" + symbol + "\",\"code\":\"UNICODE\"}")).andExpect(status().is(422));

        var created = mvc
                .perform(
                        post(url).header("Authorization", bearer).contentType(APPLICATION_JSON)
                                .content("{\"name\":\"" + symbol.repeat(120)
                                        + "\",\"code\":\"UNICODE\",\"description\":\"" + symbol.repeat(500) + "\"}"))
                .andExpect(status().isCreated()).andReturn();
        String location = created.getResponse().getHeader("Location");
        assertThat(location).isNotNull();
        for (String[] invalid : List.of(new String[] { "name", symbol }, new String[] { "name", symbol.repeat(121) },
                new String[] { "description", symbol.repeat(501) })) {
            String body = "{\"" + invalid[0] + "\":\"" + invalid[1] + "\"}";
            mvc.perform(patch(location).header("Authorization", bearer).contentType(APPLICATION_JSON).content(body))
                    .andExpect(status().is(422));
            String name = invalid[0].equals("name") ? invalid[1] : "Valid Unicode";
            String description = invalid[0].equals("description") ? invalid[1] : "";
            mvc.perform(post(url).header("Authorization", bearer).contentType(APPLICATION_JSON).content(
                    "{\"name\":\"" + name + "\",\"code\":\"INVALID\",\"description\":\"" + description + "\"}"))
                    .andExpect(status().is(422));
        }
        mvc.perform(patch(location).header("Authorization", bearer).contentType(APPLICATION_JSON)
                .content("{\"name\":\"" + symbol.repeat(2) + "\",\"description\":\"" + symbol.repeat(500) + "\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.name").value(symbol.repeat(2)));
        mvc.perform(patch(location).header("Authorization", bearer).contentType(APPLICATION_JSON)
                .content("{\"name\":\"" + symbol.repeat(120) + "\"}")).andExpect(status().isOk());
        assertThat(jdbc.queryForMap("select length(name) as name_length, length(description) as description_length "
                + "from departments where code='UNICODE'")).containsEntry("name_length", 120)
                        .containsEntry("description_length", 500);
    }

    @Test
    void migratesInitialSchemaAndRoundTripsLifecycle() {
        assertThat(jdbc.queryForObject("select count(*) from flyway_schema_history where success", Integer.class))
                .isEqualTo(PostgisDePruebas.MIGRACIONES.size());
        assertThat(jdbc.queryForObject(
                "select count(*) from departments where id in ('0199f6de-0001-7000-8000-000000000001', '0199f6de-0002-7000-8000-000000000002', '0199f6de-0003-7000-8000-000000000003')",
                Integer.class)).isZero();
        var created = service.create(admin, 0, new CreateDepartmentRequest("  Movilidad  ", " mov ", "Original", null));
        assertThat(created.id().version()).isEqualTo(7);
        assertThat(created.id().variant()).isEqualTo(2);
        assertThat(created.name()).isEqualTo("Movilidad");
        assertThat(created.code()).isEqualTo("MOV");
        var before = repository.findById(created.id()).orElseThrow();
        assertThat(before.getCreatedAt()).isEqualTo(before.getUpdatedAt());
        service.patch(admin, 0, created.id(), new PatchDepartmentRequest(null, null, "", false));
        var after = repository.findById(created.id()).orElseThrow();
        assertThat(after.getCreatedAt()).isEqualTo(before.getCreatedAt());
        assertThat(after.getUpdatedAt()).isAfter(before.getUpdatedAt());
        assertThat(after.isActive()).isFalse();
        assertThat(after.getDescription()).isEmpty();
        assertThat(after.getName()).isEqualTo("Movilidad");
        assertThat(service.findAll(null, 1, 100).data())
                .anySatisfy(department -> assertThat(department.id()).isEqualTo(created.id()));
        assertThatThrownBy(
                () -> service.create(admin, 0, new CreateDepartmentRequest("movilidad", "OTHER", null, true)))
                        .isInstanceOf(DuplicateDepartmentException.class);
        assertThatThrownBy(
                () -> service.create(admin, 0, new CreateDepartmentRequest("Otra unidad", "mov", null, true)))
                        .isInstanceOf(DuplicateDepartmentException.class);
    }

    @Test
    void databaseRejectsDuplicatesAndInvalidValuesAndGeneratesDefaultUuid() {
        UUID id = jdbc.queryForObject("insert into departments(name,code) values ('SQL unit','SQL') returning id",
                UUID.class);
        assertThat(id.version()).isEqualTo(7);
        for (String sql : List.of("insert into departments(name,code) values ('sql UNIT','UNIQUE')",
                "insert into departments(name,code) values ('Different','SQL')",
                "insert into departments(name,code) values (' ','EMPTY')",
                "insert into departments(name,code) values ('Valid','bad code')",
                "insert into departments(name,code) values ('Valid','lower')",
                "insert into departments(name,code,description) values ('Valid','DESC',repeat('x',501))")) {
            assertThatThrownBy(() -> jdbc.update(sql)).isInstanceOf(DataIntegrityViolationException.class);
        }
    }

    @Test
    void concurrentCreatesHaveOneWinner() throws Exception {
        try (var executor = Executors.newFixedThreadPool(2)) {
            var start = new CountDownLatch(1);
            var actors = new java.util.concurrent.ConcurrentLinkedQueue<>(List.of(admin, secondAdmin));
            Callable<Integer> create = () -> {
                start.await();
                try {
                    service.create(actors.remove(), 0, new CreateDepartmentRequest("Concurrent", "RACE", null, true));
                    return 201;
                } catch (DuplicateDepartmentException ex) {
                    return 409;
                }
            };
            var first = executor.submit(create);
            var second = executor.submit(create);
            start.countDown();
            assertThat(List.of(first.get(30, TimeUnit.SECONDS), second.get(30, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(201, 409);
        }
    }

    @Test
    void concurrentPartialUpdatesPreserveBothChanges() throws Exception {
        var created = service.create(admin, 0, new CreateDepartmentRequest("Parallel", "PARALLEL", "Before", true));
        try (var executor = Executors.newFixedThreadPool(2)) {
            var start = new CountDownLatch(1);
            var first = executor.submit(() -> {
                start.await();
                return service.patch(admin, 0, created.id(), new PatchDepartmentRequest("Renamed", null, null, null));
            });
            var second = executor.submit(() -> {
                start.await();
                return service.patch(secondAdmin, 0, created.id(), new PatchDepartmentRequest(null, null, null, false));
            });
            start.countDown();
            first.get(30, TimeUnit.SECONDS);
            second.get(30, TimeUnit.SECONDS);
            var result = service.findById(created.id());
            assertThat(result.name()).isEqualTo("Renamed");
            assertThat(result.active()).isFalse();
            assertThat(result.description()).isEqualTo("Before");
        }
    }

    @Test
    void databasePagesCoverEachActivityFilterIncludingTheEmptyLastPage() {
        jdbc.update("""
                insert into departments(id,name,active,code)
                select uuidv7(), 'Vías ' || n, n%2=0, 'UP_' || n from generate_series(1,43) n
                """);
        for (Boolean active : new Boolean[] { null, true, false }) {
            var ids = jdbc.queryForList(
                    "select id from departments where ?::boolean is null or active=? order by name,id", UUID.class,
                    active, active);
            var results = new java.util.ArrayList<UUID>();
            int pages = Math.ceilDiv(ids.size(), 7);
            for (int page = 1; page <= pages + 1; page++) {
                var response = service.findAll(active, page, 7);
                assertThat(response.pagination()).isEqualTo(new PageMetadata(page, 7, ids.size(), pages));
                assertThat(response.data()).hasSize(Math.clamp(ids.size() - (page - 1) * 7, 0, 7));
                response.data().forEach(row -> results.add(row.id()));
            }
            assertThat(results).containsExactlyElementsOf(ids);
        }
        assertThatThrownBy(() -> service.findAll(true, 1, 101)).isInstanceOfSatisfying(ApiException.class, error -> {
            assertThat(error.status().value()).isEqualTo(400);
            assertThat(error.code()).isEqualTo("INVALID_PARAMETER");
        });
    }

    @Autowired
    CategoryService categories;
    @Autowired
    UserService profiles;
    @Autowired
    PlatformTransactionManager transactions;

    @Test
    void writesReauthorizeAfterWaitingForChangesOfIdentityOrPermission() throws Exception {
        var department = service.create(admin, 0, new CreateDepartmentRequest("Aceras", "ACER", null, true));
        var category = categories.create(admin, 0, new CreateCategoryRequest("Acera", null, true));
        int events = outboxCount();
        String demote = "delete from user_roles where user_id=? and role_code='ADMIN'";
        String disable = "update users set active=false, token_version=token_version+1 where id=?";
        deniedAfterWait(demote, 403, id -> categories.create(id, 0, new CreateCategoryRequest("Vedado", null, true)));
        deniedAfterWait(disable, 401,
                id -> categories.patch(id, 0, category.id(), new PatchCategoryRequest(null, null, false)));
        deniedAfterWait("update users set email_verified=false where id=?", 403,
                id -> service.create(id, 0, new CreateDepartmentRequest("Vedado", "VED", null, true)));
        deniedAfterWait(demote, 403,
                id -> service.patch(id, 0, department.id(), new PatchDepartmentRequest("Vedado", null, null, null)));
        deniedAfterWait("update users set token_version=token_version+1 where id=?", 401,
                id -> service.patch(id, 0, department.id(), new PatchDepartmentRequest(null, null, null, false)));
        deniedAfterWait(disable, 401, id -> profiles.updateMe(id, 0, new UpdateMyProfileRequest("Vedado")));
        deniedAfterWait("update users set email_verified=false where id=?", 403,
                id -> profiles.updateMe(id, 0, new UpdateMyProfileRequest("Vedado")));
        assertThat(service.findById(department.id())).isEqualTo(department);
        assertThat(categories.findById(category.id())).isEqualTo(category);
        for (String table : List.of("departments", "categories"))
            assertThat(jdbc.queryForObject("select count(*) from " + table + " where name='Vedado'", Integer.class))
                    .isZero();
        assertThat(jdbc.queryForObject("select count(*) from users where display_name='Vedado'", Integer.class))
                .isZero();
        assertThat(outboxCount()).isEqualTo(events);
    }

    private int outboxCount() {
        return jdbc.queryForObject("select count(*) from audit_outbox", Integer.class);
    }

    private void deniedAfterWait(String change, int statusCode, java.util.function.Consumer<UUID> command)
            throws Exception {
        UUID id = administrator();
        try (var pool = Executors.newSingleThreadExecutor()) {
            var future = new TransactionTemplate(transactions).execute(tx -> {
                jdbc.queryForObject("select id from users where id=? for update", UUID.class, id);
                var pending = pool.submit(() -> command.accept(id));
                PostgresAssertions.awaitBlocked(jdbc, PostgresAssertions.pid(jdbc), pending);
                assertThat(jdbc.update(change, id)).isOne();
                return pending;
            });
            assertThatThrownBy(() -> future.get(10, TimeUnit.SECONDS)).cause().isInstanceOfSatisfying(
                    ApiException.class, failure -> assertThat(failure.status().value()).isEqualTo(statusCode));
        }
    }

    @Test
    void catalogWriteBeforeDeactivationCommitsAndAttributesTheVerifiedActor() throws Exception {
        var department = service.create(admin, 0, new CreateDepartmentRequest("Salud", "SAL", null, true));
        try (var pool = Executors.newSingleThreadExecutor()) {
            var future = new TransactionTemplate(transactions).execute(tx -> {
                service.patch(admin, 0, department.id(), new PatchDepartmentRequest(null, null, null, false));
                var pending = pool
                        .submit(() -> profiles.updateUser(secondAdmin, 0, admin, new AdminUpdateUserRequest(false)));
                PostgresAssertions.awaitBlocked(jdbc, PostgresAssertions.pid(jdbc), pending);
                return pending;
            });
            assertThat(future.get(10, TimeUnit.SECONDS).active()).isFalse();
        }
        assertThat(service.findById(department.id()).active()).isFalse();
        assertThat(jdbc.queryForList("""
                select payload::jsonb->>'actorUserId' from audit_outbox
                where payload::jsonb->>'action'='DEPARTMENT_UPDATED' and payload::jsonb->>'resourceId'=?
                """, String.class, department.id().toString())).containsExactly(admin.toString());
    }
}
