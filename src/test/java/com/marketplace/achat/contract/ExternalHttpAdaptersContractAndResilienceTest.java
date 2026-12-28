package com.marketplace.achat.contract;

import com.marketplace.achat.adapter.out.article.HttpArticleCatalogAdapter;
import com.marketplace.achat.adapter.out.comptabilite.HttpComptabiliteTaxAdapter;
import com.marketplace.achat.adapter.out.inventory.HttpInventoryReservationAdapter;
import com.marketplace.achat.adapter.out.livraison.HttpLivraisonFulfilmentAdapter;
import com.marketplace.achat.adapter.out.paiement.HttpPaiementAdapter;
import com.marketplace.achat.adapter.out.vente.HttpVentePricingAdapter;
import com.marketplace.achat.application.exception.ExternalDependencyException;
import com.marketplace.achat.application.port.out.ArticleCatalogPort;
import com.marketplace.achat.application.port.out.ComptabiliteTaxPort;
import com.marketplace.achat.application.port.out.InventoryReservationPort;
import com.marketplace.achat.application.port.out.LivraisonFulfilmentPort;
import com.marketplace.achat.application.port.out.PaiementPort;
import com.marketplace.achat.application.port.out.VentePricingPort;
import com.marketplace.achat.configuration.IntegrationClientsConfiguration;
import com.marketplace.achat.domain.order.AddressSnapshot;
import com.marketplace.achat.domain.order.BuyerSnapshot;
import com.marketplace.achat.domain.order.OrderId;
import com.marketplace.achat.domain.order.OrderLine;
import com.marketplace.achat.domain.order.PriceSnapshot;
import com.marketplace.achat.domain.order.TaxSnapshot;
import com.marketplace.achat.domain.shared.Money;
import com.marketplace.achat.domain.shared.ProductId;
import com.marketplace.achat.domain.shared.Quantity;
import com.sun.net.httpserver.HttpServer;
import io.github.resilience4j.bulkhead.BulkheadRegistry;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.retry.RetryConfig;
import io.github.resilience4j.retry.RetryRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Currency;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Contract & Resilience tests for ALL 6 real HTTP Anticorruption Layer (ACL) adapters against a live
 * embedded JDK HttpServer: verifies payload mapping, real socket read timeout -> PENDING_OR_UNKNOWN,
 * and Resilience4j CircuitBreaker opening on consecutive 500s.
 */
class ExternalHttpAdaptersContractAndResilienceTest {

    private HttpServer server;
    private String baseUrl;
    private CircuitBreakerRegistry cbRegistry;
    private RetryRegistry retryRegistry;
    private BulkheadRegistry bulkheadRegistry;

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();

