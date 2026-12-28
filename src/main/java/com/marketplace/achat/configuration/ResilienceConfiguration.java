package com.marketplace.achat.configuration;

import io.github.resilience4j.bulkhead.BulkheadConfig;
import io.github.resilience4j.bulkhead.BulkheadRegistry;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.micrometer.tagged.TaggedBulkheadMetrics;
import io.github.resilience4j.micrometer.tagged.TaggedCircuitBreakerMetrics;
import io.github.resilience4j.micrometer.tagged.TaggedRetryMetrics;
import io.github.resilience4j.retry.RetryConfig;
import io.github.resilience4j.retry.RetryRegistry;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

/**
 * Explicit Resilience4j registries bound to Micrometer metrics.
 * Policies:
 * - CircuitBreaker: opens when 50% of calls fail across a sliding window, failing fast to protect Achat threads.
 * - Bulkhead: isolates concurrency per downstream context so one slow service cannot starve checkout capacity.
 * - Retry: bounded exponential/fixed retry used ONLY for idempotent read/quote/tax calls (never blind payment retries).
 */
@Configuration
public class ResilienceConfiguration {

    @Bean
    public CircuitBreakerRegistry circuitBreakerRegistry(
            MeterRegistry meterRegistry,
            @Value("${achat.resilience.circuit-breaker.sliding-window-size:10}") int slidingWindowSize,
            @Value("${achat.resilience.circuit-breaker.minimum-calls:5}") int minimumCalls,
            @Value("${achat.resilience.circuit-breaker.failure-rate-threshold:50}") float failureRateThreshold,
            @Value("${achat.resilience.circuit-breaker.wait-open-ms:15000}") long waitOpenMs
    ) {
        CircuitBreakerConfig config = CircuitBreakerConfig.custom()
                .slidingWindowSize(slidingWindowSize)
                .minimumNumberOfCalls(minimumCalls)
                .failureRateThreshold(failureRateThreshold)
                .waitDurationInOpenState(Duration.ofMillis(waitOpenMs))
                .permittedNumberOfCallsInHalfOpenState(2)
                .build();
        CircuitBreakerRegistry registry = CircuitBreakerRegistry.of(config);
        TaggedCircuitBreakerMetrics.ofCircuitBreakerRegistry(registry).bindTo(meterRegistry);
        return registry;
    }

    @Bean
    public RetryRegistry retryRegistry(
            MeterRegistry meterRegistry,
            @Value("${achat.resilience.retry.max-attempts:3}") int maxAttempts,
            @Value("${achat.resilience.retry.wait-ms:200}") long waitMs
    ) {
        RetryConfig config = RetryConfig.custom()
                .maxAttempts(maxAttempts)
                .waitDuration(Duration.ofMillis(waitMs))
                .build();
        RetryRegistry registry = RetryRegistry.of(config);
        TaggedRetryMetrics.ofRetryRegistry(registry).bindTo(meterRegistry);
        return registry;
    }

    @Bean
    public BulkheadRegistry bulkheadRegistry(
            MeterRegistry meterRegistry,
            @Value("${achat.resilience.bulkhead.max-concurrent-calls:20}") int maxConcurrentCalls,
            @Value("${achat.resilience.bulkhead.max-wait-ms:500}") long maxWaitMs
    ) {
        BulkheadConfig config = BulkheadConfig.custom()
                .maxConcurrentCalls(maxConcurrentCalls)
                .maxWaitDuration(Duration.ofMillis(maxWaitMs))
                .build();
        BulkheadRegistry registry = BulkheadRegistry.of(config);
        TaggedBulkheadMetrics.ofBulkheadRegistry(registry).bindTo(meterRegistry);
        return registry;
    }
}
