package com.hrp.platform.common;

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

import javax.sql.DataSource;
import java.io.File;
import java.io.IOException;

/**
 * Local-development convenience only: runs a real PostgreSQL server in-process so the application
 * can be started without Docker or a PostgreSQL installation. Enabled by {@code hrp.embedded-db.enabled}
 * (set in the {@code local} profile). Production deployments use {@code spring.datasource.*}.
 */
@Configuration
@ConditionalOnProperty(prefix = "hrp.embedded-db", name = "enabled", havingValue = "true")
public class EmbeddedDatabaseConfig {

    private static final Logger log = LoggerFactory.getLogger(EmbeddedDatabaseConfig.class);

    @Bean(destroyMethod = "close")
    public EmbeddedPostgres embeddedPostgres(@Value("${hrp.embedded-db.port:54329}") int port,
                                             @Value("${hrp.embedded-db.data-dir:}") String dataDir) throws IOException {
        EmbeddedPostgres.Builder b = EmbeddedPostgres.builder();
        if (port > 0) b.setPort(port);
        if (dataDir != null && !dataDir.isBlank()) {
            File dir = new File(dataDir).getAbsoluteFile();
            b.setDataDirectory(dir).setCleanDataDirectory(false);
            log.warn("Starting EMBEDDED PostgreSQL on port {} with data directory {} (local development only)", port, dir);
        } else {
            log.info("Starting throwaway EMBEDDED PostgreSQL (tests)");
        }
        return b.start();
    }

    @Bean
    @Primary
    public DataSource dataSource(EmbeddedPostgres postgres) {
        return postgres.getPostgresDatabase();
    }
}
