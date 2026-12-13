package com.example.retailstore.performance;

import ch.martinelli.oss.testcontainers.mailpit.MailpitContainer;
import com.example.retailstore.security.SmtpEmailSender;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/** Starts fresh infrastructure containers for the isolated performance environment. */
@TestConfiguration(proxyBeanMethods = false)
class PerformanceContainersConfig {

    @Bean
    @Primary
    PerformanceMailAudit performanceMailAudit(SmtpEmailSender sender) {
        return new PerformanceMailAudit(sender);
    }

    @Bean
    @ServiceConnection
    PostgreSQLContainer postgres() {
        return new PostgreSQLContainer(DockerImageName.parse("postgres:19-alpine"))
                .withCommand("postgres", "-c", "max_connections=200")
                .withDatabaseName("retailstore_performance")
                .withUsername("performance")
                .withPassword("performance");
    }

    @Bean
    @ServiceConnection
    MailpitContainer mailpit() {
        return new MailpitContainer("axllent/mailpit:v1.35");
    }
}
