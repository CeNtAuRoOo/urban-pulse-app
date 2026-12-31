package es.grupo18.urbanpulse.auth.integration;

import java.time.Instant;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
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

import es.grupo18.urbanpulse.auth.dto.ChangePasswordRequest;
import es.grupo18.urbanpulse.auth.dto.LoginRequest;
import es.grupo18.urbanpulse.auth.dto.RegisterRequest;
import es.grupo18.urbanpulse.auth.dto.TokenDTO;
import es.grupo18.urbanpulse.auth.service.AuthService;
import es.grupo18.urbanpulse.identity.model.RoleCode;
import es.grupo18.urbanpulse.identity.repository.RoleRepository;
import es.grupo18.urbanpulse.identity.repository.UserRepository;
import es.grupo18.urbanpulse.shared.error.ApiException;
import es.grupo18.urbanpulse.shared.ratelimit.InMemoryRateLimiter;
import es.grupo18.urbanpulse.shared.security.DatabaseJwtAuthenticationConverter;
import es.grupo18.urbanpulse.support.PostgisDePruebas;

import static es.grupo18.urbanpulse.support.PostgresAssertions.awaitBlocked;
import static es.grupo18.urbanpulse.support.PostgresAssertions.pid;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource("classpath:application-test.properties")
@Testcontainers
@DirtiesContext
class AuthenticationPostgresIT {
    // Always creates a new disposable PostgreSQL. No environment-supplied database
    // URL.
    @Container
    static final PostgreSQLContainer POSTGRES = PostgisDePruebas.nuevo();

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired
    AuthService auth;
    @Autowired
    UserRepository users;
    @Autowired
    RoleRepository roles;
    @Autowired
    JdbcTemplate jdbc;
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean
    PasswordEncoder passwords;
    @Autowired
    com.zaxxer.hikari.HikariDataSource pool;
    @Autowired
    JwtDecoder decoder;
    @Autowired
    JwtEncoder encoder;
    @Autowired
    DatabaseJwtAuthenticationConverter converter;
    @Autowired
    PlatformTransactionManager manager;
    @Autowired
    MockMvc mvc;
    @MockitoBean
    InMemoryRateLimiter limiter;
    @MockitoBean
    es.grupo18.urbanpulse.shared.mail.EmailSender emailSender;

    @BeforeEach
    void clearAccounts() {
        jdbc.update("delete from email_verifications");
        jdbc.update("delete from user_roles");
        jdbc.update("delete from users");
        when(limiter.acquire(anyString(), any())).thenReturn(new InMemoryRateLimiter.Decision(true, 0));
    }

    private TokenDTO register(String email) {
        return auth.register(new RegisterRequest("Ciudadana", email, "password-123"));
    }

