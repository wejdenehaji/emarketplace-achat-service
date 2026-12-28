package com.marketplace.achat.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.marketplace.achat.adapter.in.web.dto.AddCartItemRequest;
import com.marketplace.achat.adapter.in.web.dto.RequestCancellationRequest;
import com.marketplace.achat.adapter.in.web.dto.SubmitCheckoutRequest;
import com.marketplace.achat.adapter.out.article.SimulatedArticleCatalogStubAdapter;
import com.marketplace.achat.adapter.out.inventory.SimulatedInventoryReservationStubAdapter;
import com.marketplace.achat.adapter.out.livraison.SimulatedLivraisonFulfilmentStubAdapter;
import com.marketplace.achat.adapter.out.paiement.SimulatedPaiementStubAdapter;
import com.marketplace.achat.adapter.out.persistence.repository.SpringDataOutboxRepository;
import com.marketplace.achat.adapter.out.vente.SimulatedVentePricingStubAdapter;
import com.marketplace.achat.application.port.in.HandleSagaEventUseCase;
import com.marketplace.achat.configuration.GuestEndpointRateLimitingFilter;
import com.marketplace.achat.domain.order.OrderId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Comprehensive End-to-End REST API, Security, Validation, Saga, Compensation, OpenAPI & Actuator test suite
 * covering all critical scenarios from Section 23 of the specification over real HTTP.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class AchatEndToEndApiIntegrationTest {

    @Autowired private TestRestTemplate rest;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private SimulatedArticleCatalogStubAdapter articleStub;
    @Autowired private SimulatedVentePricingStubAdapter venteStub;
    @Autowired private SimulatedInventoryReservationStubAdapter inventoryStub;
    @Autowired private SimulatedPaiementStubAdapter paiementStub;
    @Autowired private SimulatedLivraisonFulfilmentStubAdapter livraisonStub;
    @Autowired private HandleSagaEventUseCase sagaEventUseCase;
    @Autowired private SpringDataOutboxRepository outboxRepository;
    @Autowired private GuestEndpointRateLimitingFilter rateLimitingFilter;

    @BeforeEach
    void resetStubs() {
        articleStub.resetDefaults();
        venteStub.resetDefaults();
        inventoryStub.resetDefaults();
        paiementStub.reset();
        livraisonStub.reset();
        rateLimitingFilter.reset();
    }

    @Test
    void scenario01And15_guestPurchaseSucceedsAndAnotherGuestCannotAccessOrder() throws Exception {
        // Create guest cart
        ResponseEntity<JsonNode> cartRes = rest.postForEntity("/api/v1/carts", null, JsonNode.class);
        assertThat(cartRes.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        UUID cartId = UUID.fromString(cartRes.getBody().get("cartId").asText());
        String guestSession = cartRes.getBody().get("guestSessionRef").asText();
        assertThat(guestSession).isNotBlank();

        // Add item
        HttpHeaders guestCartHeaders = jsonHeaders();
        guestCartHeaders.set("X-Guest-Session-Id", guestSession);
        ResponseEntity<JsonNode> addRes = rest.exchange(
                "/api/v1/carts/" + cartId + "/items",
                HttpMethod.POST,
                new HttpEntity<>(new AddCartItemRequest(SimulatedArticleCatalogStubAdapter.PROD_LAPTOP, 1), guestCartHeaders),
                JsonNode.class
        );
        assertThat(addRes.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(addRes.getBody().get("indicativeSubtotal").decimalValue()).isPositive();

        // Submit guest checkout
        HttpHeaders checkoutHeaders = jsonHeaders();
        checkoutHeaders.set("X-Guest-Session-Id", guestSession);
        checkoutHeaders.set("Idempotency-Key", "idem-guest-" + UUID.randomUUID());
        SubmitCheckoutRequest req = sampleCheckoutRequest(cartId, "pm_tok_valid_guest", "WELCOME10");

        ResponseEntity<JsonNode> checkoutRes = rest.exchange(
                "/api/v1/orders", HttpMethod.POST, new HttpEntity<>(req, checkoutHeaders), JsonNode.class);
        assertThat(checkoutRes.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        JsonNode orderNode = checkoutRes.getBody().get("order");
        UUID orderId = UUID.fromString(orderNode.get("orderId").asText());
        String guestAccessToken = checkoutRes.getBody().get("guestAccessToken").asText();

        assertThat(orderNode.get("status").asText()).isEqualTo("CONFIRMED");
        assertThat(orderNode.get("guestOrder").asBoolean()).isTrue();
        assertThat(orderNode.get("customerId").isNull()).isTrue();
        assertThat(guestAccessToken).isNotBlank();

        // Owning guest retrieves order using X-Guest-Access-Token
        HttpHeaders ownerTokenHeaders = new HttpHeaders();
        ownerTokenHeaders.set("X-Guest-Access-Token", guestAccessToken);
        ResponseEntity<JsonNode> getOwnerRes = rest.exchange(
                "/api/v1/orders/" + orderId, HttpMethod.GET, new HttpEntity<>(ownerTokenHeaders), JsonNode.class);
        assertThat(getOwnerRes.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(getOwnerRes.getBody().get("orderId").asText()).isEqualTo(orderId.toString());

        // Scenario 15: Unauthenticated caller gets 401; wrong guest token gets 403!
        ResponseEntity<JsonNode> anonRes = rest.getForEntity("/api/v1/orders/" + orderId, JsonNode.class);
        assertThat(anonRes.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        HttpHeaders wrongGuestHeaders = new HttpHeaders();
        wrongGuestHeaders.set("X-Guest-Access-Token", "completely-different-guest-token");
        ResponseEntity<JsonNode> wrongGuestRes = rest.exchange(
                "/api/v1/orders/" + orderId, HttpMethod.GET, new HttpEntity<>(wrongGuestHeaders), JsonNode.class);
        assertThat(wrongGuestRes.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    void scenario02_registeredCustomerPurchaseAndPaginatedOrderHistoryAndOwnershipIsolation() throws Exception {
        UUID customerA = UUID.randomUUID();
        UUID customerB = UUID.randomUUID();
        String jwtA = mintJwt(customerA, List.of("CUSTOMER"));
        String jwtB = mintJwt(customerB, List.of("CUSTOMER"));

        HttpHeaders headersA = bearerHeaders(jwtA);
        ResponseEntity<JsonNode> cartRes = rest.exchange("/api/v1/carts", HttpMethod.POST, new HttpEntity<>(headersA), JsonNode.class);
        assertThat(cartRes.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        UUID cartId = UUID.fromString(cartRes.getBody().get("cartId").asText());

        rest.exchange("/api/v1/carts/" + cartId + "/items", HttpMethod.POST,
                new HttpEntity<>(new AddCartItemRequest(SimulatedArticleCatalogStubAdapter.PROD_BOOK, 2), headersA), JsonNode.class);

        String idemKey = "idem-reg-" + UUID.randomUUID();
        HttpHeaders checkoutHeaders = bearerHeaders(jwtA);
        checkoutHeaders.set("Idempotency-Key", idemKey);
        SubmitCheckoutRequest req = sampleCheckoutRequest(cartId, "pm_tok_valid_reg", null);

        ResponseEntity<JsonNode> checkoutRes = rest.exchange(
                "/api/v1/orders", HttpMethod.POST, new HttpEntity<>(req, checkoutHeaders), JsonNode.class);
        assertThat(checkoutRes.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        UUID orderId = UUID.fromString(checkoutRes.getBody().get("order").get("orderId").asText());
        assertThat(checkoutRes.getBody().get("order").get("customerId").asText()).isEqualTo(customerA.toString());
        assertThat(checkoutRes.getBody().get("guestAccessToken").isNull()).isTrue();

        // Idempotent replay with same Idempotency-Key returns same order without double payment
        int authCallsBeforeReplay = paiementStub.getAuthorizationCallCount();
        ResponseEntity<JsonNode> replayRes = rest.exchange(
                "/api/v1/orders", HttpMethod.POST, new HttpEntity<>(req, checkoutHeaders), JsonNode.class);
        assertThat(replayRes.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(replayRes.getBody().get("idempotentReplay").asBoolean()).isTrue();
        assertThat(replayRes.getBody().get("order").get("orderId").asText()).isEqualTo(orderId.toString());
        assertThat(paiementStub.getAuthorizationCallCount()).isEqualTo(authCallsBeforeReplay);

        // Reusing same Idempotency-Key with DIFFERENT payload -> 409 Conflict
        SubmitCheckoutRequest alteredReq = sampleCheckoutRequest(cartId, "pm_tok_different", null);
        ResponseEntity<JsonNode> conflictRes = rest.exchange(
                "/api/v1/orders", HttpMethod.POST, new HttpEntity<>(alteredReq, checkoutHeaders), JsonNode.class);
        assertThat(conflictRes.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        // Registered customer lists their own order history (paginated)
        ResponseEntity<JsonNode> listRes = rest.exchange(
                "/api/v1/orders?status=CONFIRMED&page=0&size=10", HttpMethod.GET, new HttpEntity<>(headersA), JsonNode.class);
        assertThat(listRes.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(listRes.getBody().get("content")).hasSize(1);

        // Customer B CANNOT read Customer A's order
        ResponseEntity<JsonNode> forbiddenRes = rest.exchange(
                "/api/v1/orders/" + orderId, HttpMethod.GET, new HttpEntity<>(bearerHeaders(jwtB)), JsonNode.class);
        assertThat(forbiddenRes.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    void scenarios03_04_05_06_validationEmptyCartInvalidQuantityDiscontinuedAndExpiredQuoteRejected() {
        ResponseEntity<JsonNode> cartRes = rest.postForEntity("/api/v1/carts", null, JsonNode.class);
        UUID cartId = UUID.fromString(cartRes.getBody().get("cartId").asText());
        String guestSession = cartRes.getBody().get("guestSessionRef").asText();

        HttpHeaders headers = jsonHeaders();
        headers.set("X-Guest-Session-Id", guestSession);

        // Scenario 4: Invalid quantity (0) rejected with 400 Bad Request
        ResponseEntity<JsonNode> invalidQty = rest.exchange(
                "/api/v1/carts/" + cartId + "/items", HttpMethod.POST,
                new HttpEntity<>(new AddCartItemRequest(SimulatedArticleCatalogStubAdapter.PROD_MOUSE, 0), headers), JsonNode.class);
        assertThat(invalidQty.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        // Scenario 5: Discontinued product rejected when adding to cart (409)
        ResponseEntity<JsonNode> discontinuedRes = rest.exchange(
                "/api/v1/carts/" + cartId + "/items", HttpMethod.POST,
                new HttpEntity<>(new AddCartItemRequest(SimulatedArticleCatalogStubAdapter.PROD_DISCONTINUED, 1), headers), JsonNode.class);
        assertThat(discontinuedRes.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        // Scenario 3: Empty cart checkout rejected (409)
        headers.set("Idempotency-Key", "idem-empty-" + UUID.randomUUID());
        ResponseEntity<JsonNode> emptyCheckout = rest.exchange(
                "/api/v1/orders", HttpMethod.POST,
                new HttpEntity<>(sampleCheckoutRequest(cartId, "pm_tok_ok", null), headers), JsonNode.class);
        assertThat(emptyCheckout.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        // Scenario 6: Expired quote from Vente rejected (409)
        rest.exchange("/api/v1/carts/" + cartId + "/items", HttpMethod.POST,
                new HttpEntity<>(new AddCartItemRequest(SimulatedArticleCatalogStubAdapter.PROD_EXPIRED_QUOTE, 1), headers), JsonNode.class);
        headers.set("Idempotency-Key", "idem-expired-quote-" + UUID.randomUUID());
        ResponseEntity<JsonNode> expiredQuoteRes = rest.exchange(
                "/api/v1/orders", HttpMethod.POST,
                new HttpEntity<>(sampleCheckoutRequest(cartId, "pm_tok_ok", null), headers), JsonNode.class);
        assertThat(expiredQuoteRes.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(expiredQuoteRes.getBody().get("errorCode").asText()).isEqualTo("QUOTE_EXPIRED");
    }

    @Test
    void scenarios07_08_stockRejectedSkipsPaymentAndPaymentRejectedReleasesStock() {
        // Scenario 7: Stock unavailable -> REJECTED, Paiement NEVER called
        var cartOutOfStock = createGuestCartWithProduct(SimulatedArticleCatalogStubAdapter.PROD_OUT_OF_STOCK, 1);
        HttpHeaders h1 = jsonHeaders();
        h1.set("X-Guest-Session-Id", cartOutOfStock.session());
        h1.set("Idempotency-Key", "idem-oos-" + UUID.randomUUID());

        ResponseEntity<JsonNode> oosRes = rest.exchange(
                "/api/v1/orders", HttpMethod.POST,
                new HttpEntity<>(sampleCheckoutRequest(cartOutOfStock.cartId(), "pm_tok_ok", null), h1), JsonNode.class);
        assertThat(oosRes.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(oosRes.getBody().get("order").get("status").asText()).isEqualTo("REJECTED");
        assertThat(paiementStub.getAuthorizationCallCount()).isZero();

        // Scenario 8: Payment rejected -> Inventory reservation is released as compensation
        var cartPayReject = createGuestCartWithProduct(SimulatedArticleCatalogStubAdapter.PROD_MOUSE, 2);
        HttpHeaders h2 = jsonHeaders();
        h2.set("X-Guest-Session-Id", cartPayReject.session());
        h2.set("Idempotency-Key", "idem-pay-rej-" + UUID.randomUUID());

        ResponseEntity<JsonNode> payRejRes = rest.exchange(
                "/api/v1/orders", HttpMethod.POST,
                new HttpEntity<>(sampleCheckoutRequest(cartPayReject.cartId(), SimulatedPaiementStubAdapter.TOKEN_REJECT, null), h2),
                JsonNode.class);
        assertThat(payRejRes.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        JsonNode rejOrder = payRejRes.getBody().get("order");
        assertThat(rejOrder.get("status").asText()).isEqualTo("REJECTED");
        assertThat(rejOrder.get("stockReservationState").asText()).isEqualTo("RELEASED");
        assertThat(inventoryStub.isReservationReleased(rejOrder.get("reservationId").asText())).isTrue();
    }

    @Test
    void scenario09_paymentTimeoutReturns202AndAdminReconciliationConfirmsWithoutDuplicateCharge() throws Exception {
        var cart = createGuestCartWithProduct(SimulatedArticleCatalogStubAdapter.PROD_LAPTOP, 1);
        HttpHeaders h = jsonHeaders();
        h.set("X-Guest-Session-Id", cart.session());
        h.set("Idempotency-Key", "idem-pay-to-" + UUID.randomUUID());

        ResponseEntity<JsonNode> timeoutRes = rest.exchange(
                "/api/v1/orders", HttpMethod.POST,
                new HttpEntity<>(sampleCheckoutRequest(cart.cartId(), SimulatedPaiementStubAdapter.TOKEN_TIMEOUT_SUCCEEDED_DOWNSTREAM, null), h),
                JsonNode.class);
        assertThat(timeoutRes.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        assertThat(timeoutRes.getBody().get("asynchronousPending").asBoolean()).isTrue();
        UUID orderId = UUID.fromString(timeoutRes.getBody().get("order").get("orderId").asText());
        assertThat(timeoutRes.getBody().get("order").get("status").asText()).isEqualTo("STOCK_RESERVED");
        assertThat(timeoutRes.getBody().get("order").get("paymentSettlementState").asText()).isEqualTo("AUTHORIZATION_PENDING");
        assertThat(paiementStub.getAuthorizationCallCount()).isEqualTo(1);

        // Admin inspects stuck workflows and triggers reconciliation
        String adminJwt = mintJwt(UUID.randomUUID(), List.of("ADMIN"));
        ResponseEntity<JsonNode> stuckRes = rest.exchange(
                "/api/v1/admin/workflows/stuck", HttpMethod.GET, new HttpEntity<>(bearerHeaders(adminJwt)), JsonNode.class);
        assertThat(stuckRes.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(stuckRes.getBody().toString()).contains(orderId.toString());

        ResponseEntity<JsonNode> recRes = rest.exchange(
                "/api/v1/admin/workflows/" + orderId + "/reconcile", HttpMethod.POST,
                new HttpEntity<>(bearerHeaders(adminJwt)), JsonNode.class);
        assertThat(recRes.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(recRes.getBody().get("currentStatus").asText()).isEqualTo("CONFIRMED");
        // Payment authorize was NEVER called a second time!
        assertThat(paiementStub.getAuthorizationCallCount()).isEqualTo(1);
    }

    @Test
    void scenarios12And13_cancellationBeforeAndAfterProcessingBoundary() {
        // Scenario 12a: Cancel CONFIRMED order (authorized payment) -> releases stock + voids payment
        var cart1 = createGuestCartWithProduct(SimulatedArticleCatalogStubAdapter.PROD_MOUSE, 1);
        HttpHeaders h1 = jsonHeaders();
        h1.set("X-Guest-Session-Id", cart1.session());
        h1.set("Idempotency-Key", "idem-cancel-ok-" + UUID.randomUUID());

        ResponseEntity<JsonNode> order1Res = rest.exchange(
                "/api/v1/orders", HttpMethod.POST,
                new HttpEntity<>(sampleCheckoutRequest(cart1.cartId(), "pm_tok_ok", null), h1), JsonNode.class);
        UUID order1Id = UUID.fromString(order1Res.getBody().get("order").get("orderId").asText());
        String guestToken1 = order1Res.getBody().get("guestAccessToken").asText();
        String res1 = order1Res.getBody().get("order").get("reservationId").asText();
        String pay1 = order1Res.getBody().get("order").get("paymentId").asText();

        HttpHeaders cancelHeaders1 = jsonHeaders();
        cancelHeaders1.set("X-Guest-Access-Token", guestToken1);
        ResponseEntity<JsonNode> cancelRes1 = rest.exchange(
                "/api/v1/orders/" + order1Id + "/cancellation", HttpMethod.POST,
                new HttpEntity<>(new RequestCancellationRequest("Ordered wrong item"), cancelHeaders1), JsonNode.class);
        assertThat(cancelRes1.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(cancelRes1.getBody().get("orderStatus").asText()).isEqualTo("CANCELLED");
        assertThat(inventoryStub.isReservationReleased(res1)).isTrue();
        assertThat(paiementStub.isPaymentVoided(pay1)).isTrue();
        assertThat(outboxRepository.findByAggregateIdOrderByOccurredAtAsc(order1Id))
                .anyMatch(e -> "OrderCancelled".equals(e.getEventType()));

        // Scenario 12b: Cancel CONFIRMED order after PaymentCaptured -> refunds payment!
        var cartCaptured = createGuestCartWithProduct(SimulatedArticleCatalogStubAdapter.PROD_BOOK, 1);
        HttpHeaders hc = jsonHeaders();
        hc.set("X-Guest-Session-Id", cartCaptured.session());
        hc.set("Idempotency-Key", "idem-cancel-refund-" + UUID.randomUUID());
        ResponseEntity<JsonNode> orderCapRes = rest.exchange(
                "/api/v1/orders", HttpMethod.POST,
                new HttpEntity<>(sampleCheckoutRequest(cartCaptured.cartId(), "pm_tok_ok", null), hc), JsonNode.class);
        UUID orderCapId = UUID.fromString(orderCapRes.getBody().get("order").get("orderId").asText());
        String guestTokenCap = orderCapRes.getBody().get("guestAccessToken").asText();
        String payCap = orderCapRes.getBody().get("order").get("paymentId").asText();

        sagaEventUseCase.handlePaymentCaptured(UUID.randomUUID(), OrderId.of(orderCapId), payCap, "corr-cap", Instant.now());

        HttpHeaders cancelCapHeaders = jsonHeaders();
        cancelCapHeaders.set("X-Guest-Access-Token", guestTokenCap);
        ResponseEntity<JsonNode> cancelCapRes = rest.exchange(
                "/api/v1/orders/" + orderCapId + "/cancellation", HttpMethod.POST,
                new HttpEntity<>(new RequestCancellationRequest("Cancel after capture before processing"), cancelCapHeaders), JsonNode.class);
        assertThat(cancelCapRes.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(paiementStub.isPaymentRefunded(payCap)).isTrue();

        // Scenario 13: Livraison emits FulfilmentStarted (PROCESSING) -> cancellation is REJECTED (409)
        var cart2 = createGuestCartWithProduct(SimulatedArticleCatalogStubAdapter.PROD_LAPTOP, 1);
        HttpHeaders h2 = jsonHeaders();
        h2.set("X-Guest-Session-Id", cart2.session());
        h2.set("Idempotency-Key", "idem-cancel-late-" + UUID.randomUUID());
        ResponseEntity<JsonNode> order2Res = rest.exchange(
                "/api/v1/orders", HttpMethod.POST,
                new HttpEntity<>(sampleCheckoutRequest(cart2.cartId(), "pm_tok_ok", null), h2), JsonNode.class);
        UUID order2Id = UUID.fromString(order2Res.getBody().get("order").get("orderId").asText());
        String guestToken2 = order2Res.getBody().get("guestAccessToken").asText();

        sagaEventUseCase.handleFulfilmentStarted(UUID.randomUUID(), OrderId.of(order2Id), "SHIP-PROC-1", "corr-proc", Instant.now());

        HttpHeaders cancelHeaders2 = jsonHeaders();
        cancelHeaders2.set("X-Guest-Access-Token", guestToken2);
        ResponseEntity<JsonNode> cancelRes2 = rest.exchange(
                "/api/v1/orders/" + order2Id + "/cancellation", HttpMethod.POST,
                new HttpEntity<>(new RequestCancellationRequest("Too late"), cancelHeaders2), JsonNode.class);
        assertThat(cancelRes2.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(cancelRes2.getBody().get("orderStatus").asText()).isEqualTo("PROCESSING");
        assertThat(cancelRes2.getBody().get("outcome").asText()).isEqualTo("REJECTED_PAST_BOUNDARY");
        assertThat(outboxRepository.findByAggregateIdOrderByOccurredAtAsc(order2Id))
                .anyMatch(e -> "OrderCancellationRejected".equals(e.getEventType()));
    }

    @Test
    void scenario14_livraisonOutageKeepsOrderConfirmedAndReconciliationRetriesHandoff() throws Exception {
        livraisonStub.setOutageSimulated(true);
        var cart = createGuestCartWithProduct(SimulatedArticleCatalogStubAdapter.PROD_MOUSE, 1);
        HttpHeaders h = jsonHeaders();
        h.set("X-Guest-Session-Id", cart.session());
        h.set("Idempotency-Key", "idem-deliv-" + UUID.randomUUID());

        ResponseEntity<JsonNode> res = rest.exchange(
                "/api/v1/orders", HttpMethod.POST,
                new HttpEntity<>(sampleCheckoutRequest(cart.cartId(), "pm_tok_ok", null), h), JsonNode.class);
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        UUID orderId = UUID.fromString(res.getBody().get("order").get("orderId").asText());
        assertThat(res.getBody().get("order").get("status").asText()).isEqualTo("CONFIRMED");
        assertThat(res.getBody().get("order").get("deliveryHandoffState").asText()).isEqualTo("HANDOFF_PENDING");

        // Livraison recovers -> admin reconciliation retries handoff idempotently
        livraisonStub.setOutageSimulated(false);
        String adminJwt = mintJwt(UUID.randomUUID(), List.of("ADMIN"));
        ResponseEntity<JsonNode> recRes = rest.exchange(
                "/api/v1/admin/workflows/" + orderId + "/reconcile", HttpMethod.POST,
                new HttpEntity<>(bearerHeaders(adminJwt)), JsonNode.class);
        assertThat(recRes.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(recRes.getBody().get("actionTaken").asText()).contains("RETRIED_DELIVERY_HANDOFF_ACCEPTED");
    }

    @Test
    void openApiDocsAndActuatorHealthEndpointsAreAvailableAndValid() {
        ResponseEntity<String> openApiRes = rest.getForEntity("/v3/api-docs", String.class);
        assertThat(openApiRes.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(openApiRes.getBody()).contains("/api/v1/orders").contains("/api/v1/carts");

        ResponseEntity<JsonNode> healthRes = rest.getForEntity("/actuator/health", JsonNode.class);
        assertThat(healthRes.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(healthRes.getBody().get("status").asText()).isEqualTo("UP");
    }

    @Test
    void rawCardNumberIsRejectedAndGuestLookupRateLimitReturns429() {
        var cart = createGuestCartWithProduct(SimulatedArticleCatalogStubAdapter.PROD_MOUSE, 1);
        HttpHeaders h = jsonHeaders();
        h.set("X-Guest-Session-Id", cart.session());
        h.set("Idempotency-Key", "idem-pan-" + UUID.randomUUID());

        // Raw 16-digit PAN is strictly rejected by Achat domain/application guard
        ResponseEntity<JsonNode> panRes = rest.exchange(
                "/api/v1/orders", HttpMethod.POST,
                new HttpEntity<>(sampleCheckoutRequest(cart.cartId(), "4111-1111-1111-1111", null), h),
                JsonNode.class);
        assertThat(panRes.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(panRes.getBody().get("errorCode").asText()).isEqualTo("RAW_CARD_DATA_FORBIDDEN");

        // Trigger guest lookup rate limit (configured limit-for-period=50 in application-test.yml)
        HttpHeaders rateHeaders = new HttpHeaders();
        rateHeaders.set("X-Forwarded-For", "198.51.100.42");
        HttpStatus lastStatus = HttpStatus.OK;
        for (int i = 0; i < 52; i++) {
            ResponseEntity<String> r = rest.exchange(
                    "/api/v1/orders/" + UUID.randomUUID(), HttpMethod.GET, new HttpEntity<>(rateHeaders), String.class);
            lastStatus = HttpStatus.valueOf(r.getStatusCode().value());
            if (lastStatus == HttpStatus.TOO_MANY_REQUESTS) {
                break;
            }
        }
        assertThat(lastStatus).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
    }

    private record GuestCartRef(UUID cartId, String session) {}

    private GuestCartRef createGuestCartWithProduct(String productId, int quantity) {
        ResponseEntity<JsonNode> cartRes = rest.postForEntity("/api/v1/carts", null, JsonNode.class);
        UUID cartId = UUID.fromString(cartRes.getBody().get("cartId").asText());
        String session = cartRes.getBody().get("guestSessionRef").asText();
        HttpHeaders h = jsonHeaders();
        h.set("X-Guest-Session-Id", session);
        rest.exchange("/api/v1/carts/" + cartId + "/items", HttpMethod.POST,
                new HttpEntity<>(new AddCartItemRequest(productId, quantity), h), JsonNode.class);
        return new GuestCartRef(cartId, session);
    }

    private String mintJwt(UUID customerId, List<String> roles) {
        ResponseEntity<JsonNode> res = rest.postForEntity(
                "/api/v1/dev/tokens", Map.of("customerId", customerId.toString(), "roles", roles), JsonNode.class);
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.OK);
        return res.getBody().get("token").asText();
    }

    private SubmitCheckoutRequest sampleCheckoutRequest(UUID cartId, String paymentToken, String promoCode) {
        return new SubmitCheckoutRequest(
                cartId,
                new SubmitCheckoutRequest.BuyerInput("Yasmine Khelifi", "yasmine@example.com", "+21699112233"),
                new SubmitCheckoutRequest.AddressInput("18 Rue Ibn Khaldoun", "Tunis", "1001", "TN"),
                paymentToken,
                promoCode
        );
    }

    private HttpHeaders jsonHeaders() {
        HttpHeaders h = new HttpHeaders();
        h.setContentType(MediaType.APPLICATION_JSON);
        return h;
    }

    private HttpHeaders bearerHeaders(String jwt) {
        HttpHeaders h = jsonHeaders();
        h.setBearerAuth(jwt);
        return h;
    }
}
