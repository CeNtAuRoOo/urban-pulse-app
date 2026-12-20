package es.grupo18.urbanpulse.support;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.hibernate.resource.jdbc.spi.StatementInspector;

/** SQL generado en el hilo que ejerce el listado, sin valores de parámetros ni registro de credenciales. */
public final class PageStatements implements StatementInspector {
    public static final String PROPERTY =
            "spring.jpa.properties.hibernate.session_factory.statement_inspector=es.grupo18.urbanpulse.support.PageStatements";
    private static final ThreadLocal<List<String>> CURRENT = new ThreadLocal<>();

    public static List<String> collect(Runnable operation) {
        List<String> sql = new ArrayList<>();
        CURRENT.set(sql);
        try {
            operation.run();
            return sql;
        } finally {
            CURRENT.remove();
        }
    }

    @Override
    public String inspect(String sql) {
        List<String> statements = CURRENT.get();
        if (statements != null) statements.add(sql.toLowerCase(Locale.ROOT));
        return sql;
    }
}
