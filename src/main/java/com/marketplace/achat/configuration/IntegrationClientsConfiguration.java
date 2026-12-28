package com.marketplace.achat.configuration;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.time.Duration;

/**
 * Configures dedicated {@link RestClient} instances per external bounded context with explicit
 * connect and read timeouts so no outbound HTTP call can hang indefinitely.
 */
@Configuration
public class IntegrationClientsConfiguration {

    @Bean("articleRestClient")
    public RestClient articleRestClient(
            @Value("${achat.integrations.article.base-url:http://localhost:8081}") String baseUrl,
            @Value("${achat.integrations.article.connect-timeout-ms:1500}") int connectTimeoutMs,
            @Value("${achat.integrations.article.read-timeout-ms:2000}") int readTimeoutMs
    ) {
        return buildClient(baseUrl, connectTimeoutMs, readTimeoutMs);
    }

    @Bean("venteRestClient")
    public RestClient venteRestClient(
            @Value("${achat.integrations.vente.base-url:http://localhost:8082}") String baseUrl,
            @Value("${achat.integrations.vente.connect-timeout-ms:1500}") int connectTimeoutMs,
            @Value("${achat.integrations.vente.read-timeout-ms:2000}") int readTimeoutMs
    ) {
        return buildClient(baseUrl, connectTimeoutMs, readTimeoutMs);
    }

    @Bean("comptabiliteRestClient")
    public RestClient comptabiliteRestClient(
            @Value("${achat.integrations.comptabilite.base-url:http://localhost:8083}") String baseUrl,
            @Value("${achat.integrations.comptabilite.connect-timeout-ms:1500}") int connectTimeoutMs,
            @Value("${achat.integrations.comptabilite.read-timeout-ms:2000}") int readTimeoutMs
    ) {
        return buildClient(baseUrl, connectTimeoutMs, readTimeoutMs);
    }

    @Bean("inventoryRestClient")
    public RestClient inventoryRestClient(
            @Value("${achat.integrations.inventory.base-url:http://localhost:8084}") String baseUrl,
            @Value("${achat.integrations.inventory.connect-timeout-ms:1500}") int connectTimeoutMs,
            @Value("${achat.integrations.inventory.read-timeout-ms:3000}") int readTimeoutMs
    ) {
        return buildClient(baseUrl, connectTimeoutMs, readTimeoutMs);
    }

    @Bean("paiementRestClient")
    public RestClient paiementRestClient(
            @Value("${achat.integrations.paiement.base-url:http://localhost:8085}") String baseUrl,
            @Value("${achat.integrations.paiement.connect-timeout-ms:1500}") int connectTimeoutMs,
            @Value("${achat.integrations.paiement.read-timeout-ms:4000}") int readTimeoutMs
    ) {
        return buildClient(baseUrl, connectTimeoutMs, readTimeoutMs);
    }

    @Bean("livraisonRestClient")
    public RestClient livraisonRestClient(
            @Value("${achat.integrations.livraison.base-url:http://localhost:8086}") String baseUrl,
            @Value("${achat.integrations.livraison.connect-timeout-ms:1500}") int connectTimeoutMs,
            @Value("${achat.integrations.livraison.read-timeout-ms:3000}") int readTimeoutMs
    ) {
        return buildClient(baseUrl, connectTimeoutMs, readTimeoutMs);
    }

    public static RestClient buildClient(String baseUrl, int connectTimeoutMs, int readTimeoutMs) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofMillis(connectTimeoutMs));
        factory.setReadTimeout(Duration.ofMillis(readTimeoutMs));
        return RestClient.builder()
                .baseUrl(baseUrl)
                .requestFactory(factory)
                .build();
    }
}
