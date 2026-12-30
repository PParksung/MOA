package com.mockinvestment.security.domain.execution.entity;

import com.mockinvestment.security.domain.order.entity.OrderSide;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 체결 내역 (테이블 matches). 주문 하나가 여러 번에 나눠 체결되면 행이 여러 개다.
 * executionId 는 exchange-server 가 체결마다 붙이는 값이고 UNIQUE 다.
 */
@Entity
@Table(name = "matches")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Match {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "execution_id", nullable = false, length = 64)
    private String executionId;

    @Column(name = "order_id", nullable = false)
    private Long orderId;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "stock_id", nullable = false)
    private Long stockId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 4)
    private OrderSide side;

    /** 체결가 */
    @Column(nullable = false)
    private Long price;

    /** 체결 수량 */
    @Column(nullable = false)
    private Long quantity;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    public static Match of(String executionId, Long orderId, Long userId, Long stockId, OrderSide side, long price, long quantity) {
        Match match = new Match();
        match.executionId = executionId;
        match.orderId = orderId;
        match.userId = userId;
        match.stockId = stockId;
        match.side = side;
        match.price = price;
        match.quantity = quantity;
        return match;
    }

    @PrePersist
    void onCreate() {
        this.createdAt = LocalDateTime.now();
    }
}
