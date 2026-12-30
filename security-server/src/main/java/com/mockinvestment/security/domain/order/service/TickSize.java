package com.mockinvestment.security.domain.order.service;

/**
 * 호가 단위. 주문 가격은 가격대별로 정해진 단위의 배수여야 한다 (한국거래소 2023년 통합 호가단위).
 *   2,000원 미만 1원 / 5,000원 미만 5원 / 20,000원 미만 10원 / 50,000원 미만 50원
 *   200,000원 미만 100원 / 500,000원 미만 500원 / 500,000원 이상 1,000원
 */
public final class TickSize {

    private TickSize() {
    }

    public static long of(long price) {
        if (price < 2_000) return 1;
        if (price < 5_000) return 5;
        if (price < 20_000) return 10;
        if (price < 50_000) return 50;
        if (price < 200_000) return 100;
        if (price < 500_000) return 500;
        return 1_000;
    }

    public static boolean isValid(long price) {
        return price > 0 && price % of(price) == 0;
    }
}
