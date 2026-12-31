package es.grupo18.urbanpulse.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.doAnswer;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.AppenderBase;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import es.grupo18.urbanpulse.shared.mail.EmailSender;
import es.grupo18.urbanpulse.support.PostgisDePruebas;

/** Planificadores reales y confirmación controlada. Sin conexión al broker. */
@SpringBootTest
@Testcontainers
@DirtiesContext
@TestPropertySource(locations = "classpath:application-test.properties", properties = {
        "logging.level.es.grupo18.urbanpulse.SchedulingConfig=DEBUG",
        "audit.publisher.enabled=true", "audit.publisher.poll-delay=60", "audit.publisher.metrics-delay=100",
        "audit.publisher.batch-size=2", "audit.publisher.confirm-timeout=8s",
        "security.email-verification.cleanup-cron=* * * * * *" })
class OutboxSchedulingPostgresIT {
    @Container static final PostgreSQLContainer DB = PostgisDePruebas.nuevo();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", DB::getJdbcUrl);
        r.add("spring.datasource.username", DB::getUsername);
        r.add("spring.datasource.password", DB::getPassword);
    }

    @Autowired JdbcTemplate jdbc;
    @Autowired HikariDataSource pool;
    @MockitoBean EmailSender mail;
    @MockitoBean RabbitTemplate broker;

    @Test
    void blockedConfirmDoesNotRetainAConnectionOrStopMetricsAndCleanup() throws Exception {
        var attempts = new AtomicInteger();
        var waiting = new AtomicReference<CorrelationData>();
        var sent = new CountDownLatch(1);
        var connected = new AtomicReference<Boolean>();
        var worker = new AtomicReference<String>();
        doAnswer(call -> {
            CorrelationData correlation = call.getArgument(3);
            int attempt = attempts.incrementAndGet();
            if (attempt == 1) {
                worker.set(Thread.currentThread().getName());
                connected.set(TransactionSynchronizationManager.isActualTransactionActive());
                waiting.set(correlation);
                sent.countDown();
            } else {
                correlation.getFuture().complete(new CorrelationData.Confirm(attempt != 2, null));
            }
            return null;
        }).when(broker).send(anyString(), anyString(), any(Message.class), any(CorrelationData.class));
        jdbc.update("""
                INSERT INTO audit_outbox(id,schema_version,payload,occurred_at)
                SELECT uuidv7(),2,'{}',now() FROM generate_series(1,5)
                """);
        assertThat(sent.await(5, TimeUnit.SECONDS)).isTrue();
        try {
            assertThat(connected.get()).isFalse();
            await().atMost(Duration.ofSeconds(1)).until(() -> pool.getHikariPoolMXBean().getActiveConnections() == 0);
            verifyMaintenance(worker.get());
            assertThat(attempts.get()).isOne();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM audit_outbox WHERE state='IN_FLIGHT'", Integer.class))
                    .isOne();
        } finally {
            waiting.get().getFuture().complete(new CorrelationData.Confirm(true, null));
        }
        await().atMost(Duration.ofSeconds(5)).until(() -> jdbc.queryForObject(
                "SELECT count(*) FROM audit_outbox WHERE state='PUBLISHED'", Integer.class) == 5);
        assertThat(attempts.get()).isEqualTo(6);
    }

    private void verifyMaintenance(String publisher) throws InterruptedException {
        // El scheduler ya está activo. Observar los resultados evita reconfigurar spies durante llamadas reales.
        var samples = new CountDownLatch(3);
        var observer = new AtomicReference<String>();
        var appender = new AppenderBase<ILoggingEvent>() {
            @Override
            protected void append(ILoggingEvent event) {
                if (event.getKeyValuePairs() != null
                        && event.getKeyValuePairs().stream().anyMatch(k -> k.key.equals("event") && k.value.equals("AUDIT_OUTBOX"))
                        && event.getKeyValuePairs().stream().anyMatch(k -> k.key.equals("enabled") && k.value.equals(true))
                        && event.getKeyValuePairs().stream().anyMatch(k -> k.key.equals("pending") && k.value.equals(5L))) {
                    observer.set(event.getThreadName());
                    samples.countDown();
                }
            }
        };
        Logger logger = (Logger) LoggerFactory.getLogger("es.grupo18.urbanpulse.SchedulingConfig");
        appender.start();
        logger.addAppender(appender);
        try {
            assertThat(jdbc.update("""
                    insert into users(id,display_name,email,password_hash,created_at,updated_at)
                    values(uuidv7(),'User','cleanup@example.org',repeat('x',60),now()-interval '25 hours',now())
                    """)).isOne();
            assertThat(samples.await(2, TimeUnit.SECONDS)).as("Muestras durante el envío").isTrue();
            assertThat(observer.get()).startsWith("maintenance-").isNotEqualTo(publisher);
            await().atMost(Duration.ofSeconds(2)).until(() -> jdbc.queryForObject(
                    "SELECT count(*) FROM users WHERE email='cleanup@example.org'", Integer.class) == 0);
        } finally {
            logger.detachAppender(appender);
            appender.stop();
        }
    }
}
