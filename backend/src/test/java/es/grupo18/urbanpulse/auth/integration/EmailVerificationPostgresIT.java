package es.grupo18.urbanpulse.auth.integration;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import static es.grupo18.urbanpulse.support.PostgresAssertions.*;
import java.util.regex.Pattern;

import javax.sql.DataSource;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.MailSendException;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import es.grupo18.urbanpulse.auth.config.EmailVerificationProperties;
import es.grupo18.urbanpulse.auth.dto.LoginRequest;
import es.grupo18.urbanpulse.auth.dto.RegisterRequest;
import es.grupo18.urbanpulse.auth.dto.TokenDTO;
import es.grupo18.urbanpulse.auth.repository.EmailVerificationRepository;
import es.grupo18.urbanpulse.auth.service.AuthService;
import es.grupo18.urbanpulse.auth.service.EmailVerificationCleanup;
import es.grupo18.urbanpulse.auth.service.EmailVerificationCodeService;
import es.grupo18.urbanpulse.auth.service.EmailVerificationService;
import es.grupo18.urbanpulse.identity.repository.UserRepository;
import es.grupo18.urbanpulse.shared.error.ApiException;
import es.grupo18.urbanpulse.shared.mail.EmailMessage;
import es.grupo18.urbanpulse.shared.mail.EmailSender;
import es.grupo18.urbanpulse.shared.ratelimit.InMemoryRateLimiter;
import es.grupo18.urbanpulse.support.PostgisDePruebas;

import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc(printOnlyOnFailure = false, print = MockMvcPrint.NONE)
@TestPropertySource("classpath:application-test.properties")
@Import(EmailVerificationPostgresIT.BusinessProbe.class)
@Testcontainers
@DirtiesContext
@ExtendWith(OutputCaptureExtension.class)
class EmailVerificationPostgresIT {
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
    EmailVerificationService verification;
    @Autowired
    EmailVerificationRepository requests;
    @Autowired
    UserRepository users;
    @Autowired
    EmailVerificationCleanup cleanup;
    @Autowired
    EmailVerificationProperties settings;
    @Autowired
    PlatformTransactionManager manager;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    DataSource dataSource;
    @Autowired
    MockMvc mvc;
    @Autowired
    JsonMapper mapper;
    @MockitoBean
    EmailSender sender;
    @MockitoBean
    InMemoryRateLimiter limiter;
    @MockitoBean
    Clock clock;
    @MockitoSpyBean
    EmailVerificationCodeService codes;
    private final List<EmailMessage> messages = new CopyOnWriteArrayList<>();
    private final String registration = "{\"displayName\":\"Ciudadana\",\"email\":\" PERSON@EXAMPLE.ORG \",\"password\":\"password-123\"}";

    @BeforeEach
    void setup() {
        jdbc.update("delete from email_verifications");
        jdbc.update("delete from user_roles");
        jdbc.update("delete from users");
        messages.clear();
        // El JWT y su validación comparten el mismo instante, incluso si se reajusta el reloj de Docker.
        // Las pruebas de caducidad avanzan explícitamente este reloj.
        when(clock.instant()).thenReturn(Instant.now());
        when(clock.getZone()).thenReturn(ZoneOffset.UTC);
        when(limiter.acquire(anyString(), any())).thenReturn(new InMemoryRateLimiter.Decision(true, 0));
        doAnswer(invocation -> {
            EmailMessage message = invocation.getArgument(0);
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            // Otra conexión comprueba visibilidad del commit; no reutiliza recursos de la
            // transacción del alta.
            try (var connection = dataSource.getConnection(); var query = connection.prepareStatement("""
                    select count(*) from users u join email_verifications v on v.user_id=u.id
                    join user_roles r on r.user_id=u.id and r.role_code='CITIZEN' where u.email=?
                    """)) {
                query.setString(1, message.to());
                try (var result = query.executeQuery()) {
                    result.next();
                    assertThat(result.getInt(1)).isEqualTo(1);
                }
            }
            messages.add(message);
            return null;
        }).when(sender).send(any());
    }

    private TokenDTO register() {
        return auth.register(new RegisterRequest("Ciudadana", "person@example.org", "password-123"));
    }

