package com.marketplace.achat.adapter.out.persistence;

import com.marketplace.achat.adapter.out.persistence.entity.OrderJpaEntity;
import com.marketplace.achat.adapter.out.persistence.mapper.OrderPersistenceMapper;
import com.marketplace.achat.adapter.out.persistence.repository.SpringDataOrderRepository;
import com.marketplace.achat.application.port.out.OrderRepositoryPort;
import com.marketplace.achat.domain.order.DeliveryHandoffState;
import com.marketplace.achat.domain.order.Order;
import com.marketplace.achat.domain.order.OrderId;
import com.marketplace.achat.domain.order.OrderStatus;
import com.marketplace.achat.domain.order.PaymentSettlementState;
import com.marketplace.achat.domain.order.StockReservationState;
import com.marketplace.achat.domain.shared.CustomerId;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

@Component
public class JpaOrderRepositoryAdapter implements OrderRepositoryPort {

    private static final List<StockReservationState> PENDING_STOCK_STATES = List.of(
            StockReservationState.RESERVATION_PENDING,
            StockReservationState.RELEASE_PENDING
    );
    private static final List<PaymentSettlementState> PENDING_PAYMENT_STATES = List.of(
            PaymentSettlementState.AUTHORIZATION_PENDING,
            PaymentSettlementState.VOID_PENDING,
            PaymentSettlementState.REFUND_PENDING
    );
    private static final List<OrderStatus> PENDING_SAGA_STATUSES = List.of(
            OrderStatus.PENDING,
            OrderStatus.STOCK_RESERVED,
            OrderStatus.PAYMENT_AUTHORIZED,
            OrderStatus.CANCELLATION_PENDING
    );

    private final SpringDataOrderRepository repository;
    private final OrderPersistenceMapper mapper;

    public JpaOrderRepositoryAdapter(SpringDataOrderRepository repository, OrderPersistenceMapper mapper) {
        this.repository = repository;
        this.mapper = mapper;
    }

    @Override
    public Order save(Order order) {
        Optional<OrderJpaEntity> existing = repository.findById(order.id().value());
        OrderJpaEntity saved;
        if (existing.isEmpty()) {
            saved = repository.saveAndFlush(mapper.toNewEntity(order));
        } else {
            OrderJpaEntity managed = existing.get();
            if (!Objects.equals(managed.getVersion(), order.version())) {
                throw new ObjectOptimisticLockingFailureException(OrderJpaEntity.class, order.id().value());
            }
            mapper.updateMutableFields(managed, order);
            saved = repository.saveAndFlush(managed);
        }
        return mapper.toDomain(saved);
    }

    @Override
    public Optional<Order> findById(OrderId orderId) {
        return repository.findById(orderId.value()).map(mapper::toDomain);
    }

    @Override
    public Optional<Order> findByIdempotencyKey(String idempotencyKey) {
        return repository.findByIdempotencyKey(idempotencyKey).map(mapper::toDomain);
    }

    @Override
    public Page<Order> findByCustomerId(CustomerId customerId, OrderStatus statusFilter, Pageable pageable) {
        Page<OrderJpaEntity> page = statusFilter == null
                ? repository.findByCustomerId(customerId.value(), pageable)
                : repository.findByCustomerIdAndStatus(customerId.value(), statusFilter, pageable);
        return page.map(mapper::toDomain);
    }

    @Override
    public List<Order> findStuckWorkflowOrders() {
        return repository.findStuckWorkflows(
                        PENDING_STOCK_STATES,
                        PENDING_PAYMENT_STATES,
                        OrderStatus.CONFIRMED,
                        DeliveryHandoffState.HANDOFF_PENDING
                ).stream()
                .map(mapper::toDomain)
                .toList();
    }

    @Override
    public long countPendingSagaOrders() {
        return repository.countPendingSagas(
                PENDING_SAGA_STATUSES,
                OrderStatus.CONFIRMED,
                DeliveryHandoffState.HANDOFF_PENDING
        );
    }

    @Override
    public Optional<Instant> findOldestPendingSagaUpdatedAt() {
        return repository.findOldestPendingSagaUpdatedAt(
                PENDING_SAGA_STATUSES,
                OrderStatus.CONFIRMED,
                DeliveryHandoffState.HANDOFF_PENDING
        );
    }
}
