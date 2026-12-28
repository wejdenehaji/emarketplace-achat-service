package com.marketplace.achat.adapter.out.persistence.mapper;

import com.marketplace.achat.adapter.out.persistence.entity.OrderJpaEntity;
import com.marketplace.achat.adapter.out.persistence.entity.OrderLineJpaEntity;
import com.marketplace.achat.domain.cart.CartId;
import com.marketplace.achat.domain.order.AddressSnapshot;
import com.marketplace.achat.domain.order.BuyerSnapshot;
import com.marketplace.achat.domain.order.GuestAccessGrant;
import com.marketplace.achat.domain.order.Order;
import com.marketplace.achat.domain.order.OrderId;
import com.marketplace.achat.domain.order.OrderLine;
import com.marketplace.achat.domain.order.OrderLineId;
import com.marketplace.achat.domain.shared.CustomerId;
import com.marketplace.achat.domain.shared.Money;
import com.marketplace.achat.domain.shared.ProductId;
import com.marketplace.achat.domain.shared.Quantity;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
public class OrderPersistenceMapper {

    public OrderJpaEntity toNewEntity(Order order) {
        OrderJpaEntity entity = new OrderJpaEntity();
        entity.setOrderId(order.id().value());
        entity.setCartId(order.cartId().value());
        entity.setCustomerId(order.customerId() != null ? order.customerId().value() : null);
        if (order.guestAccessGrant() != null) {
            entity.setGuestTokenHash(order.guestAccessGrant().tokenHash());
            entity.setGuestTokenExpiresAt(order.guestAccessGrant().expiresAt());
        }
        entity.setIdempotencyKey(order.idempotencyKey());
        entity.setCorrelationId(order.correlationId());

        entity.setBuyerName(order.buyerSnapshot().fullName());
        entity.setBuyerEmail(order.buyerSnapshot().email());
        entity.setBuyerPhone(order.buyerSnapshot().phone());

        entity.setDeliveryStreet(order.deliveryAddressSnapshot().street());
        entity.setDeliveryCity(order.deliveryAddressSnapshot().city());
        entity.setDeliveryPostalCode(order.deliveryAddressSnapshot().postalCode());
        entity.setDeliveryCountry(order.deliveryAddressSnapshot().country());
        entity.setDeliveryAddressSnapshot(order.deliveryAddressSnapshot().formattedSummary());

        entity.setPriceQuoteId(order.priceQuoteId());
        entity.setTaxCalculationRef(order.taxCalculationRef());

        entity.setStatus(order.status());
        entity.setStockReservationState(order.stockReservationState());
        entity.setPaymentSettlementState(order.paymentSettlementState());
        entity.setDeliveryHandoffState(order.deliveryHandoffState());

        entity.setCurrency(order.currency().getCurrencyCode());
        entity.setSubtotal(order.subtotal().amount());
        entity.setDiscountTotal(order.discountTotal().amount());
        entity.setTaxTotal(order.taxTotal().amount());
        entity.setDeliveryCharge(order.deliveryCharge().amount());
        entity.setGrandTotal(order.grandTotal().amount());

        entity.setReservationId(order.reservationId());
        entity.setPaymentId(order.paymentId());
        entity.setFulfilmentRef(order.fulfilmentRef());
        entity.setFailureReason(order.failureReason());
        entity.setCancellationReason(order.cancellationReason());

        entity.setCreatedAt(order.createdAt());
        entity.setUpdatedAt(order.updatedAt());
        entity.setConfirmedAt(order.confirmedAt());
        entity.setProcessingStartedAt(order.processingStartedAt());
        entity.setCancelledAt(order.cancelledAt());
        entity.setVersion(null); // Hibernate initializes version to 0 on INSERT

        for (OrderLine line : order.lines()) {
            OrderLineJpaEntity lineEntity = new OrderLineJpaEntity();
            lineEntity.setOrderLineId(line.id().value());
            lineEntity.setOrder(entity);
            lineEntity.setProductId(line.productId().value());
            lineEntity.setProductNameSnapshot(line.productNameSnapshot());
            lineEntity.setProductDescriptionSnapshot(line.productDescriptionSnapshot());
            lineEntity.setQuantity(line.quantity().value());
            lineEntity.setUnitPrice(line.unitPrice().amount());
            lineEntity.setDiscountAmount(line.discountAmount().amount());
            lineEntity.setTaxRateSnapshot(line.taxRateSnapshot());
            lineEntity.setTaxAmount(line.taxAmount().amount());
            lineEntity.setLineTotal(line.lineTotal().amount());
            entity.getLines().add(lineEntity);
        }

        return entity;
    }

