package com.marketplace.achat.adapter.out.persistence.repository;

import com.marketplace.achat.adapter.out.persistence.entity.OrderJpaEntity;
import com.marketplace.achat.domain.order.DeliveryHandoffState;
import com.marketplace.achat.domain.order.OrderStatus;
import com.marketplace.achat.domain.order.PaymentSettlementState;
import com.marketplace.achat.domain.order.StockReservationState;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface SpringDataOrderRepository extends JpaRepository<OrderJpaEntity, UUID> {

    Optional<OrderJpaEntity> findByIdempotencyKey(String idempotencyKey);

    Page<OrderJpaEntity> findByCustomerId(UUID customerId, Pageable pageable);

    Page<OrderJpaEntity> findByCustomerIdAndStatus(UUID customerId, OrderStatus status, Pageable pageable);

    @Query("""
            SELECT o FROM OrderJpaEntity o
            WHERE o.stockReservationState IN :pendingStockStates
               OR o.paymentSettlementState IN :pendingPaymentStates
               OR (o.status = :confirmedStatus AND o.deliveryHandoffState = :handoffPending)
            ORDER BY o.updatedAt ASC
            """)
    List<OrderJpaEntity> findStuckWorkflows(
            @Param("pendingStockStates") List<StockReservationState> pendingStockStates,
            @Param("pendingPaymentStates") List<PaymentSettlementState> pendingPaymentStates,
            @Param("confirmedStatus") OrderStatus confirmedStatus,
            @Param("handoffPending") DeliveryHandoffState handoffPending
    );

    @Query("""
            SELECT COUNT(o) FROM OrderJpaEntity o
            WHERE o.status IN :pendingStatuses
               OR (o.status = :confirmedStatus AND o.deliveryHandoffState = :handoffPending)
            """)
    long countPendingSagas(
            @Param("pendingStatuses") List<OrderStatus> pendingStatuses,
            @Param("confirmedStatus") OrderStatus confirmedStatus,
            @Param("handoffPending") DeliveryHandoffState handoffPending
    );

    @Query("""
            SELECT MIN(o.updatedAt) FROM OrderJpaEntity o
            WHERE o.status IN :pendingStatuses
               OR (o.status = :confirmedStatus AND o.deliveryHandoffState = :handoffPending)
            """)
    Optional<Instant> findOldestPendingSagaUpdatedAt(
            @Param("pendingStatuses") List<OrderStatus> pendingStatuses,
            @Param("confirmedStatus") OrderStatus confirmedStatus,
            @Param("handoffPending") DeliveryHandoffState handoffPending
    );
}
