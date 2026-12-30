package com.mockinvestment.security.domain.cashwallet.controller;

import com.mockinvestment.security.domain.cashwallet.dto.CashHistoryResponse;
import com.mockinvestment.security.domain.cashwallet.dto.CashWalletResponse;
import com.mockinvestment.security.domain.cashwallet.service.CashWalletQueryService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 현금 계좌 조회 API. 로그인한 본인 계좌만 조회한다.
 */
@RestController
@RequestMapping("/api/v1/cash")
@RequiredArgsConstructor
public class CashWalletController {

    private final CashWalletQueryService cashWalletQueryService;

    /** 잔액 조회: 예치금 / 매수 주문에 묶인 금액 / 사용 가능 금액 */
    @GetMapping("/wallet")
    public CashWalletResponse wallet(@AuthenticationPrincipal Long userId) {
        return cashWalletQueryService.getWallet(userId);
    }

    /** 거래내역 조회 (최신순, 커서 페이징). 400 cursor·size 가 숫자가 아님 */
    @GetMapping("/history")
    public CashHistoryResponse history(@AuthenticationPrincipal Long userId,
                                       @RequestParam(required = false) Long cursor,
                                       @RequestParam(required = false) Integer size) {
        return cashWalletQueryService.getHistory(userId, cursor, size);
    }
}