    private String code() {
        var match = Pattern.compile("[0-9]{8}").matcher(messages.getLast().text());
        assertThat(match.find()).isTrue();
        return match.group();
    }

    private void confirmHttp(TokenDTO token, String code, int status) throws Exception {
        mvc.perform(post("/api/v1/auth/email-verifications/confirm")
                .header("Authorization", "Bearer " + token.accessToken()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"code\":\"" + code + "\"}")).andExpect(status().is(status));
    }

    @Test
    void registrationCommitsUserRoleAndHmacBeforeSendingAndRollbackNeverSends() throws Exception {
        doReturn("01234567").when(codes).generate();
        var response = mvc
                .perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON).content(registration))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.user.emailVerified").value(false))
                .andExpect(jsonPath("$.user.roles[0]").value("CITIZEN")).andReturn().getResponse().getContentAsString();
        TokenDTO token = mapper.readValue(response, TokenDTO.class);
        assertThat(messages).hasSize(1);
        assertThat(messages.getFirst().to()).isEqualTo("person@example.org");
        assertThat(code()).isEqualTo("01234567");
        var saved = requests.findById(token.user().id()).orElseThrow();
        assertThat(codes.matches(token.user().id(), code(), saved.getCodeHash())).isTrue();
        assertThat(saved.getCodeHash()).hasSize(32);
        assertThat(response).doesNotContain("01234567", "codeHash", "passwordHash", "tokenVersion");
        assertThat(java.util.HexFormat.of().formatHex(saved.getCodeHash())).doesNotContain("3031323334353637");
        int before = messages.size();
        new TransactionTemplate(manager).executeWithoutResult(status -> {
            auth.register(new RegisterRequest("Rollback", "rollback@example.org", "password-123"));
            assertThat(messages).hasSize(before);
            status.setRollbackOnly();
        });
        assertThat(messages).hasSize(before);
        assertThat(users.findByEmail("rollback@example.org")).isEmpty();
        assertThat(requests.count()).isEqualTo(1);
    }

    @Test
    void smtpFailureDoesNotTurnCommittedRegistrationOrResendInto500(CapturedOutput output) throws Exception {
        doThrow(new MailSendException("PRIVATE_SMTP password=PRIVATE_SECRET person@example.org")).when(sender)
                .send(any());
        var response = mvc
                .perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON).content(registration))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        TokenDTO token = mapper.readValue(response, TokenDTO.class);
        byte[] previous = requests.findById(token.user().id()).orElseThrow().getCodeHash();
        mvc.perform(post("/api/v1/auth/email-verifications/resend").header("Authorization",
                "Bearer " + token.accessToken())).andExpect(status().isAccepted()).andExpect(content().string(""));
        assertThat(requests.findById(token.user().id()).orElseThrow().getCodeHash()).isNotEqualTo(previous);
        assertThat(auth.login(new LoginRequest("person@example.org", "password-123")).user().emailVerified()).isFalse();
        assertThat(output.getAll()).contains("event=VERIFICATION_EMAIL_FAILED").doesNotContain("PRIVATE_SMTP",
                "PRIVATE_SECRET", token.accessToken(), "person@example.org");
    }

    @Test
    void confirmationChangesAuthorizationOnNextReadUsingTheSameJwtAndIsIdempotent() throws Exception {
        TokenDTO token = register();
        String bearer = "Bearer " + token.accessToken();
        mvc.perform(get("/_test/verified-business").header("Authorization", bearer)).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("EMAIL_NOT_VERIFIED"));
        mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"person@example.org\",\"password\":\"password-123\"}")).andExpect(status().isOk())
                .andExpect(jsonPath("$.user.emailVerified").value(false));
        String good = code();
        String wrong = good.equals("00000000") ? "99999999" : "00000000";
        mvc.perform(post("/api/v1/auth/email-verifications/confirm").header("Authorization", bearer)
                .contentType(MediaType.APPLICATION_JSON).content("{\"code\":\"" + wrong + "\"}"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("INVALID_VERIFICATION_CODE"));
        confirmHttp(token, good, 204);
        assertThat(users.findById(token.user().id()).orElseThrow().isEmailVerified()).isTrue();
        assertThat(users.findById(token.user().id()).orElseThrow().getTokenVersion()).isZero();
        assertThat(requests.findById(token.user().id())).isEmpty();
        mvc.perform(get("/_test/verified-business").header("Authorization", bearer)).andExpect(status().isOk());
        confirmHttp(token, good, 204);
        mvc.perform(post("/api/v1/auth/email-verifications/resend").header("Authorization", bearer))
                .andExpect(status().isNoContent());
        assertThat(messages).hasSize(1);
        assertThat(auth.login(new LoginRequest("person@example.org", "password-123")).user().emailVerified()).isTrue();
    }

    @Test
    void resendReplacesCodeAndInvalidOrExpiredOrMissingCodesShare422() throws Exception {
        // Incluso una colisión aleatoria debe sustituir realmente el código anterior.
        doReturn("01234567", "01234567", "87654321").when(codes).generate();
        TokenDTO token = register();
        String old = code();
        mvc.perform(post("/api/v1/auth/email-verifications/resend").header("Authorization",
                "Bearer " + token.accessToken())).andExpect(status().isAccepted());
        assertThat(requests.count()).isEqualTo(1);
        confirmHttp(token, old, 422);
        String fresh = code();
        Instant expiry = requests.findById(token.user().id()).orElseThrow().getExpiresAt();
        when(clock.instant()).thenReturn(expiry);
        confirmHttp(token, fresh, 422);
        requests.deleteById(token.user().id());
        confirmHttp(token, fresh, 422);
        assertThat(users.findById(token.user().id()).orElseThrow().isEmailVerified()).isFalse();
        assertThat(messages).hasSize(2);
    }

    @Test
    void effectiveCodeExpiryNeverExtendsAccountLifetimeAndResendAtDeadlineIsGone() throws Exception {
        TokenDTO token = register();
        Instant deadline = users.findById(token.user().id()).orElseThrow().getCreatedAt().plus(Duration.ofHours(24));
        when(clock.instant()).thenReturn(deadline.minusSeconds(30));
        assertThat(verification.resend(token.user().id(), 0)).isTrue();
        assertThat(requests.findById(token.user().id()).orElseThrow().getExpiresAt()).isEqualTo(deadline);
        when(clock.instant()).thenReturn(deadline);
        TokenDTO renewed = auth.login(new LoginRequest("person@example.org", "password-123"));
        mvc.perform(post("/api/v1/auth/email-verifications/resend").header("Authorization",
                "Bearer " + renewed.accessToken())).andExpect(status().isGone())
                .andExpect(jsonPath("$.code").value("VERIFICATION_ACCOUNT_EXPIRED"));
        confirmHttp(renewed, code(), 422);
        assertThat(messages).hasSize(2);
    }

    @Test
    void cleanupIsBatchedPreservesVerifiedAndFreshUsersAndReleasesEmails() {
        Instant now = Instant.now();
        when(clock.instant()).thenReturn(now);
        // Datos sintéticos SQL para probar lotes sin gastar BCrypt en cada fila.
        for (int i = 0; i < 5; i++) {
            UUID id = UUID.randomUUID();
            jdbc.update("""
                    insert into users(id,display_name,email,password_hash,created_at,updated_at,email_verified)
                    values(?,?,?, ?,?,?,?)
                    """, id, "Cleanup", "cleanup" + i + "@example.org", "x".repeat(60),
                    java.sql.Timestamp.from(now.minus(Duration.ofHours(i == 4 ? 1 : 25))), java.sql.Timestamp.from(now),
                    i == 3);
            jdbc.update("insert into user_roles values (?, 'CITIZEN')", id);
            jdbc.update("insert into email_verifications values (?, ?, ?, ?)", id, new byte[32],
                    java.sql.Timestamp.from(now.minusSeconds(1200)), java.sql.Timestamp.from(now.minusSeconds(600)));
        }
        var bounded = new EmailVerificationCleanup(jdbc, manager,
                new EmailVerificationProperties(settings.secret(), 2, 1), clock);
        assertThat(bounded.clean()).isEqualTo(new EmailVerificationCleanup.Result(2, 2));
        assertThat(users.count()).isEqualTo(3);
        assertThat(bounded.clean().users()).isEqualTo(1);
        cleanup.clean();
        assertThat(users.count()).isEqualTo(2);
        assertThat(users.findByEmail("cleanup3@example.org").orElseThrow().isEmailVerified()).isTrue();
        assertThat(users.findByEmail("cleanup4@example.org")).isPresent();
        assertThat(requests.count()).isZero();
        assertThat(auth.register(new RegisterRequest("New owner", "cleanup0@example.org", "password-123")).user()
                .emailVerified()).isFalse();
        assertThat(cleanup.clean()).isEqualTo(new EmailVerificationCleanup.Result(0, 0));
    }

    @Test
    void fixedBusinessClockGovernsRegistrationLastResendAndCleanup() {
        Instant origin = Instant.parse("2030-01-03T08:00:00.123456789Z");
        Instant persisted = origin.truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        when(clock.instant()).thenReturn(origin);
        UUID id = register().user().id();
        var account = users.findById(id).orElseThrow();
        assertThat(account.getCreatedAt()).isEqualTo(persisted);
        assertThat(account.getUpdatedAt()).isEqualTo(persisted);
        assertThat(requests.findById(id).orElseThrow().getExpiresAt()).isEqualTo(persisted.plusSeconds(600));
        Instant deadline = persisted.plus(Duration.ofHours(24));
        when(clock.instant()).thenReturn(deadline.minusSeconds(30));
        assertThat(verification.resend(id, 0)).isTrue();
        assertThat(requests.findById(id).orElseThrow().getExpiresAt()).isEqualTo(deadline);
        assertThat(cleanup.clean()).isEqualTo(new EmailVerificationCleanup.Result(0, 0));
        when(clock.instant()).thenReturn(deadline);
        assertThatThrownBy(() -> verification.resend(id, 0)).isInstanceOfSatisfying(ApiException.class,
                ex -> assertThat(ex.code()).isEqualTo("VERIFICATION_ACCOUNT_EXPIRED"));
        assertThat(messages).hasSize(2);
        assertThat(cleanup.clean()).isEqualTo(new EmailVerificationCleanup.Result(1, 1));
    }

    @Test
    void cleanupCommitsFirstAndWaitingResendRecreatesTheCode() throws Exception {
        UUID id = register().user().id();
        var old = requests.findById(id).orElseThrow();
        when(clock.instant()).thenReturn(old.getExpiresAt());
        try (var workers = Executors.newSingleThreadExecutor()) {
            var resend = new TransactionTemplate(manager).execute(tx -> {
                assertThat(jdbc.update("""
                        delete from email_verifications where user_id=? and expires_at<=?
                        """, id, java.sql.Timestamp.from(old.getExpiresAt()))).isOne();
                var waiting = workers.submit(() -> verification.resend(id, 0));
                awaitBlocked(jdbc, pid(jdbc), waiting);
                assertThat(messages).hasSize(1);
                return waiting;
            });
            assertThat(resend.get(10, TimeUnit.SECONDS)).isTrue();
        }
        assertThat(messages).hasSize(2);
        assertThat(requests.count()).isOne();
        assertThat(codes.matches(id, code(), requests.findById(id).orElseThrow().getCodeHash())).isTrue();
    }

    @Test
    void incompleteAccountBatchRollsBackChildrenAndAccounts() {
        jdbc.update("""
                insert into users(id,display_name,email,password_hash,created_at,updated_at)
                select uuidv7(),'User','cleanup-'||g||'@example.org',repeat('x',60),now()-interval '25 hours',now()
                from generate_series(1,20) g
                """);
        jdbc.update("insert into user_roles select id, 'CITIZEN' from users");
        jdbc.execute("""
                create function skip_one() returns trigger language plpgsql as $$
                begin if old.email='cleanup-1@example.org' then return null; end if; return old; end $$
                """);
        jdbc.execute("create trigger skip_one before delete on users for each row execute function skip_one()");
        try {
            assertThatThrownBy(cleanup::clean).isInstanceOf(IllegalStateException.class)
                    .hasMessage("Incomplete verification cleanup");
            assertThat(users.count()).isEqualTo(20);
            assertThat(jdbc.queryForObject("select count(*) from user_roles", Integer.class)).isEqualTo(20);
        } finally {
            jdbc.execute("drop trigger skip_one on users");
            jdbc.execute("drop function skip_one()");
        }
        assertThat(cleanup.clean().users()).isEqualTo(20);
    }

    @Test
    void resendLocksTheExpiredCodeBeforeReplacementAndCleanupSkipsIt() throws Exception {
        UUID id = register().user().id();
        String previous = code();
        Instant expired = requests.findById(id).orElseThrow().getExpiresAt();
        when(clock.instant()).thenReturn(expired);
        var replacing = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        doAnswer(call -> {
            replacing.countDown();
            await(release);
            return call.callRealMethod();
        }).when(codes).generate();
        try (var workers = Executors.newSingleThreadExecutor()) {
            Future<Boolean> resend = workers.submit(() -> verification.resend(id, 0));
            assertThat(replacing.await(10, TimeUnit.SECONDS)).isTrue();
            EmailVerificationCleanup.Result swept;
            try {
                swept = cleanup.clean();
                assertThat(messages).hasSize(1);
            } finally {
                release.countDown();
            }
            assertThat(resend.get(10, TimeUnit.SECONDS)).isTrue();
            assertThat(swept.codes()).isZero();
        }
        assertThat(messages).hasSize(2);
        assertThat(code()).isNotEqualTo(previous);
        var request = requests.findById(id).orElseThrow();
        assertThat(codes.matches(id, code(), request.getCodeHash())).isTrue();
    }

    @Test
    void concurrentResendWaitsForConfirmationAndCannotLeaveARequestForVerifiedUser() throws Exception {
        TokenDTO token = register();
        String valid = code();
        var blocker = new java.util.concurrent.atomic.AtomicInteger();
        CountDownLatch confirmed = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            Future<?> confirm = executor.submit(() -> new TransactionTemplate(manager).executeWithoutResult(status -> {
                verification.confirm(token.user().id(), 0, valid);
                blocker.set(pid(jdbc));
                confirmed.countDown();
                await(release);
            }));
            assertThat(confirmed.await(10, TimeUnit.SECONDS)).isTrue();
            Future<Boolean> resend = executor.submit(() -> verification.resend(token.user().id(), 0));
            try {
                awaitBlocked(jdbc, blocker.get(), resend);
            } finally {
                release.countDown();
            }
            confirm.get(10, TimeUnit.SECONDS);
            assertThat(resend.get(10, TimeUnit.SECONDS)).isFalse();
        }
        assertThat(requests.findById(token.user().id())).isEmpty();
        assertThat(messages).hasSize(1);
    }

    @Test
    void confirmationAfterConcurrentResendCannotConsumeOldCode() throws Exception {
        TokenDTO token = register();
        String old = code();
        var blocker = new java.util.concurrent.atomic.AtomicInteger();
        CountDownLatch replaced = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            Future<?> resend = executor.submit(() -> new TransactionTemplate(manager).executeWithoutResult(status -> {
                verification.resend(token.user().id(), 0);
                blocker.set(pid(jdbc));
                replaced.countDown();
                await(release);
            }));
            assertThat(replaced.await(10, TimeUnit.SECONDS)).isTrue();
            Future<?> confirm = executor.submit(() -> verification.confirm(token.user().id(), 0, old));
            try {
                awaitBlocked(jdbc, blocker.get(), confirm);
            } finally {
                release.countDown();
            }
            resend.get(10, TimeUnit.SECONDS);
            assertThatThrownBy(() -> confirm.get(10, TimeUnit.SECONDS)).isInstanceOf(ExecutionException.class)
                    .hasCauseInstanceOf(ApiException.class);
        }
        assertThat(users.findById(token.user().id()).orElseThrow().isEmailVerified()).isFalse();
        verification.confirm(token.user().id(), 0, code());
        assertThat(requests.findById(token.user().id())).isEmpty();
    }

    @Test
    void cleanupSkipsConfirmationLockThenPreservesTheCommittedVerifiedAccount() throws Exception {
        TokenDTO token = register();
        Instant deadline = users.findById(token.user().id()).orElseThrow().getCreatedAt().plus(Duration.ofHours(24));
        when(clock.instant()).thenReturn(deadline.minusSeconds(1));
        verification.resend(token.user().id(), 0);
        String valid = code();
        CountDownLatch confirmed = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try (var executor = Executors.newSingleThreadExecutor()) {
            Future<?> confirm = executor.submit(() -> new TransactionTemplate(manager).executeWithoutResult(status -> {
                verification.confirm(token.user().id(), 0, valid);
                confirmed.countDown();
                await(release);
            }));
            assertThat(confirmed.await(10, TimeUnit.SECONDS)).isTrue();
            try {
                when(clock.instant()).thenReturn(deadline.plusSeconds(1));
                assertThat(cleanup.clean().users()).isZero();
            } finally {
                release.countDown();
            }
            confirm.get(10, TimeUnit.SECONDS);
        }
        assertThat(cleanup.clean().users()).isZero();
        assertThat(users.findById(token.user().id()).orElseThrow().isEmailVerified()).isTrue();
    }

    @Test
    void cleanupFailureLogsOnlyTypeAndCanRetry(CapturedOutput output) {
        var brokenJdbc = mock(JdbcTemplate.class);
        doThrow(new org.springframework.dao.DataAccessResourceFailureException("PRIVATE_DB_CREDENTIAL"))
                .when(brokenJdbc).update(anyString(), any(Object[].class));
        var broken = new EmailVerificationCleanup(brokenJdbc, manager, settings, clock);
        broken.scheduledCleanup();
        assertThat(output.getAll()).contains("event=VERIFICATION_CLEANUP_FAILED")
                .doesNotContain("PRIVATE_DB_CREDENTIAL");
        assertThat(cleanup.clean()).isEqualTo(new EmailVerificationCleanup.Result(0, 0));
    }

    @Test
    void verificationSqlEnforcesHashLengthLifetimeUniqueUserAndForeignKey() {
        TokenDTO token = register();
        UUID id = token.user().id();
        assertThatThrownBy(
                () -> jdbc.update("update email_verifications set code_hash=? where user_id=?", new byte[31], id))
                        .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        assertThatThrownBy(
                () -> jdbc.update("update email_verifications set expires_at=created_at where user_id=?", id))
                        .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update(
                "update email_verifications set expires_at=created_at + interval '11 minutes' where user_id=?", id))
                        .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc
                .update("insert into email_verifications select * from email_verifications where user_id=?", id))
                        .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        assertThatThrownBy(
                () -> jdbc.update("insert into email_verifications values (?, ?, now(), now() + interval '1 minute')",
                        UUID.randomUUID(), new byte[32]))
                                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
    }

    @Test
    void confirmationRollbackRestoresBothFlagAndCodeAndConcurrentRepeatsAreIdempotent() throws Exception {
        TokenDTO token = register();
        String valid = code();
        new TransactionTemplate(manager).executeWithoutResult(status -> {
            verification.confirm(token.user().id(), 0, valid);
            status.setRollbackOnly();
        });
        assertThat(users.findById(token.user().id()).orElseThrow().isEmailVerified()).isFalse();
        assertThat(requests.findById(token.user().id())).isPresent();
        try (var executor = Executors.newFixedThreadPool(2)) {
            CountDownLatch start = new CountDownLatch(1);
            Runnable confirm = () -> {
                await(start);
                verification.confirm(token.user().id(), 0, valid);
            };
            Future<?> first = executor.submit(confirm);
            Future<?> second = executor.submit(confirm);
            start.countDown();
            first.get(10, TimeUnit.SECONDS);
            second.get(10, TimeUnit.SECONDS);
        }
        assertThat(users.findById(token.user().id()).orElseThrow().isEmailVerified()).isTrue();
        assertThat(users.findById(token.user().id()).orElseThrow().getTokenVersion()).isZero();
        assertThat(requests.findById(token.user().id())).isEmpty();
        assertThat(messages).hasSize(1);
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(10, TimeUnit.SECONDS))
                throw new IllegalStateException("Timeout esperando al test");
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(ex);
        }
    }

    @RestController
    static class BusinessProbe {
        @GetMapping("/_test/verified-business")
        String business() {
            return "ok";
        }
    }
}
