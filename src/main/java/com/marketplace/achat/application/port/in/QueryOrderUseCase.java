package com.marketplace.achat.application.port.in;

import com.marketplace.achat.application.dto.AuthenticatedBuyer;
import com.marketplace.achat.application.dto.OrderView;
import com.marketplace.achat.domain.order.OrderId;
import com.marketplace.achat.domain.order.OrderStatus;
import org.springframework.data.domain.Page;

public interface QueryOrderUseCase {

    OrderView getOrder(OrderId orderId, AuthenticatedBuyer actor);

    Page<OrderView> listCustomerOrders(OrderStatus status, int page, int size, AuthenticatedBuyer actor);
}
