package es.grupo18.urbanpulse.support;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

import org.hibernate.resource.jdbc.spi.StatementInspector;

import static org.assertj.core.api.Assertions.assertThat;

/** Intercala un commit real entre la selección de una página completa y su recuento en Hibernate. */
public final class BeforePageCount implements StatementInspector {
    public static final String PROPERTY =
            "spring.jpa.properties.hibernate.session_factory.statement_inspector=es.grupo18.urbanpulse.support.BeforePageCount";

    private static final ThreadLocal<Runnable> ONCE = new ThreadLocal<>();

    public static <T> T during(Supplier<T> read, Runnable concurrentCommit) {
        var executed = new AtomicBoolean();
        ONCE.set(() -> {
            concurrentCommit.run();
            executed.set(true);
        });
        try {
            var result = read.get();
            assertThat(executed).as("Se produjo el commit entre los dos SELECT").isTrue();
            return result;
        } finally {
            ONCE.remove();
        }
    }

    @Override
    public String inspect(String sql) {
        var hook = ONCE.get();
        if (hook != null && sql.startsWith("select count(")) {
            ONCE.remove();
            hook.run();
        }
        return sql;
    }
}
