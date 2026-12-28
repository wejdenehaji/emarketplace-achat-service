package com.marketplace.achat.adapter.out.article;

import com.marketplace.achat.application.exception.ExternalDependencyException;
import com.marketplace.achat.application.port.out.ArticleCatalogPort;
import com.marketplace.achat.domain.shared.ProductId;
import io.github.resilience4j.bulkhead.Bulkhead;
import io.github.resilience4j.bulkhead.BulkheadRegistry;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.retry.Retry;
import io.github.resilience4j.retry.RetryRegistry;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * HTTP Anticorruption Layer (ACL) adapter for the external Article bounded context.
 * Protected by Resilience4j CircuitBreaker, Bulkhead, and bounded Retry (safe read-only query).
 */
@Component
@ConditionalOnProperty(name = "achat.integrations.article.mode", havingValue = "http")
public class HttpArticleCatalogAdapter implements ArticleCatalogPort {

    private final RestClient restClient;
    private final CircuitBreaker circuitBreaker;
    private final Retry retry;
    private final Bulkhead bulkhead;

    public HttpArticleCatalogAdapter(
            @Qualifier("articleRestClient") RestClient restClient,
            CircuitBreakerRegistry circuitBreakerRegistry,
            RetryRegistry retryRegistry,
            BulkheadRegistry bulkheadRegistry
    ) {
        this.restClient = restClient;
        this.circuitBreaker = circuitBreakerRegistry.circuitBreaker("article");
        this.retry = retryRegistry.retry("article");
        this.bulkhead = bulkheadRegistry.bulkhead("article");
    }

    @Override
    public Optional<ProductCatalogInfo> findProduct(ProductId productId) {
        Supplier<Optional<ProductCatalogInfo>> supplier = () -> {
            try {
                ExternalArticleDto dto = restClient.get()
                        .uri("/api/v1/products/{id}", productId.value())
                        .header("X-Correlation-Id", currentCorrelationId())
                        .retrieve()
                        .body(ExternalArticleDto.class);
                return dto == null ? Optional.empty() : Optional.of(toDomain(dto));
            } catch (HttpClientErrorException ex) {
                if (ex.getStatusCode() == HttpStatus.NOT_FOUND) {
                    return Optional.empty();
                }
                throw ex;
            }
        };
        return executeProtected(supplier);
    }

    @Override
    public Map<ProductId, ProductCatalogInfo> findProducts(Collection<ProductId> productIds) {
        if (productIds == null || productIds.isEmpty()) {
            return Map.of();
        }
        List<String> ids = productIds.stream().map(ProductId::value).distinct().toList();
        Supplier<Map<ProductId, ProductCatalogInfo>> supplier = () -> {
            List<ExternalArticleDto> dtos = restClient.post()
                    .uri("/api/v1/products/batch-lookup")
                    .header("X-Correlation-Id", currentCorrelationId())
                    .body(Map.of("productIds", ids))
                    .retrieve()
                    .body(new ParameterizedTypeReference<>() {});
            Map<ProductId, ProductCatalogInfo> result = new LinkedHashMap<>();
            if (dtos != null) {
                for (ExternalArticleDto dto : dtos) {
                    ProductCatalogInfo info = toDomain(dto);
                    result.put(info.productId(), info);
                }
            }
            return result;
        };
        return executeProtected(supplier);
    }

    private <T> T executeProtected(Supplier<T> supplier) {
        Supplier<T> decorated = Bulkhead.decorateSupplier(bulkhead,
                CircuitBreaker.decorateSupplier(circuitBreaker,
                        Retry.decorateSupplier(retry, supplier)));
        try {
            return decorated.get();
        } catch (RuntimeException ex) {
            throw new ExternalDependencyException("Article", "Article catalog service unavailable: " + ex.getMessage(), ex);
        }
    }

    private ProductCatalogInfo toDomain(ExternalArticleDto dto) {
        boolean purchasable = "ACTIVE".equalsIgnoreCase(dto.status()) && dto.purchasable();
        return new ProductCatalogInfo(
                ProductId.of(dto.productId()),
                dto.name(),
                dto.description() != null ? dto.description() : "",
                dto.taxCategory() != null ? dto.taxCategory() : "STANDARD",
                purchasable
        );
    }

    private String currentCorrelationId() {
        String cid = MDC.get("correlationId");
        return cid != null ? cid : "";
    }

    public record ExternalArticleDto(
            String productId,
            String name,
            String description,
            String taxCategory,
            String status,
            boolean purchasable
    ) {}
}
