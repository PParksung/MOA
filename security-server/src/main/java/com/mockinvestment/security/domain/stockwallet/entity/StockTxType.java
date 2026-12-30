package com.mockinvestment.security.domain.stockwallet.entity;

/** 증권 입출고 유형 (stock_wallet_history.type) */
public enum StockTxType {
    /** 매수 체결 - 입고 */
    BUY_IN,
    /** 매도 체결 - 출고 */
    SELL_OUT,
    /** 매도 주문 접수 - 수량 묶음 */
    SELL_LOCK,
    /** 매도 주문 취소 - 묶인 수량 해제 */
    SELL_UNLOCK
}
