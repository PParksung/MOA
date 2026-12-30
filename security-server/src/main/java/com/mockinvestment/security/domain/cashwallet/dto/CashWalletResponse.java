package com.mockinvestment.security.domain.cashwallet.dto;

import com.mockinvestment.security.domain.cashwallet.entity.CashWallet;
import com.mockinvestment.security.domain.cashwallet.entity.WalletStatus;

/**
 * 현금 계좌 잔액. available_balance(출금·주문 가능 금액)는 저장하지 않는 파생값이라 응답에서 계산해 준다.
 */
public record CashWalletResponse(
        String accountNo,
        long balance,
        long tiedBalance,
        long availableBalance,
        WalletStatus status
) {
    public static CashWalletResponse of(CashWallet wallet, String plainAccountNo) {
        return new CashWalletResponse(plainAccountNo, wallet.getBalance(), wallet.getTiedBalance(),
                wallet.getAvailableBalance(), wallet.getStatus());
    }
}
