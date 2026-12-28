package com.marketplace.achat.application.port.out;

import com.marketplace.achat.domain.order.Order;
import com.marketplace.achat.domain.order.OrderId;
import com.marketplace.achat.domain.order.OrderStatus;
import com.marketplace.achat.domain.shared.CustomerId;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface OrderRepositoryPort {

    Order save(Order order);

    Optional<Order> findById(OrderId orderId);

    Optional<Order> findByIdempotencyKey(String idempotencyKey);

    Page<Order> findByCustomerId(CustomerId customerId, OrderStatus statusFilter, Pageable pageable);

    List<Order> findStuckWorkflowOrders();

    long countPendingSagaOrders();

    Optional<Instant> findOldestPendingSagaUpdatedAt();
}
