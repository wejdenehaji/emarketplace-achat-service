package com.marketplace.achat.adapter.out.article;

import com.marketplace.achat.application.port.out.ArticleCatalogPort;
import com.marketplace.achat.domain.shared.ProductId;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * SIMULATED LOCAL STUB ADAPTER for the external Article bounded context.
 * Active only when achat.integrations.article.mode=simulated.
 * Never represents a real Article microservice integration.
 */
@Component
@ConditionalOnProperty(name = "achat.integrations.article.mode", havingValue = "simulated", matchIfMissing = true)
public class SimulatedArticleCatalogStubAdapter implements ArticleCatalogPort {

    private static final Logger log = LoggerFactory.getLogger(SimulatedArticleCatalogStubAdapter.class);

    public static final String PROD_LAPTOP = "PROD-LAPTOP-001";
    public static final String PROD_MOUSE = "PROD-MOUSE-002";
    public static final String PROD_BOOK = "PROD-BOOK-003";
    public static final String PROD_DISCONTINUED = "PROD-DISCONTINUED-999";
    public static final String PROD_OUT_OF_STOCK = "PROD-OUT-OF-STOCK-404";
    public static final String PROD_EXPIRED_QUOTE = "PROD-EXPIRED-QUOTE-408";

    private final Map<ProductId, ProductCatalogInfo> catalog = new ConcurrentHashMap<>();

    public SimulatedArticleCatalogStubAdapter() {
        resetDefaults();
        log.warn("[SIMULATED-STUB] ArticleCatalogPort running in SIMULATED local stub mode (not a live Article microservice)");
    }

    public final void resetDefaults() {
        catalog.clear();
        register(PROD_LAPTOP, "Ultrabook Pro 14", "14-inch business laptop 16GB RAM", "STANDARD", true);
        register(PROD_MOUSE, "Ergonomic Wireless Mouse", "Bluetooth precision mouse", "STANDARD", true);
        register(PROD_BOOK, "Domain-Driven Design Handbook", "Software architecture paperback", "REDUCED_BOOKS", true);
        register(PROD_DISCONTINUED, "Legacy Tablet 2019 (Discontinued)", "No longer sold", "STANDARD", false);
        register(PROD_OUT_OF_STOCK, "Limited Collector Keyboard", "Currently out of stock in Inventory stub", "STANDARD", true);
        register(PROD_EXPIRED_QUOTE, "Flash Deal Monitor", "Triggers expired quote simulation in Vente stub", "STANDARD", true);
    }

    public void register(String id, String name, String description, String taxCategory, boolean purchasable) {
        ProductId pid = ProductId.of(id);
        catalog.put(pid, new ProductCatalogInfo(pid, name, description, taxCategory, purchasable));
    }

    public void setPurchasable(String id, boolean purchasable) {
        ProductId pid = ProductId.of(id);
        ProductCatalogInfo existing = catalog.get(pid);
        if (existing != null) {
            catalog.put(pid, new ProductCatalogInfo(
                    existing.productId(), existing.name(), existing.description(), existing.taxCategory(), purchasable));
        }
    }

    @Override
    public Optional<ProductCatalogInfo> findProduct(ProductId productId) {
        return Optional.ofNullable(catalog.get(productId));
    }

    @Override
    public Map<ProductId, ProductCatalogInfo> findProducts(Collection<ProductId> productIds) {
        Map<ProductId, ProductCatalogInfo> result = new LinkedHashMap<>();
        for (ProductId id : productIds) {
            ProductCatalogInfo info = catalog.get(id);
            if (info != null) {
                result.put(id, info);
            }
        }
        return result;
    }
}
