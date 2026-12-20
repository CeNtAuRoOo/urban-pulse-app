package es.grupo18.urbanpulse.support;

import java.sql.SQLException;
import java.time.Duration;
import java.util.concurrent.Future;
import java.util.function.Consumer;

import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/** Observaciones directas de las sesiones y errores de PostgreSQL en el contenedor de cada prueba. */
public final class PostgresAssertions {
    private PostgresAssertions() { }

    public static int pid(JdbcTemplate jdbc) {
        return jdbc.queryForObject("select pg_backend_pid()", Integer.class);
    }

    /** Incluye esperas indirectas en la cola del mismo bloqueo de fila. */
    public static void awaitBlocked(JdbcTemplate jdbc, int holder, Future<?>... waiting) {
        await().pollInSameThread().pollInterval(Duration.ofMillis(25)).atMost(Duration.ofSeconds(6)).until(() -> {
            for (var writer : waiting) {
                if (writer.isDone()) throw new IllegalStateException("El escritor terminó sin esperar al PID " + holder);
            }
            return jdbc.queryForObject("""
                    with recursive chain(pid) as (
                        select ?::int
                        union
                        select l.pid from pg_locks l join chain c on c.pid=any(pg_blocking_pids(l.pid))
                        where not l.granted
                    )
                    select count(*) - 1 from chain
                    """, Integer.class, holder) == waiting.length;
        });
    }

    /** Distingue la restricción o el disparador esperado de cualquier rechazo anterior. */
    public static Consumer<Throwable> sqlFailure(String state, String marker) {
        return error -> {
            for (Throwable cause = error; cause != null; cause = cause.getCause()) {
                if (cause instanceof SQLException sql && state.equals(sql.getSQLState())
                        && sql.getMessage().contains(marker)) return;
            }
            assertThat(error).as("Falta SQLSTATE %s en %s", state, marker).hasStackTraceContaining(marker);
            throw new AssertionError("Falta SQLSTATE " + state, error);
        };
    }
}