    /**
     * Updates ONLY mutable lifecycle and coordination columns; immutable snapshots and order lines
     * are never overwritten after initial persistence.
     */
    public void updateMutableFields(OrderJpaEntity managed, Order order) {
        managed.setStatus(order.status());
        managed.setStockReservationState(order.stockReservationState());
        managed.setPaymentSettlementState(order.paymentSettlementState());
        managed.setDeliveryHandoffState(order.deliveryHandoffState());
        managed.setReservationId(order.reservationId());
        managed.setPaymentId(order.paymentId());
        managed.setFulfilmentRef(order.fulfilmentRef());
        managed.setFailureReason(order.failureReason());
        managed.setCancellationReason(order.cancellationReason());
        managed.setUpdatedAt(order.updatedAt());
        managed.setConfirmedAt(order.confirmedAt());
        managed.setProcessingStartedAt(order.processingStartedAt());
        managed.setCancelledAt(order.cancelledAt());
    }

    public Order toDomain(OrderJpaEntity entity) {
        String currencyCode = entity.getCurrency();
        List<OrderLine> lines = entity.getLines().stream()
                .map(line -> new OrderLine(
                        OrderLineId.of(line.getOrderLineId()),
                        ProductId.of(line.getProductId()),
                        line.getProductNameSnapshot(),
                        line.getProductDescriptionSnapshot(),
                        Quantity.of(line.getQuantity()),
                        Money.of(line.getUnitPrice(), currencyCode),
                        Money.of(line.getDiscountAmount(), currencyCode),
                        line.getTaxRateSnapshot(),
                        Money.of(line.getTaxAmount(), currencyCode),
                        Money.of(line.getLineTotal(), currencyCode)
                ))
                .toList();

        GuestAccessGrant guestGrant = entity.getGuestTokenHash() != null
                ? new GuestAccessGrant(entity.getGuestTokenHash(), entity.getGuestTokenExpiresAt())
                : null;

        return Order.reconstitute(
                OrderId.of(entity.getOrderId()),
                CartId.of(entity.getCartId()),
                entity.getCustomerId() != null ? CustomerId.of(entity.getCustomerId()) : null,
                guestGrant,
                entity.getIdempotencyKey(),
                entity.getCorrelationId(),
                new BuyerSnapshot(entity.getBuyerName(), entity.getBuyerEmail(), entity.getBuyerPhone()),
                new AddressSnapshot(
                        entity.getDeliveryStreet(),
                        entity.getDeliveryCity(),
                        entity.getDeliveryPostalCode(),
                        entity.getDeliveryCountry()
                ),
                entity.getPriceQuoteId(),
                entity.getTaxCalculationRef(),
                lines,
                Money.of(entity.getSubtotal(), currencyCode),
                Money.of(entity.getDiscountTotal(), currencyCode),
                Money.of(entity.getTaxTotal(), currencyCode),
                Money.of(entity.getDeliveryCharge(), currencyCode),
                Money.of(entity.getGrandTotal(), currencyCode),
                entity.getStatus(),
                entity.getStockReservationState(),
                entity.getPaymentSettlementState(),
                entity.getDeliveryHandoffState(),
                entity.getReservationId(),
                entity.getPaymentId(),
                entity.getFulfilmentRef(),
                entity.getFailureReason(),
                entity.getCancellationReason(),
                entity.getCreatedAt(),
                entity.getUpdatedAt(),
                entity.getConfirmedAt(),
                entity.getProcessingStartedAt(),
                entity.getCancelledAt(),
                entity.getVersion() != null ? entity.getVersion() : 0L
        );
    }
}
