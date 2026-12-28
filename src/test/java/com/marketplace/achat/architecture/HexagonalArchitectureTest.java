package com.marketplace.achat.architecture;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifies Hexagonal Architecture dependency rules:
 * 1. Domain layer (com.marketplace.achat.domain.*) has ZERO imports from Spring, JPA, Kafka, Jackson, or Bean Validation.
 * 2. Web controllers (adapter.in.web.*) never depend on persistence repositories or JPA entities.
 */
class HexagonalArchitectureTest {

    private static final List<String> FORBIDDEN_DOMAIN_IMPORTS = List.of(
            "org.springframework.",
            "jakarta.persistence.",
            "jakarta.validation.",
            "org.apache.kafka.",
            "com.fasterxml.jackson.",
            "io.github.resilience4j.",
            "io.micrometer."
    );

    @Test
    void domainLayerMustNotDependOnAnyFramework() throws IOException {
        Path domainRoot = Path.of("src/main/java/com/marketplace/achat/domain");
        assertThat(Files.isDirectory(domainRoot)).isTrue();

        List<String> violations = new ArrayList<>();
        try (Stream<Path> files = Files.walk(domainRoot)) {
            List<Path> javaFiles = files.filter(p -> p.toString().endsWith(".java")).toList();
            assertThat(javaFiles).isNotEmpty();

            for (Path file : javaFiles) {
                List<String> lines = Files.readAllLines(file);
                for (String line : lines) {
                    String trimmed = line.trim();
                    if (trimmed.startsWith("import ")) {
                        for (String forbidden : FORBIDDEN_DOMAIN_IMPORTS) {
                            if (trimmed.contains(forbidden)) {
                                violations.add(file + " -> " + trimmed);
                            }
                        }
                    }
                }
            }
        }
        assertThat(violations).as("Domain layer must be framework-independent").isEmpty();
    }

    @Test
    void webControllersMustNeverDependOnPersistenceLayerOrJpaEntities() throws IOException {
        Path webRoot = Path.of("src/main/java/com/marketplace/achat/adapter/in/web");
        assertThat(Files.isDirectory(webRoot)).isTrue();

        List<String> violations = new ArrayList<>();
        try (Stream<Path> files = Files.walk(webRoot)) {
            List<Path> javaFiles = files.filter(p -> p.toString().endsWith(".java")).toList();
            assertThat(javaFiles).isNotEmpty();

            for (Path file : javaFiles) {
                for (String line : Files.readAllLines(file)) {
                    String trimmed = line.trim();
                    if (trimmed.startsWith("import ") && trimmed.contains(".adapter.out.persistence.")) {
                        violations.add(file + " -> " + trimmed);
                    }
                }
            }
        }
        assertThat(violations).as("Controllers must call application use cases, never repositories or JPA entities").isEmpty();
    }
}
