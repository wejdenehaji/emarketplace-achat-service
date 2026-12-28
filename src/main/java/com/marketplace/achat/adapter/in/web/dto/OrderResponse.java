package com.marketplace.achat.adapter.in.web.dto;

import com.marketplace.achat.application.dto.OrderView;
import com.marketplace.achat.domain.order.DeliveryHandoffState;
import com.marketplace.achat.domain.order.OrderStatus;
import com.marketplace.achat.domain.order.PaymentSettlementState;
import com.marketplace.achat.domain.order.StockReservationState;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record OrderResponse(
        UUID orderId,
        UUID cartId,
        UUID customerId,
        boolean guestOrder,
        String correlationId,
        OrderStatus status,
        StockReservationState stockReservationState,
        PaymentSettlementState paymentSettlementState,
        DeliveryHandoffState deliveryHandoffState,
        OrderView.BuyerView buyer,
        OrderView.AddressView deliveryAddress,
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
        List<OrderView.OrderLineView> lines,
        Instant createdAt,
        Instant updatedAt,
        Instant confirmedAt,
        Instant processingStartedAt,
        Instant cancelledAt
) {
    public static OrderResponse from(OrderView view) {
        return new OrderResponse(
                view.orderId(),
                view.cartId(),
                view.customerId(),
                view.guestOrder(),
                view.correlationId(),
                view.status(),
                view.stockReservationState(),
                view.paymentSettlementState(),
                view.deliveryHandoffState(),
                view.buyer(),
                view.deliveryAddress(),
                view.priceQuoteId(),
                view.taxCalculationRef(),
                view.currency(),
                view.subtotal(),
                view.discountTotal(),
                view.taxTotal(),
                view.deliveryCharge(),
                view.grandTotal(),
                view.reservationId(),
                view.paymentId(),
                view.fulfilmentRef(),
                view.failureReason(),
                view.cancellationReason(),
                view.lines(),
                view.createdAt(),
                view.updatedAt(),
                view.confirmedAt(),
                view.processingStartedAt(),
                view.cancelledAt()
        );
    }
}
