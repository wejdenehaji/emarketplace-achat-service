package com.marketplace.achat.adapter.out.persistence.entity;

import com.marketplace.achat.domain.order.DeliveryHandoffState;
import com.marketplace.achat.domain.order.OrderStatus;
import com.marketplace.achat.domain.order.PaymentSettlementState;
import com.marketplace.achat.domain.order.StockReservationState;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Entity
@Table(name = "orders")
public class OrderJpaEntity {

    @Id
    @Column(name = "order_id", nullable = false, updatable = false)
    private UUID orderId;

    @Column(name = "cart_id", nullable = false, updatable = false)
    private UUID cartId;

    @Column(name = "customer_id", updatable = false)
    private UUID customerId;

    @Column(name = "guest_token_hash", length = 64, updatable = false)
    private String guestTokenHash;

    @Column(name = "guest_token_expires_at", updatable = false)
    private Instant guestTokenExpiresAt;

    @Column(name = "idempotency_key", nullable = false, unique = true, length = 128, updatable = false)
    private String idempotencyKey;

    @Column(name = "correlation_id", nullable = false, length = 64, updatable = false)
    private String correlationId;

    @Column(name = "buyer_name", nullable = false, length = 200, updatable = false)
    private String buyerName;

    @Column(name = "buyer_email", nullable = false, length = 254, updatable = false)
    private String buyerEmail;

    @Column(name = "buyer_phone", nullable = false, length = 40, updatable = false)
    private String buyerPhone;

    @Column(name = "delivery_street", nullable = false, length = 255, updatable = false)
    private String deliveryStreet;

    @Column(name = "delivery_city", nullable = false, length = 120, updatable = false)
    private String deliveryCity;

    @Column(name = "delivery_postal_code", nullable = false, length = 32, updatable = false)
    private String deliveryPostalCode;

    @Column(name = "delivery_country", nullable = false, length = 64, updatable = false)
    private String deliveryCountry;

    @Column(name = "delivery_address_snapshot", nullable = false, length = 1000, updatable = false)
    private String deliveryAddressSnapshot;

    @Column(name = "price_quote_id", nullable = false, length = 128, updatable = false)
    private String priceQuoteId;

