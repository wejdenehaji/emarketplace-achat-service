package com.marketplace.achat.application.usecase;

import com.marketplace.achat.application.dto.AuthenticatedBuyer;
import com.marketplace.achat.application.dto.OrderView;
import com.marketplace.achat.application.exception.AccessDeniedDomainException;
import com.marketplace.achat.application.exception.ResourceNotFoundException;
import com.marketplace.achat.application.port.in.QueryOrderUseCase;
import com.marketplace.achat.application.port.out.OrderRepositoryPort;
import com.marketplace.achat.domain.order.Order;
import com.marketplace.achat.domain.order.OrderId;
import com.marketplace.achat.domain.order.OrderStatus;
import com.marketplace.achat.domain.shared.DomainRuleViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;

@Service
public class OrderQueryService implements QueryOrderUseCase {

    public static final int MAX_PAGE_SIZE = 50;

    private final OrderRepositoryPort orderRepository;
    private final Clock clock;

    public OrderQueryService(OrderRepositoryPort orderRepository, Clock clock) {
        this.orderRepository = orderRepository;
        this.clock = clock;
    }

    @Override
    @Transactional(readOnly = true)
    public OrderView getOrder(OrderId orderId, AuthenticatedBuyer actor) {
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new ResourceNotFoundException("Order not found: " + orderId.value()));
        assertCanAccessOrder(order, actor, clock);
        return OrderView.from(order);
    }

    @Override
    @Transactional(readOnly = true)
    public Page<OrderView> listCustomerOrders(OrderStatus status, int page, int size, AuthenticatedBuyer actor) {
        if (actor == null || !actor.isRegistered()) {
            throw new AccessDeniedDomainException("Registered customer authentication is required to list order history", true);
        }
        if (page < 0) {
            throw new DomainRuleViolationException("Page index must be >= 0");
        }
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw new DomainRuleViolationException("Page size must be between 1 and " + MAX_PAGE_SIZE);
        }
        PageRequest pageable = PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "createdAt"));
        return orderRepository.findByCustomerId(actor.customerId(), status, pageable)
                .map(OrderView::from);
    }

    public static void assertCanAccessOrder(Order order, AuthenticatedBuyer actor, Clock clock) {
        if (actor == null || (!actor.isRegistered() && !actor.admin() && !actor.hasGuestAccessToken())) {
            throw new AccessDeniedDomainException("Authentication or X-Guest-Access-Token is required to access order", true);
        }
        if (actor.admin()) {
            return;
        }
        if (order.isGuestOrder()) {
            if (!actor.hasGuestAccessToken()) {
                throw new AccessDeniedDomainException("Valid guest access token is required for guest order", false);
            }
            String candidateHash = CryptoSupport.sha256Hex(actor.guestAccessToken().trim());
            if (!order.isAccessibleByGuestTokenHash(candidateHash, clock.instant())) {
                throw new AccessDeniedDomainException("Invalid or expired guest access token for order", false);
            }
            return;
        }
        if (!order.isAccessibleByRegisteredCustomer(actor.customerId())) {
            throw new AccessDeniedDomainException("Authenticated customer does not own order " + order.id().value(), false);
        }
    }
}