    @Test
    void bcryptDoesNotKeepTheDomainPoolBusy() throws Exception {
        String email = "concurrent-login@example.org";
        UUID account = register(email).user().id();
        int width = pool.getMaximumPoolSize();
        var entered = new java.util.concurrent.CyclicBarrier(width + 1);
        var retained = new java.util.concurrent.atomic.AtomicInteger();
        var cpu = java.lang.management.ManagementFactory.getThreadMXBean();
        var nanos = new java.util.concurrent.ConcurrentLinkedQueue<Long>();
        var durations = new java.util.concurrent.ConcurrentLinkedQueue<Long>();
        org.mockito.Mockito.doAnswer(call -> {
            if (org.springframework.transaction.support.TransactionSynchronizationManager.hasResource(pool)) {
                retained.incrementAndGet();
            }
            entered.await(10, TimeUnit.SECONDS);
            long start = System.nanoTime(), cpuStart = cpu.getCurrentThreadCpuTime();
            try {
                return call.callRealMethod();
            } finally {
                nanos.add(cpu.getCurrentThreadCpuTime() - cpuStart);
                durations.add(System.nanoTime() - start);
            }
        }).when(passwords).matches(any(), anyString());
        try (var workers = Executors.newFixedThreadPool(width)) {
            for (int round = 0; round < 4; round++) {
                var results = new java.util.ArrayList<Future<?>>();
                for (int i = 0; i < width; i++) {
                    int kind = i;
                    results.add(workers.submit(() -> {
                        if (kind < 3) {
                            assertThat(auth.login(new LoginRequest(email, "password-123")).user().id())
                                    .isEqualTo(account);
                        } else {
                            String address = kind == 3 ? email : "unknown@example.org";
                            assertThatThrownBy(() -> auth.login(new LoginRequest(address, "wrong-password")))
                                    .isInstanceOf(ApiException.class);
                        }
                    }));
                }
                entered.await(10, TimeUnit.SECONDS);
                int active = pool.getHikariPoolMXBean().getActiveConnections();
                long start = System.nanoTime();
                assertThat(jdbc.queryForObject("select 1", Integer.class)).isOne();
                System.out.printf("Login round=%d pool=%d active=%d otherMs=%.1f%n", round, width, active,
                        (System.nanoTime() - start) / 1e6);
                for (var result : results)
                    result.get(15, TimeUnit.SECONDS);
            }
        }
        var times = durations.stream().sorted().toList();
        System.out.printf("BCrypt matches=%d held=%d meanCpuMs=%.1f p95Ms=%.1f%n", times.size(), retained.get(),
                nanos.stream().mapToLong(value -> value.longValue()).average().orElseThrow() / 1e6,
                times.get((int) Math.ceil(times.size() * .95) - 1) / 1e6);
        assertThat(times).hasSize(4 * width);
        assertThat(retained.get()).isZero();
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = { "password", "active", "base", "roles" })
    void sessionIsBasedOnTheFreshIdentityAfterComparison(String mutation) throws Exception {
        String email = "recheck@example.org";
        UUID id = register(email).user().id();
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        org.mockito.Mockito.doAnswer(call -> {
            boolean valid = (boolean) call.callRealMethod();
            entered.countDown();
            assertThat(release.await(10, TimeUnit.SECONDS)).isTrue();
            return valid;
        }).when(passwords).matches(any(), anyString());
        try (var executor = Executors.newSingleThreadExecutor()) {
            var session = executor.submit(() -> auth.login(new LoginRequest(email, "password-123")));
            try {
                assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue();
                switch (mutation) {
                    case "password" -> jdbc.update(
                            "update users set password_hash=?,token_version=token_version+1 where id=?",
                            passwords.encode("replacement"), id);
                    case "active" -> jdbc.update("update users set active=false where id=?", id);
                    case "base" -> jdbc.update("delete from user_roles where user_id=?", id);
                    case "roles" -> jdbc.update("insert into user_roles values (?, 'OPERATOR')", id);
                    default -> throw new AssertionError(mutation);
                }
            } finally {
                release.countDown();
            }
            if (mutation.equals("roles")) {
                assertThat(session.get(10, TimeUnit.SECONDS).user().roles()).containsExactlyInAnyOrder(RoleCode.CITIZEN,
                        RoleCode.OPERATOR);
            } else {
                assertThatThrownBy(() -> session.get(10, TimeUnit.SECONDS)).rootCause().isInstanceOfSatisfying(
                        ApiException.class, ex -> assertThat(ex.status().value()).isEqualTo(401));
            }
        }
    }

