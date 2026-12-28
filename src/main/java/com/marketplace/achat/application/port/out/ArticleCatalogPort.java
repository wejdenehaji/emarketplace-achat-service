package com.marketplace.achat.application.port.out;

import com.marketplace.achat.domain.shared.ProductId;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;

/**
 * Output port for the Article bounded context (upstream product catalogue owner).
 */
public interface ArticleCatalogPort {

    record ProductCatalogInfo(
            ProductId productId,
            String name,
            String description,
            String taxCategory,
            boolean activeAndPurchasable
    ) {}

    Optional<ProductCatalogInfo> findProduct(ProductId productId);

    Map<ProductId, ProductCatalogInfo> findProducts(Collection<ProductId> productIds);
}
