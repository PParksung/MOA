package com.mockinvestment.security.domain.order.entity;

public enum OrderStatus {
    /** 접수됨, 아직 체결 없음 */
    PENDING,
    /** 일부 체결 */
    PARTIAL,
    /** 전량 체결 */
    FILLED,
    /** 취소됨 */
    CANCELLED
}