    @Test
    void missingBaseRoleNeverIssuesATokenNorRepairsAnAccount() throws Exception {
        UUID id = register("roles@example.org").user().id();
        jdbc.update("delete from user_roles where user_id=?", id);
        for (int count = 0; count <= 1; count++) {
            if (count == 1)
                jdbc.update("insert into user_roles values (?, 'ADMIN')", id);
            mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                    .content("{\"email\":\"roles@example.org\",\"password\":\"password-123\"}"))
                    .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("UNAUTHORIZED"))
                    .andExpect(jsonPath("$.accessToken").doesNotExist());
            assertThat(jdbc.queryForObject("select count(*) from user_roles where user_id=?", Integer.class, id))
                    .isEqualTo(count);
        }
    }

    @Test
    void newSecretsUseCodePointsAndBytesWhileOldShortSecretsStillAuthenticate() throws Exception {
        String emoji = "🚆";
        String shortSecret = emoji.repeat(4);
        String email = "unicode@example.org";
        for (String password : List.of(shortSecret, emoji.repeat(7), emoji.repeat(18) + "a")) {
            mvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON).content("""
                    {"displayName":"Persona","email":"unicode@example.org","password":"%s"}
                    """.formatted(password))).andExpect(status().is(422));
        }
        assertThat(users.findByEmail(email)).isEmpty();
        mvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON).content("""
                {"displayName":"Persona","email":"unicode@example.org","password":"%s"}
                """.formatted(emoji.repeat(8)))).andExpect(status().isCreated());
        jdbc.update("update users set password_hash=? where email=?", passwords.encode(shortSecret), email);
        TokenDTO old = auth.login(new LoginRequest(email, shortSecret));
        for (String next : List.of(emoji.repeat(7), emoji.repeat(18) + "a", emoji.repeat(18))) {
            mvc.perform(post("/api/v1/users/me/password-changes").header("Authorization", "Bearer " + old.accessToken())
                    .contentType(MediaType.APPLICATION_JSON).content("""
                            {"currentPassword":"%s","newPassword":"%s"}
                            """.formatted(shortSecret, next))).andExpect(status().is(next.length() == 36 ? 204 : 422));
        }
        assertThat(auth.login(new LoginRequest(email, emoji.repeat(18))).user().id()).isEqualTo(old.user().id());
        assertThat(users.findById(old.user().id()).orElseThrow().getTokenVersion()).isOne();
    }

    @Test
    void flywaySchemaValidatesAndPersistsV7DefaultsAndCompositeRoles() {
        assertThat(jdbc.queryForObject("select count(*) from flyway_schema_history where success", Integer.class))
                .isEqualTo(PostgisDePruebas.MIGRACIONES.size());
        assertThat(roles.findAll()).hasSize(6);
        assertThat(jdbc.queryForObject(
                "select count(*) from information_schema.columns where table_name='roles' and column_name='scope'",
                Integer.class)).isZero();
        TokenDTO token = register(" PERSON@EXAMPLE.ORG ");
        UUID id = token.user().id();
        assertThat(id.version()).isEqualTo(7);
        var user = users.findByEmail("person@example.org").orElseThrow();
        assertThat(user.getId()).isEqualTo(id);
        assertThat(user.globalRoles()).containsExactly(RoleCode.CITIZEN);
        assertThat(user.getCreatedAt()).isBeforeOrEqualTo(Instant.now());
        assertThat(user.getUpdatedAt()).isEqualTo(user.getCreatedAt());
        assertThat(passwords.matches("password-123", user.getPasswordHash())).isTrue();
        assertThat(user.isEmailVerified()).isFalse();
        assertThat(user.getTokenVersion()).isZero();
        assertThat(user.getPreferences().isInApp()).isTrue();
        assertThat(user.getPreferences().isEmail()).isTrue();
        assertThat(user.getPreferences().isPush()).isTrue();
        assertThat(jdbc.queryForObject("select count(*) from user_roles where user_id=?", Integer.class, id))
                .isEqualTo(1);
        UUID sqlId = UUID.randomUUID();
        jdbc.update(
                "insert into users(id,display_name,email,password_hash,created_at,updated_at) values(?,?,?,?,now(),now())",
                sqlId, "SQL defaults", "defaults@example.org", user.getPasswordHash());
        var defaults = users.findById(sqlId).orElseThrow();
        assertThat(defaults.isActive()).isTrue();
        assertThat(defaults.isEmailVerified()).isFalse();
        assertThat(defaults.getTokenVersion()).isZero();
        assertThat(defaults.getPreferences().isInApp() && defaults.getPreferences().isEmail()
                && defaults.getPreferences().isPush()).isTrue();
    }

    @Test
    void enforcesEmailFkCompositeKeyAndGlobalRoleChecks() {
        TokenDTO token = register("person@example.org");
        UUID id = token.user().id();
        assertThatThrownBy(() -> register(" PERSON@EXAMPLE.ORG ")).isInstanceOf(ApiException.class).extracting("status")
                .isEqualTo(org.springframework.http.HttpStatus.CONFLICT);
        assertThatThrownBy(() -> jdbc.update("update users set email='PERSON@EXAMPLE.ORG' where id=?", id))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("insert into user_roles values (?, 'CITIZEN')", id))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("insert into user_roles values (?, 'TECHNICIAN')", id))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("insert into user_roles values (?, 'ADMIN')", UUID.randomUUID()))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("insert into user_roles values (?, 'UNKNOWN')", id))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void registrationRollsBackIfBaseRoleCannotBeAssigned() {
        jdbc.update("delete from roles where code='CITIZEN'");
        try {
            assertThatThrownBy(() -> register("rollback@example.org")).isInstanceOf(NoSuchElementException.class);
            assertThat(jdbc.queryForObject("select count(*) from users", Integer.class)).isZero();
        } finally {
            jdbc.update("insert into roles values ('CITIZEN', 'Ciudadanía: rol base de todas las cuentas')");
        }
    }

    @Test
    void concurrentRegistrationHasOneSuccessAndOneConflict() throws Exception {
        try (var executor = Executors.newFixedThreadPool(2)) {
            CountDownLatch start = new CountDownLatch(1);
            Callable<Integer> attempt = () -> {
                start.await();
                try {
                    register("race@example.org");
                    return 201;
                } catch (ApiException ex) {
                    return ex.status().value();
                }
            };
            Future<Integer> first = executor.submit(attempt);
            Future<Integer> second = executor.submit(attempt);
            start.countDown();
            assertThat(List.of(first.get(30, TimeUnit.SECONDS), second.get(30, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(201, 409);
            assertThat(jdbc.queryForObject("select count(*) from users", Integer.class)).isEqualTo(1);
            assertThat(jdbc.queryForObject("select count(*) from user_roles", Integer.class)).isEqualTo(1);
        }
    }

    @Test
    void concurrentPasswordChangesWaitForRowAndCannotLoseRevocation() throws Exception {
        TokenDTO token = register("race@example.org");
        UUID id = token.user().id();
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        var blocker = new java.util.concurrent.atomic.AtomicInteger();
        try (var executor = Executors.newFixedThreadPool(3)) {
            Future<?> holder = executor.submit(() -> new TransactionTemplate(manager).executeWithoutResult(status -> {
                users.findForUpdate(id).orElseThrow();
                blocker.set(pid(jdbc));
                locked.countDown();
                try {
                    if (!release.await(10, TimeUnit.SECONDS))
                        throw new IllegalStateException("Lock test timeout");
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(ex);
                }
            }));
            assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();
            Callable<Integer> change = () -> {
                try {
                    auth.changePassword(id, 0, new ChangePasswordRequest("password-123", "password-456"));
                    return 204;
                } catch (ApiException ex) {
                    return ex.status().value();
                }
            };
            Future<Integer> first = executor.submit(change);
            Future<Integer> second = executor.submit(change);
            try {
                awaitBlocked(jdbc, blocker.get(), first, second);
            } finally {
                release.countDown();
            }
            holder.get(10, TimeUnit.SECONDS);
            assertThat(List.of(first.get(30, TimeUnit.SECONDS), second.get(30, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(204, 401);
            assertThat(users.findById(id).orElseThrow().getTokenVersion()).isEqualTo(1);
            assertThatThrownBy(() -> converter.convert(decoder.decode(token.accessToken())))
                    .isInstanceOf(org.springframework.security.core.AuthenticationException.class);
            assertThat(auth.login(new LoginRequest("race@example.org", "password-456")).user().id()).isEqualTo(id);
        }
    }

    @Test
    void fullHttpLifecycleInvalidatesEveryPreviouslyIssuedToken() throws Exception {
        String registration = "{\"displayName\":\"Ciudadana\",\"email\":\"person@example.org\",\"password\":\"password-123\"}";
        mvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON).content(registration))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.user.emailVerified").value(false));
        TokenDTO first = auth.login(new LoginRequest("person@example.org", "password-123"));
        TokenDTO second = auth.login(new LoginRequest("person@example.org", "password-123"));
        // Distinct valid JWT from an earlier session, independent of wall-clock test
        // speed.
        Instant earlier = Instant.now().minusSeconds(60);
        String older = encoder
                .encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(),
                        JwtClaimsSet.builder().issuer("urbanpulse-tests").subject(first.user().id().toString())
                                .issuedAt(earlier).expiresAt(earlier.plusSeconds(7200)).claim("ver", 0).build()))
                .getTokenValue();
        assertThat(older).isNotEqualTo(first.accessToken());
        assertThat(converter.convert(decoder.decode(older)).isAuthenticated()).isTrue();
        String change = "{\"currentPassword\":\"password-123\",\"newPassword\":\"password-456\"}";
        mvc.perform(post("/api/v1/users/me/password-changes").header("Authorization", "Bearer " + first.accessToken())
                .contentType(MediaType.APPLICATION_JSON).content(change)).andExpect(status().isNoContent())
                .andExpect(content().string(""));
        for (String token : List.of(first.accessToken(), second.accessToken(), older)) {
            mvc.perform(post("/api/v1/users/me/password-changes").header("Authorization", "Bearer " + token)
                    .contentType(MediaType.APPLICATION_JSON).content(change)).andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
        }
        mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"person@example.org\",\"password\":\"password-456\"}")).andExpect(status().isOk())
                .andExpect(jsonPath("$.expiresIn").value(7200));
        mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"person@example.org\",\"password\":\"password-123\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void removingCitizenInPostgresRejectsHttpAuthenticationWithoutRepairingRoles() throws Exception {
        TokenDTO token = register("person@example.org");
        UUID id = token.user().id();
        jdbc.update("insert into user_roles values (?, 'ADMIN')", id);
        jdbc.update("delete from user_roles where user_id=? and role_code='CITIZEN'", id);
        for (int remainingRoles : List.of(1, 0)) {
            mvc.perform(post("/api/v1/users/me/password-changes")
                    .header("Authorization", "Bearer " + token.accessToken()).contentType(MediaType.APPLICATION_JSON)
                    .content("{\"currentPassword\":\"password-123\",\"newPassword\":\"password-456\"}"))
                    .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
            var user = users.findById(id).orElseThrow();
            assertThat(user.isActive()).isTrue();
            assertThat(user.getTokenVersion()).isZero();
            assertThat(passwords.matches("password-123", user.getPasswordHash())).isTrue();
            assertThat(jdbc.queryForObject("select count(*) from user_roles where user_id=?", Integer.class, id))
                    .isEqualTo(remainingRoles);
            jdbc.update("delete from user_roles where user_id=?", id);
        }
        verifyNoInteractions(limiter);
    }

    @Test
    void permissionsAndDeactivationTakeEffectOnTheNextDatabaseRead() {
        TokenDTO token = register("person@example.org");
        var jwt = decoder.decode(token.accessToken());
        jdbc.update("insert into user_roles values (?, 'ADMIN')", token.user().id());
        assertThat(converter.convert(jwt).getAuthorities()).extracting("authority").contains("ROLE_ADMIN",
                "ROLE_CITIZEN");
        jdbc.update("delete from user_roles where user_id=? and role_code='ADMIN'", token.user().id());
        assertThat(converter.convert(jwt).getAuthorities()).extracting("authority").containsExactly("ROLE_CITIZEN");
        jdbc.update("update users set active=false where id=?", token.user().id());
        assertThatThrownBy(() -> converter.convert(jwt))
                .isInstanceOf(org.springframework.security.core.AuthenticationException.class);
        assertThatThrownBy(() -> auth.login(new LoginRequest("person@example.org", "password-123")))
                .isInstanceOf(ApiException.class);
    }
}
