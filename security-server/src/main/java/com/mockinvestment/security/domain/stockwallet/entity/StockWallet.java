package com.mockinvestment.security.domain.stockwallet.entity;

import com.mockinvestment.security.domain.cashwallet.entity.WalletStatus;
import com.mockinvestment.security.global.jpa.BaseTimeEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 증권 계좌 (사용자 x 종목마다 1개, UNIQUE(user_id, stock_id)). 처음 매수가 체결될 때 만들어진다.
 * 평단가는 저장하지 않는다. total_buy_amount / quantity 로 계산한다 (파생값 미저장 원칙).
 */
@Entity
@Table(name = "stock_wallet")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class StockWallet extends BaseTimeEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "stock_id", nullable = false)
    private Long stockId;

    /** 보유 수량 */
    @Column(nullable = false)
    private Long quantity;

    /** 매도 주문에 묶인 수량. 매도 가능 = quantity - tiedQuantity */
    @Column(name = "tied_quantity", nullable = false)
    private Long tiedQuantity;

    /** 총 매입금액 */
    @Column(name = "total_buy_amount", nullable = false)
    private Long totalBuyAmount;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private WalletStatus status;

    @Version
    @Column(nullable = false)
    private Long version;

    public static StockWallet open(Long userId, Long stockId) {
        StockWallet wallet = new StockWallet();
        wallet.userId = userId;
        wallet.stockId = stockId;
        wallet.quantity = 0L;
        wallet.tiedQuantity = 0L;
        wallet.totalBuyAmount = 0L;
        wallet.status = WalletStatus.ACTIVE;
        return wallet;
    }

    /** 매수 체결분 입고. 거래 후 보유 수량을 반환한다 (history 의 quantity_after 기록용) */
    public long buyIn(long quantity, long paidAmount) {
        if (quantity <= 0 || paidAmount <= 0) {
            throw new IllegalArgumentException("quantity and paid amount must be positive");
        }
        this.quantity += quantity;
        this.totalBuyAmount += paidAmount;
        return this.quantity;
    }
}
