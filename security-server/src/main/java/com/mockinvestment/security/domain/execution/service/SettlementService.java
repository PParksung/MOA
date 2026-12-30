package com.mockinvestment.security.domain.execution.service;

import com.mockinvestment.security.domain.cashwallet.entity.CashTxType;
import com.mockinvestment.security.domain.cashwallet.entity.CashWallet;
import com.mockinvestment.security.domain.cashwallet.entity.CashWalletHistory;
import com.mockinvestment.security.domain.cashwallet.repository.CashWalletHistoryRepository;
import com.mockinvestment.security.domain.cashwallet.repository.CashWalletRepository;
import com.mockinvestment.security.domain.execution.dto.ExecutionRequest;
import com.mockinvestment.security.domain.execution.dto.ExecutionResponse;
import com.mockinvestment.security.domain.execution.entity.Match;
import com.mockinvestment.security.domain.execution.repository.MatchRepository;
import com.mockinvestment.security.domain.order.entity.Order;
import com.mockinvestment.security.domain.order.entity.OrderSide;
import com.mockinvestment.security.domain.order.repository.OrderRepository;
import com.mockinvestment.security.domain.stockwallet.entity.StockTxType;
import com.mockinvestment.security.domain.stockwallet.entity.StockWallet;
import com.mockinvestment.security.domain.stockwallet.entity.StockWalletHistory;
import com.mockinvestment.security.domain.stockwallet.repository.StockWalletHistoryRepository;
import com.mockinvestment.security.domain.stockwallet.repository.StockWalletRepository;
import com.mockinvestment.security.global.exception.BusinessException;
import com.mockinvestment.security.global.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

/**
 * 체결 결과 반영. 체결 1건이 주문, 현금 계좌, 증권 계좌, 원장 2개, 체결 내역을 함께 바꾼다.
 * 전부 한 트랜잭션이라 중간에 실패하면 아무것도 바뀌지 않는다 (돈만 빠지고 주식이 안 들어오는 일이 없다).
 */
@Service
@RequiredArgsConstructor
public class SettlementService {

    private final OrderRepository orderRepository;
    private final CashWalletRepository cashWalletRepository;
    private final CashWalletHistoryRepository cashHistoryRepository;
    private final StockWalletRepository stockWalletRepository;
    private final StockWalletHistoryRepository stockHistoryRepository;
    private final MatchRepository matchRepository;

    /** created = false 면 이미 반영된 체결을 다시 받은 것 */
    public record Result(ExecutionResponse response, boolean created) {
    }

    /**
     * 매수 체결 반영.
     *
     * 잠금 순서는 주문 접수와 같다: 현금 계좌 행 → 주문 행. 한 사용자의 주문 접수·체결이 전부 계좌 잠금에서
     * 줄을 서므로 순서가 엇갈려 데드락이 날 일이 없다.
     *
     * READ_COMMITTED 를 쓰는 이유: 계좌를 잠그려면 주문의 사용자 id 를 먼저 읽어야 한다. MySQL 기본값
     * (REPEATABLE READ)은 이 첫 조회 시점으로 읽기 기준이 고정돼, 잠금을 기다리는 동안 먼저 반영된 같은
     * 체결(execution_id)이 뒤의 중복 검사에서 보이지 않는다. READ_COMMITTED 는 조회마다 최신 커밋을 본다.
     * 중복 검사를 놓치더라도 uk_matches_execution 이 마지막에 막는다.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Result settleBuy(ExecutionRequest request) {
        // 엔티티가 아니라 id 값만 읽는다. 엔티티를 먼저 읽어 두면 뒤의 잠금 조회가 캐시된 옛 상태를 돌려준다
        Long userId = orderRepository.findUserIdById(request.orderId())
                .orElseThrow(() -> new BusinessException(ErrorCode.ORDER_NOT_FOUND));

        CashWallet cashWallet = cashWalletRepository.findByUserIdForUpdate(userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.CASH_WALLET_NOT_FOUND));
        Order order = orderRepository.findByIdForUpdate(request.orderId())
                .orElseThrow(() -> new BusinessException(ErrorCode.ORDER_NOT_FOUND));

        Optional<Match> applied = matchRepository.findByExecutionId(request.executionId());
        if (applied.isPresent()) {
            if (!applied.get().getOrderId().equals(order.getId())) {
                throw new BusinessException(ErrorCode.EXECUTION_ID_REUSED);
            }
            return new Result(toResponse(applied.get(), order), false);
        }

        long price = request.price();
        long quantity = request.quantity();
        if (order.getSide() != OrderSide.BUY || !order.isOpen()) {
            throw new BusinessException(ErrorCode.ORDER_NOT_OPEN);
        }
        if (quantity > order.getRemainingQuantity()) {
            throw new BusinessException(ErrorCode.EXECUTION_EXCEEDS_REMAINING);
        }
        if (price > order.getPrice()) {
            throw new BusinessException(ErrorCode.EXECUTION_PRICE_ABOVE_LIMIT); // 매수는 지정가보다 비싸게 체결될 수 없다
        }

        // 접수 때 지정가 기준으로 묶었으므로 같은 기준으로 푼다. 실제로 나가는 돈은 체결가 기준이다.
        // 지정가보다 싸게 체결되면 그 차액은 따로 돌려주는 동작 없이 사용 가능 금액으로 돌아온다.
        long lockedAmount = order.getPrice() * quantity;
        long paidAmount = price * quantity;

        order.fill(quantity);
        order.markSubmitted(java.time.LocalDateTime.now());
        long balanceAfter = cashWallet.settleBuy(lockedAmount, paidAmount);
        cashHistoryRepository.save(CashWalletHistory.of(
                cashWallet.getId(), CashTxType.BUY_SETTLE, paidAmount, balanceAfter, order.getId()));

        // 같은 사용자의 체결은 위의 계좌 잠금으로 한 줄이라, 계좌가 없을 때 둘이 동시에 만들 수 없다
        StockWallet stockWallet = stockWalletRepository.findByUserIdAndStockId(userId, order.getStockId())
                .orElseGet(() -> stockWalletRepository.save(StockWallet.open(userId, order.getStockId())));
        long quantityAfter = stockWallet.buyIn(quantity, paidAmount);
        stockHistoryRepository.save(StockWalletHistory.of(
                stockWallet.getId(), StockTxType.BUY_IN, quantity, quantityAfter, order.getId()));

        Match match = matchRepository.save(Match.of(
                request.executionId(), order.getId(), userId, order.getStockId(), OrderSide.BUY, price, quantity));
        return new Result(toResponse(match, order), true);
    }

    private static ExecutionResponse toResponse(Match match, Order order) {
        return new ExecutionResponse(match.getId(), order.getId(), order.getStatus(), order.getFilledQuantity());
    }
}
