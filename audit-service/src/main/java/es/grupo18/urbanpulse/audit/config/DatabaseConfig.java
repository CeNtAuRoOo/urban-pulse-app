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
    @Bean @Primary @ConfigurationProperties("audit.database")
    public HikariDataSource auditDataSource() { return new HikariDataSource(); }

    @Bean
    public NamedParameterJdbcTemplate auditJdbc(@Qualifier("auditDataSource") DataSource source) {
        return new NamedParameterJdbcTemplate(source);
    }

    @Bean @Primary
    public JdbcTransactionManager auditTransactions(@Qualifier("auditDataSource") DataSource source) {
        return new JdbcTransactionManager(source);
    }

}