        cbRegistry = CircuitBreakerRegistry.of(CircuitBreakerConfig.custom()
                .slidingWindowSize(4)
                .minimumNumberOfCalls(4)
                .failureRateThreshold(50f)
                .waitDurationInOpenState(Duration.ofSeconds(30))
                .build());
        retryRegistry = RetryRegistry.of(RetryConfig.custom()
                .maxAttempts(2)
                .waitDuration(Duration.ofMillis(20))
                .build());
        bulkheadRegistry = BulkheadRegistry.ofDefaults();
    }

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void articleVenteComptabiliteAndLivraisonHttpContractsMapThroughAclCleanly() {
        registerJson("/api/v1/products/batch-lookup", 200, """
                [{"productId":"P-1","name":"Mechanical Keyboard","description":"Tactile","taxCategory":"STANDARD","status":"ACTIVE","purchasable":true}]
                """);
        registerJson("/price-quotes", 200, """
                {"quoteId":"Q-HTTP-1","currency":"EUR","lines":[{"productId":"P-1","unitPrice":80.00,"discountAmount":8.00}],"deliveryCharge":4.00,"expiresAt":"2030-01-01T00:00:00Z"}
                """);
        registerJson("/tax-calculations", 200, """
                {"calculationRef":"TAX-HTTP-1","roundingPolicy":"HALF_UP","lines":[{"productId":"P-1","taxRate":0.2000,"taxAmount":14.40}]}
                """);
        registerJson("/fulfilment-orders", 201, """
                {"fulfilmentRef":"SHIP-HTTP-1","status":"ACCEPTED"}
                """);

        RestClient client = IntegrationClientsConfiguration.buildClient(baseUrl, 1000, 1500);

        HttpArticleCatalogAdapter articleAdapter = new HttpArticleCatalogAdapter(client, cbRegistry, retryRegistry, bulkheadRegistry);
        Map<ProductId, ArticleCatalogPort.ProductCatalogInfo> catalog = articleAdapter.findProducts(List.of(ProductId.of("P-1")));
        assertThat(catalog.get(ProductId.of("P-1")).activeAndPurchasable()).isTrue();
        assertThat(catalog.get(ProductId.of("P-1")).name()).isEqualTo("Mechanical Keyboard");

        HttpVentePricingAdapter venteAdapter = new HttpVentePricingAdapter(client, cbRegistry, retryRegistry, bulkheadRegistry);
        VentePricingPort.PriceQuoteResult quote = venteAdapter.requestQuote(new VentePricingPort.PriceQuoteRequest(
                List.of(new VentePricingPort.QuoteLineRequest(ProductId.of("P-1"), Quantity.of(1))), null, null));
        assertThat(quote.quoteId()).isEqualTo("Q-HTTP-1");
        assertThat(quote.linePrices().get(ProductId.of("P-1")).unitPrice()).isEqualTo(Money.of("80.00", "EUR"));

        HttpComptabiliteTaxAdapter taxAdapter = new HttpComptabiliteTaxAdapter(client, cbRegistry, retryRegistry, bulkheadRegistry);
        ComptabiliteTaxPort.TaxCalculationResult tax = taxAdapter.calculateTaxes(new ComptabiliteTaxPort.TaxCalculationRequest(
                new AddressSnapshot("1 Rue", "Paris", "75001", "FR"),
                Currency.getInstance("EUR"),
                List.of(new ComptabiliteTaxPort.TaxableLineInput(ProductId.of("P-1"), "STANDARD", Money.of("72.00", "EUR")))));
        assertThat(tax.calculationRef()).isEqualTo("TAX-HTTP-1");
        assertThat(tax.lineTaxes().get(ProductId.of("P-1")).taxAmount()).isEqualTo(Money.of("14.40", "EUR"));

        HttpLivraisonFulfilmentAdapter livraisonAdapter = new HttpLivraisonFulfilmentAdapter(client, cbRegistry, bulkheadRegistry);
        OrderLine line = OrderLine.create(ProductId.of("P-1"), "Mechanical Keyboard", "Tactile", Quantity.of(1),
                new PriceSnapshot("Q-HTTP-1", Money.of("80.00", "EUR"), Money.of("8.00", "EUR")),
                new TaxSnapshot("TAX-HTTP-1", new BigDecimal("0.2000"), Money.of("14.40", "EUR")));
        LivraisonFulfilmentPort.FulfilmentHandoffResult handoff = livraisonAdapter.handoffOrder(
                new LivraisonFulfilmentPort.FulfilmentHandoffCommand(
                        "ship-1", OrderId.newId(), "corr-1",
                        new BuyerSnapshot("Lina", "lina@example.com", "+33600000000"),
                        new AddressSnapshot("1 Rue", "Paris", "75001", "FR"),
                        List.of(line)));
        assertThat(handoff.outcome()).isEqualTo(LivraisonFulfilmentPort.HandoffOutcome.ACCEPTED);
        assertThat(handoff.fulfilmentRef()).isEqualTo("SHIP-HTTP-1");
    }

    @Test
    void paiementAndInventorySocketReadTimeoutsMapToPendingOrUnknownAndSupportStatusReconciliation() {
        // Simulate a slow Paiement endpoint that exceeds the 250ms read timeout
        server.createContext("/payment-authorizations", exchange -> {
            if ("POST".equals(exchange.getRequestMethod())) {
                try {
                    Thread.sleep(600);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
                sendJson(exchange, 200, "{\"paymentId\":\"PAY-LATE\",\"status\":\"AUTHORIZED\"}");
            } else {
                sendJson(exchange, 200, "{\"paymentId\":\"PAY-LATE\",\"status\":\"AUTHORIZED\"}");
            }
        });

        server.createContext("/reservations", exchange -> {
            if ("POST".equals(exchange.getRequestMethod())) {
                try {
                    Thread.sleep(600);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
                sendJson(exchange, 200, "{\"reservationId\":\"RES-LATE\",\"status\":\"RESERVED\"}");
            } else {
                sendJson(exchange, 200, "{\"reservationId\":\"RES-LATE\",\"status\":\"RESERVED\"}");
            }
        });

        RestClient tightTimeoutClient = IntegrationClientsConfiguration.buildClient(baseUrl, 500, 200);
        HttpPaiementAdapter paiementAdapter = new HttpPaiementAdapter(tightTimeoutClient, cbRegistry, bulkheadRegistry);
        HttpInventoryReservationAdapter inventoryAdapter = new HttpInventoryReservationAdapter(tightTimeoutClient, cbRegistry, bulkheadRegistry);

        PaiementPort.PaymentAttemptResult payAttempt = paiementAdapter.authorizePayment(
                new PaiementPort.PaymentAuthorizationCommand(
                        "pay-auth-1", OrderId.newId(), "corr-t", Money.of("50.00", "EUR"), "pm_tok_ok", "pay-auth-1"));
        assertThat(payAttempt.outcome()).isEqualTo(PaiementPort.AuthorizationOutcome.PENDING_OR_UNKNOWN);

        // Status reconciliation endpoint returns the real status quickly
        RestClient normalClient = IntegrationClientsConfiguration.buildClient(baseUrl, 500, 1500);
        HttpPaiementAdapter queryAdapter = new HttpPaiementAdapter(normalClient, cbRegistry, bulkheadRegistry);
        Optional<PaiementPort.PaymentStatusSnapshot> reconciled = queryAdapter.findPaymentByRequestId("pay-auth-1");
        assertThat(reconciled).isPresent();
        assertThat(reconciled.get().paymentId()).isEqualTo("PAY-LATE");
        assertThat(reconciled.get().status()).isEqualTo(PaiementPort.AuthorizationOutcome.AUTHORIZED);

        InventoryReservationPort.ReservationAttemptResult resAttempt = inventoryAdapter.reserveStock(
                new InventoryReservationPort.StockReservationCommand(
                        "res-1", OrderId.newId(), "corr-t",
                        List.of(new InventoryReservationPort.ReservationItem(ProductId.of("P-1"), Quantity.of(1))),
                        Duration.ofMinutes(15)));
        assertThat(resAttempt.outcome()).isEqualTo(InventoryReservationPort.ReservationOutcome.PENDING_OR_UNKNOWN);
    }

    @Test
    void circuitBreakerOpensAfterConsecutiveUpstreamFailures() {
        AtomicInteger calls = new AtomicInteger();
        server.createContext("/price-quotes", exchange -> {
            calls.incrementAndGet();
            sendJson(exchange, 500, "{\"error\":\"upstream outage\"}");
        });

        RestClient client = IntegrationClientsConfiguration.buildClient(baseUrl, 500, 1000);
        HttpVentePricingAdapter venteAdapter = new HttpVentePricingAdapter(client, cbRegistry, retryRegistry, bulkheadRegistry);
        VentePricingPort.PriceQuoteRequest req = new VentePricingPort.PriceQuoteRequest(
                List.of(new VentePricingPort.QuoteLineRequest(ProductId.of("P-1"), Quantity.of(1))), null, null);

        for (int i = 0; i < 4; i++) {
            assertThatThrownBy(() -> venteAdapter.requestQuote(req))
                    .isInstanceOf(ExternalDependencyException.class);
        }

        CircuitBreaker cb = cbRegistry.circuitBreaker("vente");
        assertThat(cb.getState()).isEqualTo(CircuitBreaker.State.OPEN);
        int callsWhenOpened = calls.get();

        // Subsequent call fails fast without hitting the failing upstream HTTP server
        assertThatThrownBy(() -> venteAdapter.requestQuote(req))
                .isInstanceOf(ExternalDependencyException.class);
        assertThat(calls.get()).isEqualTo(callsWhenOpened);
    }

    private void registerJson(String path, int status, String json) {
        server.createContext(path, exchange -> sendJson(exchange, status, json));
    }

    private void sendJson(com.sun.net.httpserver.HttpExchange exchange, int status, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }
}
