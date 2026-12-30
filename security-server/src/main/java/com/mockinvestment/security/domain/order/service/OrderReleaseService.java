package com.mockinvestment.security.domain.order.service;

import com.mockinvestment.security.domain.cashwallet.entity.CashTxType;
import com.mockinvestment.security.domain.cashwallet.entity.CashWallet;
import com.mockinvestment.security.domain.cashwallet.entity.CashWalletHistory;
import com.mockinvestment.security.domain.cashwallet.repository.CashWalletHistoryRepository;
import com.mockinvestment.security.domain.cashwallet.repository.CashWalletRepository;
import com.mockinvestment.security.domain.order.entity.Order;
import com.mockinvestment.security.domain.order.repository.OrderRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

/**
 * 대기열에 없는 매수 주문을 취소하고 묶은 금액을 되돌린다 (접수의 반대 동작).
 */
@Service
@RequiredArgsConstructor
public class OrderReleaseService {

    private final OrderRepository orderRepository;
    private final CashWalletRepository cashWalletRepository;
    private final CashWalletHistoryRepository historyRepository;

    /**
     * 주문 취소 + 남은 수량만큼 묶인 금액 해제 + 원장 기록을 한 트랜잭션으로 한다.
     * 잠금 순서는 접수·체결과 같게 현금 계좌 → 주문. 체결이 동시에 와도 한쪽이 끝난 뒤의 상태를 보고 판단한다.
     * READ_COMMITTED: 잠금을 기다리는 동안 커밋된 체결을 잠금 뒤에 읽기 위해서다.
     *
     * 부르는 쪽은 주문이 대기열에 없다는 것을 확인한 뒤에 불러야 한다 (exchange-server 의 거부 또는 대기열에서 뺐다는 응답).
     * 그사이 일부가 체결됐다면 체결된 수량은 그대로 두고 남은 수량만 취소한다.
     *
     * @return true 면 이번에 취소했다. 이미 닫힌 주문(체결 완료·취소)이면 false
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public boolean release(Long orderId) {
        Optional<Long> userId = orderRepository.findUserIdById(orderId);
        if (userId.isEmpty()) {
            return false;
        }
        CashWallet wallet = cashWalletRepository.findByUserIdForUpdate(userId.get()).orElseThrow();
        Order order = orderRepository.findByIdForUpdate(orderId).orElseThrow();
        if (!order.isOpen()) {
            return false;
        }

        long amount = order.getPrice() * order.getRemainingQuantity();
        order.cancel();
        long balanceAfter = wallet.unlockForBuy(amount);
        historyRepository.save(CashWalletHistory.of(
                wallet.getId(), CashTxType.BUY_UNLOCK, amount, balanceAfter, order.getId()));
        return true;
    }
}
