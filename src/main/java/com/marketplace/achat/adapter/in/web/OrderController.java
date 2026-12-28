package com.marketplace.achat.adapter.in.web;

import com.marketplace.achat.adapter.in.web.dto.CancellationResponse;
import com.marketplace.achat.adapter.in.web.dto.CheckoutResponse;
import com.marketplace.achat.adapter.in.web.dto.OrderResponse;
import com.marketplace.achat.adapter.in.web.dto.RequestCancellationRequest;
import com.marketplace.achat.adapter.in.web.dto.SubmitCheckoutRequest;
import com.marketplace.achat.application.dto.CancellationOutcome;
import com.marketplace.achat.application.dto.CheckoutCommand;
import com.marketplace.achat.application.dto.CheckoutOutcome;
import com.marketplace.achat.application.dto.OrderView;
import com.marketplace.achat.application.port.in.QueryOrderUseCase;
import com.marketplace.achat.application.port.in.RequestCancellationUseCase;
import com.marketplace.achat.application.port.in.SubmitCheckoutUseCase;
import com.marketplace.achat.configuration.BuyerSecurityContextResolver;
import com.marketplace.achat.domain.cart.CartId;
import com.marketplace.achat.domain.order.AddressSnapshot;
import com.marketplace.achat.domain.order.BuyerSnapshot;
import com.marketplace.achat.domain.order.OrderId;
import com.marketplace.achat.domain.order.OrderStatus;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.slf4j.MDC;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/orders")
@Tag(name = "Orders", description = "Checkout Saga initiation, order queries, and pre-fulfilment cancellation")
public class OrderController {

    private final SubmitCheckoutUseCase submitCheckoutUseCase;
    private final QueryOrderUseCase queryOrderUseCase;
    private final RequestCancellationUseCase requestCancellationUseCase;
    private final BuyerSecurityContextResolver securityResolver;

    public OrderController(
            SubmitCheckoutUseCase submitCheckoutUseCase,
            QueryOrderUseCase queryOrderUseCase,
            RequestCancellationUseCase requestCancellationUseCase,
            BuyerSecurityContextResolver securityResolver
    ) {
        this.submitCheckoutUseCase = submitCheckoutUseCase;
        this.queryOrderUseCase = queryOrderUseCase;
        this.requestCancellationUseCase = requestCancellationUseCase;
        this.securityResolver = securityResolver;
    }

    @PostMapping
    @Operation(summary = "Submit guest or registered checkout with Idempotency-Key")
    public ResponseEntity<CheckoutResponse> submitCheckout(
            @RequestHeader(name = "Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody SubmitCheckoutRequest request
    ) {
        String correlationId = MDC.get("correlationId");
        if (correlationId == null || correlationId.isBlank()) {
            correlationId = UUID.randomUUID().toString();
        }

        CheckoutCommand command = new CheckoutCommand(
                CartId.of(request.cartId()),
                idempotencyKey,
                correlationId,
                new BuyerSnapshot(
                        request.buyer().fullName(),
                        request.buyer().email(),
                        request.buyer().phone()
                ),
                new AddressSnapshot(
                        request.deliveryAddress().street(),
                        request.deliveryAddress().city(),
                        request.deliveryAddress().postalCode(),
                        request.deliveryAddress().country()
                ),
                request.paymentMethodToken(),
                request.promotionCode(),
                securityResolver.resolveCurrentBuyer()
        );

        CheckoutOutcome outcome = submitCheckoutUseCase.submitCheckout(command);
        CheckoutResponse body = CheckoutResponse.from(outcome);
        URI location = URI.create("/api/v1/orders/" + outcome.order().orderId());

        if (outcome.rejected()) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(body);
        }
        if (outcome.asynchronousPending()) {
            return ResponseEntity.accepted().location(location).body(body);
        }
        if (outcome.idempotentReplay()) {
            return ResponseEntity.ok().location(location).body(body);
        }
        return ResponseEntity.created(location).body(body);
    }

    @GetMapping("/{orderId}")
    @Operation(summary = "Retrieve a single order (owner JWT, valid X-Guest-Access-Token, or ROLE_ADMIN)")
    public ResponseEntity<OrderResponse> getOrder(@PathVariable UUID orderId) {
        OrderView view = queryOrderUseCase.getOrder(OrderId.of(orderId), securityResolver.resolveCurrentBuyer());
        return ResponseEntity.ok(OrderResponse.from(view));
    }

    @GetMapping
    @Operation(summary = "List the authenticated registered customer's orders with optional status filter and pagination")
    public ResponseEntity<Page<OrderResponse>> getOrders(
            @RequestParam(required = false) OrderStatus status,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {
        Page<OrderResponse> result = queryOrderUseCase
                .listCustomerOrders(status, page, size, securityResolver.resolveCurrentBuyer())
                .map(OrderResponse::from);
        return ResponseEntity.ok(result);
    }

    @PostMapping("/{orderId}/cancellation")
    @Operation(summary = "Request order cancellation (accepted only before Livraison ProcessingStarted)")
    public ResponseEntity<CancellationResponse> requestCancellation(
            @PathVariable UUID orderId,
            @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody RequestCancellationRequest request
    ) {
        String effectiveKey = (idempotencyKey != null && !idempotencyKey.isBlank())
                ? idempotencyKey.trim()
                : "cancel-" + orderId;
        CancellationOutcome outcome = requestCancellationUseCase.requestCancellation(
                OrderId.of(orderId),
                request.reason(),
                effectiveKey,
                securityResolver.resolveCurrentBuyer()
        );
        CancellationResponse response = CancellationResponse.from(outcome);
        return switch (outcome.resultType()) {
            case CANCELLED -> ResponseEntity.ok(response);
            case CANCELLATION_PENDING -> ResponseEntity.accepted().body(response);
            case REJECTED_PAST_BOUNDARY -> ResponseEntity.status(HttpStatus.CONFLICT).body(response);
        };
    }
}
