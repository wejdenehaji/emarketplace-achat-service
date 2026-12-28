package com.marketplace.achat.application.dto;

import com.marketplace.achat.domain.order.DeliveryHandoffState;
import com.marketplace.achat.domain.order.Order;
import com.marketplace.achat.domain.order.OrderLine;
import com.marketplace.achat.domain.order.OrderStatus;
import com.marketplace.achat.domain.order.PaymentSettlementState;
import com.marketplace.achat.domain.order.StockReservationState;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record OrderView(
        UUID orderId,
        UUID cartId,
        UUID customerId,
        boolean guestOrder,
        String correlationId,
        OrderStatus status,
        StockReservationState stockReservationState,
        PaymentSettlementState paymentSettlementState,
        DeliveryHandoffState deliveryHandoffState,
        BuyerView buyer,
        AddressView deliveryAddress,
        String priceQuoteId,
        String taxCalculationRef,
        String currency,
        BigDecimal subtotal,
        BigDecimal discountTotal,
        BigDecimal taxTotal,
        BigDecimal deliveryCharge,
        BigDecimal grandTotal,
        String reservationId,
        String paymentId,
        String fulfilmentRef,
        String failureReason,
        String cancellationReason,
        List<OrderLineView> lines,
        Instant createdAt,
        Instant updatedAt,
        Instant confirmedAt,
        Instant processingStartedAt,
        Instant cancelledAt
) {
    public record BuyerView(String fullName, String email, String phone) {}

    public record AddressView(String street, String city, String postalCode, String country, String formattedSummary) {}

    public record OrderLineView(
            UUID orderLineId,
            String productId,
            String productNameSnapshot,
            String productDescriptionSnapshot,
            int quantity,
            BigDecimal unitPrice,
            BigDecimal discountAmount,
            BigDecimal taxRateSnapshot,
            BigDecimal taxAmount,
            BigDecimal lineTotal
    ) {}

    public static OrderView from(Order order) {
        return new OrderView(
                order.id().value(),
                order.cartId().value(),
                order.customerId() != null ? order.customerId().value() : null,
                order.isGuestOrder(),
                order.correlationId(),
                order.status(),
                order.stockReservationState(),
                order.paymentSettlementState(),
                order.deliveryHandoffState(),
                new BuyerView(
                        order.buyerSnapshot().fullName(),
                        order.buyerSnapshot().email(),
                        order.buyerSnapshot().phone()
                ),
                new AddressView(
                        order.deliveryAddressSnapshot().street(),
                        order.deliveryAddressSnapshot().city(),
                        order.deliveryAddressSnapshot().postalCode(),
                        order.deliveryAddressSnapshot().country(),
                        order.deliveryAddressSnapshot().formattedSummary()
                ),
                order.priceQuoteId(),
                order.taxCalculationRef(),
                order.currency().getCurrencyCode(),
                order.subtotal().amount(),
                order.discountTotal().amount(),
                order.taxTotal().amount(),
                order.deliveryCharge().amount(),
                order.grandTotal().amount(),
                order.reservationId(),
                order.paymentId(),
                order.fulfilmentRef(),
                order.failureReason(),
                order.cancellationReason(),
                order.lines().stream().map(OrderView::fromLine).toList(),
                order.createdAt(),
                order.updatedAt(),
                order.confirmedAt(),
                order.processingStartedAt(),
                order.cancelledAt()
        );
    }

    private static OrderLineView fromLine(OrderLine line) {
        return new OrderLineView(
                line.id().value(),
                line.productId().value(),
                line.productNameSnapshot(),
                line.productDescriptionSnapshot(),
                line.quantity().value(),
                line.unitPrice().amount(),
                line.discountAmount().amount(),
                line.taxRateSnapshot(),
                line.taxAmount().amount(),
                line.lineTotal().amount()
        );
    }
}
