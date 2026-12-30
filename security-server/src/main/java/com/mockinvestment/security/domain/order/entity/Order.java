package com.mockinvestment.security.domain.order.entity;

import com.mockinvestment.security.global.jpa.BaseTimeEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 주문 (테이블 orders - order 는 SQL 예약어). 1차는 지정가 주문만 받는다.
 * idempotencyKey: 클라이언트가 주문마다 만드는 값. 같은 사용자가 같은 키로 다시 보내면 새 주문을 만들지 않는다.
 */
@Entity
@Table(name = "orders")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Order extends BaseTimeEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "stock_id", nullable = false)
    private Long stockId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 4)
    private OrderSide side;

    /** 지정가 (원) */
    @Column(nullable = false)
    private Long price;

    /** 주문 수량 */
    @Column(nullable = false)
    private Long quantity;

    /** 체결된 수량. 부분 체결을 추적한다 */
    @Column(name = "filled_quantity", nullable = false)
    private Long filledQuantity;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private OrderStatus status;

    @Column(name = "idempotency_key", length = 64)
    private String idempotencyKey;

    /** exchange-server 대기열에 들어간 것이 확인된 시각. null 이면 아직 전달되지 않았거나 결과를 모른다 */
    @Column(name = "exchange_submitted_at")
    private LocalDateTime exchangeSubmittedAt;

    public static Order buy(Long userId, Long stockId, long price, long quantity, String idempotencyKey) {
        Order order = new Order();
        order.userId = userId;
        order.stockId = stockId;
        order.side = OrderSide.BUY;
        order.price = price;
        order.quantity = quantity;
        order.filledQuantity = 0L;
        order.status = OrderStatus.PENDING;
        order.idempotencyKey = idempotencyKey;
        return order;
    }

    /** 체결을 더 받을 수 있는 상태인지 */
    public boolean isOpen() {
        return status == OrderStatus.PENDING || status == OrderStatus.PARTIAL;
    }

    public long getRemainingQuantity() {
        return quantity - filledQuantity;
    }

    /** 체결 수량 반영. 남은 수량이 0이 되면 FILLED, 아니면 PARTIAL */
    public void fill(long fillQuantity) {
        if (!isOpen() || fillQuantity <= 0 || fillQuantity > getRemainingQuantity()) {
            throw new IllegalStateException("cannot fill " + fillQuantity + " on order " + id);
        }
        this.filledQuantity += fillQuantity;
        this.status = getRemainingQuantity() == 0 ? OrderStatus.FILLED : OrderStatus.PARTIAL;
    }

    public boolean isSubmitted() {
        return exchangeSubmittedAt != null;
    }

    /** 체결이 왔다는 것은 대기열에 들어가 있었다는 뜻이다. 전달 응답을 못 받았던 주문도 여기서 전달된 것으로 확정한다 */
    public void markSubmitted(LocalDateTime now) {
        if (exchangeSubmittedAt == null) {
            this.exchangeSubmittedAt = now;
        }
    }

    /** 남은 수량을 취소한다. 이미 체결된 수량은 그대로 둔다 */
    public void cancel() {
        if (!isOpen()) {
            throw new IllegalStateException("cannot cancel order " + id + " in status " + status);
        }
        this.status = OrderStatus.CANCELLED;
    }

    /** 같은 멱등성 키로 다시 온 요청이 처음 요청과 같은 내용인지 */
    public boolean isSameRequest(Long stockId, OrderSide side, long price, long quantity) {
        return this.stockId.equals(stockId) && this.side == side && this.price == price && this.quantity == quantity;
    }
}
