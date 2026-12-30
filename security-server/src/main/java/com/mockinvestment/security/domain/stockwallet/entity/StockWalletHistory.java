package com.mockinvestment.security.domain.stockwallet.entity;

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

/** 증권 입출고 내역 (원장). quantityAfter 는 거래 직후 보유 수량 스냅샷 */
@Entity
@Table(name = "stock_wallet_history")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class StockWalletHistory {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "stock_wallet_id", nullable = false)
    private Long stockWalletId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private StockTxType type;

    @Column(nullable = false)
    private Long quantity;

    @Column(name = "quantity_after", nullable = false)
    private Long quantityAfter;

    @Column(name = "related_order_id")
    private Long relatedOrderId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    public static StockWalletHistory of(Long stockWalletId, StockTxType type, long quantity, long quantityAfter, Long relatedOrderId) {
        StockWalletHistory history = new StockWalletHistory();
        history.stockWalletId = stockWalletId;
        history.type = type;
        history.quantity = quantity;
        history.quantityAfter = quantityAfter;
        history.relatedOrderId = relatedOrderId;
        return history;
    }

    @PrePersist
    void onCreate() {
        this.createdAt = LocalDateTime.now();
    }
}
