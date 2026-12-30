package com.mockinvestment.security.domain.concurrency;

import com.mockinvestment.security.domain.cashwallet.entity.CashWallet;
import com.mockinvestment.security.domain.cashwallet.repository.CashWalletRepository;
import com.mockinvestment.security.domain.order.repository.OrderRepository;
import com.mockinvestment.security.domain.user.repository.UserRepository;
import com.mockinvestment.security.support.TradingTestSupport;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 누군가 계좌 행 잠금을 오래 잡고 있을 때의 동작. 테스트 환경의 잠금 대기 제한은 2초다.
 */
class LockTimeoutIntegrationTest extends TradingTestSupport {

    @Autowired TransactionTemplate transactionTemplate;
    @Autowired UserRepository userRepository;
    @Autowired CashWalletRepository cashWalletRepository;
    @Autowired OrderRepository orderRepository;

    /** 다른 트랜잭션이 이 사용자의 계좌 행을 잠근 채로 release 가 풀릴 때까지 붙잡는다 */
    private Future<?> holdWalletLock(Long userId, CountDownLatch locked, CountDownLatch release) {
        ExecutorService holder = Executors.newSingleThreadExecutor();
        Future<?> future = holder.submit(() -> transactionTemplate.executeWithoutResult(tx -> {
            cashWalletRepository.findByUserIdForUpdate(userId).orElseThrow();
            locked.countDown();
            try {
                release.await(30, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }));
        holder.shutdown();
        return future;
    }

    @Test
    void 계좌_잠금을_제한_시간_안에_못_얻으면_503이고_아무것도_반영되지_않는다() throws Exception {
        String token = signupAndLogin("locktimeout@test.com");
        Long userId = userRepository.findByEmail("locktimeout@test.com").orElseThrow().getId();
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Future<?> holder = holdWalletLock(userId, locked, release);
        locked.await();

        String key = UUID.randomUUID().toString();
        long started = System.nanoTime();
        buy(token, key, 70_000, 10)
                .andExpect(status().isServiceUnavailable())
                .andExpect(header().string("Retry-After", "1"))
                .andExpect(jsonPath("$.message").value("temporarily unavailable, retry later"));
        long waitedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);

        assertThat(waitedMs).isBetween(1_500L, 6_000L); // 기본값 50초가 아니라 설정한 2초쯤 기다리고 끝난다
        assertThat(orderRepository.count()).isZero();
        CashWallet wallet = cashWalletRepository.findByUserId(userId).orElseThrow();
        assertThat(wallet.getTiedBalance()).isZero();

        release.countDown();
        holder.get();

        // 잠금이 풀린 뒤 같은 키로 다시 보내면 정상 접수된다
        buy(token, key, 70_000, 10).andExpect(status().isCreated());
        assertThat(cashWalletRepository.findByUserId(userId).orElseThrow().getTiedBalance()).isEqualTo(700_000);
    }

    @Test
    void 체결_반영도_잠금을_못_얻으면_503이고_나중에_같은_체결을_다시_보내면_한_번만_반영된다() throws Exception {
        String token = signupAndLogin("locktimeout2@test.com");
        Long userId = userRepository.findByEmail("locktimeout2@test.com").orElseThrow().getId();
        Long orderId = buyAndGetId(token, 70_000, 10);
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Future<?> holder = holdWalletLock(userId, locked, release);
        locked.await();

        String executionId = UUID.randomUUID().toString();
        execute(executionId, orderId, 70_000, 10).andExpect(status().isServiceUnavailable());
        assertThat(orderRepository.findById(orderId).orElseThrow().getFilledQuantity()).isZero();

        release.countDown();
        holder.get();

        execute(executionId, orderId, 70_000, 10).andExpect(status().isCreated());
        execute(executionId, orderId, 70_000, 10).andExpect(status().isOk());
        assertThat(cashWalletRepository.findByUserId(userId).orElseThrow().getBalance()).isEqualTo(INITIAL - 700_000);
    }

    @Test
    void 한_사용자의_계좌가_잠겨_있어도_다른_사용자의_주문은_기다리지_않는다() throws Exception {
        String blockedToken = signupAndLogin("blocked@test.com");
        String otherToken = signupAndLogin("other@test.com");
        Long blockedUserId = userRepository.findByEmail("blocked@test.com").orElseThrow().getId();
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Future<?> holder = holdWalletLock(blockedUserId, locked, release);
        locked.await();

        long started = System.nanoTime();
        buy(otherToken, UUID.randomUUID().toString(), 70_000, 10).andExpect(status().isCreated());
        long waitedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);

        assertThat(waitedMs).isLessThan(1_500L); // 잠금 단위가 사용자별 계좌 행이라 서로 막지 않는다
        release.countDown();
        holder.get();
        assertThat(blockedToken).isNotEmpty();
    }
}
