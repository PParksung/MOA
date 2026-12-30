package com.mockinvestment.security.domain.cashwallet.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.mockinvestment.security.domain.cashwallet.entity.CashTxType;
import com.mockinvestment.security.domain.cashwallet.entity.CashWalletHistory;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 거래내역 한 페이지. next_cursor 가 null 이면 마지막 페이지다.
 * 다음 페이지는 ?cursor={next_cursor} 로 요청한다.
 * 전역 설정(non_null)은 null 필드를 응답에서 빼지만, next_cursor 는 "없음"도 의미가 있는 값이라 항상 내려준다.
 */
public record CashHistoryResponse(
        List<Item> items,
        @JsonInclude(JsonInclude.Include.ALWAYS) Long nextCursor
) {

    public record Item(
            Long id,
            CashTxType type,
            long amount,
            long balanceAfter,
            Long relatedOrderId,
            LocalDateTime createdAt
    ) {
        public static Item from(CashWalletHistory history) {
            return new Item(history.getId(), history.getType(), history.getAmount(), history.getBalanceAfter(),
                    history.getRelatedOrderId(), history.getCreatedAt());
        }
    }
}
