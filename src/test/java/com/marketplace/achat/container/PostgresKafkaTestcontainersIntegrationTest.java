package com.marketplace.achat.container;

import com.marketplace.achat.application.port.out.OrderRepositoryPort;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.DockerImageName;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Full real-infrastructure integration test against PostgreSQL 16 + Apache Kafka containers.
 * Automatically executes whenever a local Docker daemon is running and skips cleanly otherwise.
 */
@SpringBootTest
@Testcontainers(disabledWithoutDocker = true)
class PostgresKafkaTestcontainersIntegrationTest {

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>(DockerImageName.parse("postgres:16-alpine"))
            .withDatabaseName("achat_test_db")
            .withUsername("achat_user")
            .withPassword("achat_pass");

    @Container
    static KafkaContainer kafka = new KafkaContainer(DockerImageName.parse("apache/kafka:3.8.0"));

    @DynamicPropertySource
    static void registerContainerProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
        registry.add("spring.kafka.bootstrap-servers", kafka::getBootstrapServers);
        registry.add("achat.outbox.enabled", () -> "false");
        registry.add("achat.jobs.enabled", () -> "false");
    }

    @Autowired
    private OrderRepositoryPort orderRepository;

    @Test
    void contextLoadsAndFlywayMigratesCleanlyOnRealPostgreSQL16AndKafka() {
        assertThat(postgres.isRunning()).isTrue();
        assertThat(kafka.isRunning()).isTrue();
        assertThat(orderRepository.countPendingSagaOrders()).isZero();
    }
}
