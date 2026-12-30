package com.mockinvestment.security.domain.execution.dto;

import com.mockinvestment.security.domain.order.entity.OrderStatus;

public record ExecutionResponse(Long matchId, Long orderId, OrderStatus orderStatus, long filledQuantity) {
}
