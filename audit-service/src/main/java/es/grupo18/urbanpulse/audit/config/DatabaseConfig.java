package es.grupo18.urbanpulse.audit.config;

import javax.sql.DataSource;
import com.zaxxer.hikari.HikariDataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.support.JdbcTransactionManager;

/** Único pool ordinario: base propia de auditoría. Flyway usa credenciales de migración separadas. */
@Configuration
public class DatabaseConfig {
    /**
     * {@return pool ordinario de auditoría, separado del usuario de migraciones}
     */
    @Bean @Primary @ConfigurationProperties("audit.database")
    public HikariDataSource auditDataSource() { return new HikariDataSource(); }

    /**
     * Prepara el acceso parametrizado sobre la base propia.
     *
     * @param source conexiones de ejecución
     * @return cliente JDBC de las lecturas e inserciones
     */
    @Bean
    public NamedParameterJdbcTemplate auditJdbc(@Qualifier("auditDataSource") DataSource source) {
        return new NamedParameterJdbcTemplate(source);
    }

    /**
     * Restringe las transacciones de ingesta a la conexión de auditoría.
     *
     * @param source mismo pool que usa el repositorio de hechos
     * @return gestor para las transacciones locales
     */
    @Bean @Primary
    public JdbcTransactionManager auditTransactions(@Qualifier("auditDataSource") DataSource source) {
        return new JdbcTransactionManager(source);
    }

}
