package com.abdelrahman.orchestrator;

import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;

import com.abdelrahman.orchestrator.config.OrchestratorProperties;
import com.abdelrahman.orchestrator.domain.PaymentCurrency;

@SpringBootTest
public abstract class OrchestratorDatabaseSetup {

    static final String EGP_FEE_ACCOUNT = "00000000-0000-0000-0000-000000000002";
    static final String USD_FEE_ACCOUNT = "00000000-0000-0000-0000-000000000004";

    static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:16")
            .withInitScript("postgres/init.sql");

    static {
        postgres.start();
    }

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", () -> "orchestrator_service");
        registry.add("spring.datasource.password", () -> "orchestrator_pass");

        registry.add("spring.flyway.url", postgres::getJdbcUrl);
        registry.add("spring.flyway.user", () -> "flyway_user");
        registry.add("spring.flyway.password", () -> "flyway_pass");

        registry.add("orchestrator.fee.accounts.EGP", () -> EGP_FEE_ACCOUNT);
        registry.add("orchestrator.fee.accounts.USD", () -> USD_FEE_ACCOUNT);
    }

    @Autowired
    protected JdbcTemplate jdbcTemplate;

    @Autowired
    protected OrchestratorProperties properties;

    protected UUID feeAccountId(PaymentCurrency currency) {
        return properties.fee().accounts().get(currency);
    }
}
