package com.mockinvestment.security.domain.order.service;

import com.mockinvestment.security.domain.cashwallet.entity.CashTxType;
import com.mockinvestment.security.domain.cashwallet.entity.CashWallet;
import com.mockinvestment.security.domain.cashwallet.entity.CashWalletHistory;
import com.mockinvestment.security.domain.cashwallet.entity.WalletStatus;
import com.mockinvestment.security.domain.cashwallet.repository.CashWalletHistoryRepository;
import com.mockinvestment.security.domain.cashwallet.repository.CashWalletRepository;
import com.mockinvestment.security.domain.order.dto.BuyOrderRequest;
import com.mockinvestment.security.domain.order.dto.OrderResponse;
import com.mockinvestment.security.domain.order.entity.Order;
import com.mockinvestment.security.domain.order.entity.OrderSide;
import com.mockinvestment.security.domain.order.repository.OrderRepository;
import com.mockinvestment.security.domain.stock.entity.Stock;
import com.mockinvestment.security.domain.stock.repository.StockRepository;
import com.mockinvestment.security.global.exception.BusinessException;
import com.mockinvestment.security.global.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

@Service
@RequiredArgsConstructor
public class OrderService {

    private static final int MAX_IDEMPOTENCY_KEY_LENGTH = 64;

    private final OrderRepository orderRepository;
    private final StockRepository stockRepository;
    private final CashWalletRepository cashWalletRepository;
    private final CashWalletHistoryRepository historyRepository;

    /** created = false 면 같은 멱등성 키로 이미 접수된 주문을 그대로 돌려준 것 */
    public record Result(OrderResponse order, boolean created) {
    }

    /**
     * 매수 주문 접수. 주문 금액(가격 x 수량)을 계좌의 묶인 금액으로 옮기고 주문을 PENDING 으로 저장한다.
     * 주문 저장, 금액 묶기, 원장 기록은 한 트랜잭션이라 하나라도 실패하면 전부 취소된다.
     *
     * 순서가 중요하다: DB 를 읽는 첫 동작이 계좌 행 잠금(SELECT ... FOR UPDATE)이어야 한다.
     * - 같은 사용자의 주문은 이 잠금에서 줄을 서므로, 잔액 확인과 묶기 사이에 다른 주문이 끼어들 수 없다.
     *   잠금 없이 "잔액 읽기 → 확인 → 쓰기"를 하면 동시에 온 두 주문이 같은 잔액을 보고 둘 다 통과한다.
     * - MySQL(REPEATABLE READ)은 트랜잭션의 첫 일반 조회 시점으로 읽기 기준을 고정한다. 잠금을 얻은 뒤에
     *   멱등성 키를 조회해야 먼저 끝난 같은 키의 주문이 보인다. 잠금 전에 조회하면 둘 다 "없음"을 본다.
     */
    @Transactional
    public Result placeBuyOrder(Long userId, String idempotencyKey, BuyOrderRequest request) {
        long price = request.price();
        long quantity = request.quantity();
        long amount = validateAndGetAmount(idempotencyKey, price, quantity);

        CashWallet wallet = cashWalletRepository.findByUserIdForUpdate(userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.CASH_WALLET_NOT_FOUND));

        Stock stock = stockRepository.findByCode(request.stockCode())
                .orElseThrow(() -> new BusinessException(ErrorCode.STOCK_NOT_FOUND));

        Optional<Order> existing = orderRepository.findByUserIdAndIdempotencyKey(userId, idempotencyKey);
        if (existing.isPresent()) {
            // 응답을 못 받은 클라이언트의 재시도. 금액을 다시 묶지 않고 처음 결과를 돌려준다
            if (!existing.get().isSameRequest(stock.getId(), OrderSide.BUY, price, quantity)) {
                throw new BusinessException(ErrorCode.IDEMPOTENCY_KEY_REUSED);
            }
            return new Result(OrderResponse.of(existing.get(), stock.getCode()), false);
        }

        if (wallet.getStatus() != WalletStatus.ACTIVE) {
            throw new BusinessException(ErrorCode.CASH_WALLET_NOT_ACTIVE);
        }
        if (wallet.getAvailableBalance() < amount) {
            throw new BusinessException(ErrorCode.INSUFFICIENT_BALANCE);
        }

        Order order = orderRepository.save(Order.buy(userId, stock.getId(), price, quantity, idempotencyKey));
        long balanceAfter = wallet.lockForBuy(amount);
        historyRepository.save(CashWalletHistory.of(
                wallet.getId(), CashTxType.BUY_LOCK, amount, balanceAfter, order.getId()));

        return new Result(OrderResponse.of(order, stock.getCode()), true);
    }

    /** DB 를 건드리기 전에 끝낼 수 있는 검사. 주문 금액을 돌려준다 */
    private long validateAndGetAmount(String idempotencyKey, long price, long quantity) {
        if (idempotencyKey == null || idempotencyKey.isBlank() || idempotencyKey.length() > MAX_IDEMPOTENCY_KEY_LENGTH) {
            throw new BusinessException(ErrorCode.INVALID_IDEMPOTENCY_KEY);
        }
        if (!TickSize.isValid(price)) {
            throw new BusinessException(ErrorCode.INVALID_TICK_SIZE);
        }
        try {
            return Math.multiplyExact(price, quantity); // long 범위를 넘으면 음수로 뒤집혀 잔액 검사를 통과할 수 있다
        } catch (ArithmeticException e) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
    }
}
