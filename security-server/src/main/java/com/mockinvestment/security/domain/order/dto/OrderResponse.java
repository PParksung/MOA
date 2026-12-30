package com.mockinvestment.security.domain.order.dto;

import com.mockinvestment.security.domain.order.entity.Order;
import com.mockinvestment.security.domain.order.entity.OrderSide;
import com.mockinvestment.security.domain.order.entity.OrderStatus;

import java.time.LocalDateTime;

public record OrderResponse(
        Long orderId,
        String stockCode,
        OrderSide side,
        long price,
        long quantity,
        long filledQuantity,
        OrderStatus status,
        LocalDateTime createdAt
) {
    public OrderResponse withStatus(OrderStatus newStatus) {
        return new OrderResponse(orderId, stockCode, side, price, quantity, filledQuantity, newStatus, createdAt);
    }

    public static OrderResponse of(Order order, String stockCode) {
        return new OrderResponse(order.getId(), stockCode, order.getSide(), order.getPrice(), order.getQuantity(),
                order.getFilledQuantity(), order.getStatus(), order.getCreatedAt());
    }
}