    @Column(name = "tax_calculation_ref", nullable = false, length = 128, updatable = false)
    private String taxCalculationRef;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 40)
    private OrderStatus status;

    @Enumerated(EnumType.STRING)
    @Column(name = "stock_reservation_state", nullable = false, length = 40)
    private StockReservationState stockReservationState;

    @Enumerated(EnumType.STRING)
    @Column(name = "payment_settlement_state", nullable = false, length = 40)
    private PaymentSettlementState paymentSettlementState;

    @Enumerated(EnumType.STRING)
    @Column(name = "delivery_handoff_state", nullable = false, length = 40)
    private DeliveryHandoffState deliveryHandoffState;

    @Column(name = "currency", nullable = false, length = 3, updatable = false)
    private String currency;

    @Column(name = "subtotal", nullable = false, precision = 19, scale = 4, updatable = false)
    private BigDecimal subtotal;

    @Column(name = "discount_total", nullable = false, precision = 19, scale = 4, updatable = false)
    private BigDecimal discountTotal;

    @Column(name = "tax_total", nullable = false, precision = 19, scale = 4, updatable = false)
    private BigDecimal taxTotal;

    @Column(name = "delivery_charge", nullable = false, precision = 19, scale = 4, updatable = false)
    private BigDecimal deliveryCharge;

    @Column(name = "grand_total", nullable = false, precision = 19, scale = 4, updatable = false)
    private BigDecimal grandTotal;

    @Column(name = "reservation_id", length = 128)
    private String reservationId;

    @Column(name = "payment_id", length = 128)
    private String paymentId;

    @Column(name = "fulfilment_ref", length = 128)
    private String fulfilmentRef;

    @Column(name = "failure_reason", length = 500)
    private String failureReason;

    @Column(name = "cancellation_reason", length = 500)
    private String cancellationReason;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "confirmed_at")
    private Instant confirmedAt;

    @Column(name = "processing_started_at")
    private Instant processingStartedAt;

    @Column(name = "cancelled_at")
    private Instant cancelledAt;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    @OneToMany(mappedBy = "order", cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.EAGER)
    private List<OrderLineJpaEntity> lines = new ArrayList<>();

    public UUID getOrderId() { return orderId; }
    public void setOrderId(UUID orderId) { this.orderId = orderId; }

    public UUID getCartId() { return cartId; }
    public void setCartId(UUID cartId) { this.cartId = cartId; }

    public UUID getCustomerId() { return customerId; }
    public void setCustomerId(UUID customerId) { this.customerId = customerId; }

    public String getGuestTokenHash() { return guestTokenHash; }
    public void setGuestTokenHash(String guestTokenHash) { this.guestTokenHash = guestTokenHash; }

    public Instant getGuestTokenExpiresAt() { return guestTokenExpiresAt; }
    public void setGuestTokenExpiresAt(Instant guestTokenExpiresAt) { this.guestTokenExpiresAt = guestTokenExpiresAt; }

    public String getIdempotencyKey() { return idempotencyKey; }
    public void setIdempotencyKey(String idempotencyKey) { this.idempotencyKey = idempotencyKey; }

    public String getCorrelationId() { return correlationId; }
    public void setCorrelationId(String correlationId) { this.correlationId = correlationId; }

    public String getBuyerName() { return buyerName; }
    public void setBuyerName(String buyerName) { this.buyerName = buyerName; }

    public String getBuyerEmail() { return buyerEmail; }
    public void setBuyerEmail(String buyerEmail) { this.buyerEmail = buyerEmail; }

    public String getBuyerPhone() { return buyerPhone; }
    public void setBuyerPhone(String buyerPhone) { this.buyerPhone = buyerPhone; }

    public String getDeliveryStreet() { return deliveryStreet; }
    public void setDeliveryStreet(String deliveryStreet) { this.deliveryStreet = deliveryStreet; }

    public String getDeliveryCity() { return deliveryCity; }
    public void setDeliveryCity(String deliveryCity) { this.deliveryCity = deliveryCity; }

    public String getDeliveryPostalCode() { return deliveryPostalCode; }
    public void setDeliveryPostalCode(String deliveryPostalCode) { this.deliveryPostalCode = deliveryPostalCode; }

    public String getDeliveryCountry() { return deliveryCountry; }
    public void setDeliveryCountry(String deliveryCountry) { this.deliveryCountry = deliveryCountry; }

    public String getDeliveryAddressSnapshot() { return deliveryAddressSnapshot; }
    public void setDeliveryAddressSnapshot(String deliveryAddressSnapshot) { this.deliveryAddressSnapshot = deliveryAddressSnapshot; }

    public String getPriceQuoteId() { return priceQuoteId; }
    public void setPriceQuoteId(String priceQuoteId) { this.priceQuoteId = priceQuoteId; }

    public String getTaxCalculationRef() { return taxCalculationRef; }
    public void setTaxCalculationRef(String taxCalculationRef) { this.taxCalculationRef = taxCalculationRef; }

    public OrderStatus getStatus() { return status; }
    public void setStatus(OrderStatus status) { this.status = status; }

    public StockReservationState getStockReservationState() { return stockReservationState; }
    public void setStockReservationState(StockReservationState stockReservationState) { this.stockReservationState = stockReservationState; }

    public PaymentSettlementState getPaymentSettlementState() { return paymentSettlementState; }
    public void setPaymentSettlementState(PaymentSettlementState paymentSettlementState) { this.paymentSettlementState = paymentSettlementState; }

    public DeliveryHandoffState getDeliveryHandoffState() { return deliveryHandoffState; }
    public void setDeliveryHandoffState(DeliveryHandoffState deliveryHandoffState) { this.deliveryHandoffState = deliveryHandoffState; }

    public String getCurrency() { return currency; }
    public void setCurrency(String currency) { this.currency = currency; }

    public BigDecimal getSubtotal() { return subtotal; }
    public void setSubtotal(BigDecimal subtotal) { this.subtotal = subtotal; }

    public BigDecimal getDiscountTotal() { return discountTotal; }
    public void setDiscountTotal(BigDecimal discountTotal) { this.discountTotal = discountTotal; }

    public BigDecimal getTaxTotal() { return taxTotal; }
    public void setTaxTotal(BigDecimal taxTotal) { this.taxTotal = taxTotal; }

    public BigDecimal getDeliveryCharge() { return deliveryCharge; }
    public void setDeliveryCharge(BigDecimal deliveryCharge) { this.deliveryCharge = deliveryCharge; }

    public BigDecimal getGrandTotal() { return grandTotal; }
    public void setGrandTotal(BigDecimal grandTotal) { this.grandTotal = grandTotal; }

    public String getReservationId() { return reservationId; }
    public void setReservationId(String reservationId) { this.reservationId = reservationId; }

    public String getPaymentId() { return paymentId; }
    public void setPaymentId(String paymentId) { this.paymentId = paymentId; }

    public String getFulfilmentRef() { return fulfilmentRef; }
    public void setFulfilmentRef(String fulfilmentRef) { this.fulfilmentRef = fulfilmentRef; }

    public String getFailureReason() { return failureReason; }
    public void setFailureReason(String failureReason) { this.failureReason = failureReason; }

    public String getCancellationReason() { return cancellationReason; }
    public void setCancellationReason(String cancellationReason) { this.cancellationReason = cancellationReason; }

    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }

    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }

    public Instant getConfirmedAt() { return confirmedAt; }
    public void setConfirmedAt(Instant confirmedAt) { this.confirmedAt = confirmedAt; }

    public Instant getProcessingStartedAt() { return processingStartedAt; }
    public void setProcessingStartedAt(Instant processingStartedAt) { this.processingStartedAt = processingStartedAt; }

    public Instant getCancelledAt() { return cancelledAt; }
    public void setCancelledAt(Instant cancelledAt) { this.cancelledAt = cancelledAt; }

    public Long getVersion() { return version; }
    public void setVersion(Long version) { this.version = version; }

    public List<OrderLineJpaEntity> getLines() { return lines; }
    public void setLines(List<OrderLineJpaEntity> lines) { this.lines = lines; }
}
