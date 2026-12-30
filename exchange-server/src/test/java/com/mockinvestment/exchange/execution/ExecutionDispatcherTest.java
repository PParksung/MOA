package com.mockinvestment.exchange.execution;

import com.mockinvestment.exchange.orderbook.dto.AddOrderRequest;
import com.mockinvestment.exchange.orderbook.dto.Execution;
import com.mockinvestment.exchange.orderbook.dto.QuoteRequest;
import com.mockinvestment.exchange.orderbook.dto.Side;
import com.mockinvestment.exchange.orderbook.service.OrderBookService;
import com.mockinvestment.exchange.support.RedisIntegrationTest;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 체결이 전달 대기 목록에 남고, security-server 로 순서대로 전달되는지. security-server 는 가짜(securityClient) */
class ExecutionDispatcherTest extends RedisIntegrationTest {

    private static final long STOCK = 1L;

    @Autowired OrderBookService orderBook;
    @Autowired ExecutionDispatcher dispatcher;

    private void buy(long orderId, long quantity) {
        orderBook.add(new AddOrderRequest(orderId, STOCK, Side.BUY, 70_000L, quantity));
    }

    private List<Execution> ask(long price, long quantity) {
        return orderBook.match(new QuoteRequest(STOCK, price, quantity, 1L, 0L));
    }

    private void securityAccepts() {
        when(securityClient.report(any())).thenReturn(SecurityClient.Result.ACCEPTED);
    }

    private List<Execution> reported(int times) {
        ArgumentCaptor<Execution> captor = ArgumentCaptor.forClass(Execution.class);
        verify(securityClient, times(times)).report(captor.capture());
        return captor.getAllValues();
    }

    @Test
    void 체결되면_전달_대기_목록에_같은_내용이_남는다() {
        buy(1, 5);
        buy(2, 5);

        List<Execution> executions = ask(69_900, 7);

        assertThat(dispatcher.pendingCount()).isEqualTo(2);
        List<String> entries = redis.opsForList().range(ExecutionDispatcher.OUTBOX, 0, -1);
        assertThat(entries).hasSize(2);
        assertThat(ExecutionDispatcher.parse(entries.get(0))).isEqualTo(executions.get(0));
        assertThat(ExecutionDispatcher.parse(entries.get(1))).isEqualTo(executions.get(1));
        assertThat(executions.get(1)).isEqualTo(
                new Execution(executions.get(1).executionId(), 2L, Side.BUY, 69_900, 2));
    }

    @Test
    void 체결이_없으면_전달_대기_목록에_아무것도_넣지_않는다() {
        buy(1, 5);
        ask(70_100, 10);

        assertThat(dispatcher.pendingCount()).isZero();
        assertThat(dispatcher.dispatch()).isZero();
        verify(securityClient, never()).report(any());
    }

    @Test
    void 전달하면_체결된_순서대로_보내고_목록을_비운다() {
        securityAccepts();
        buy(1, 5);
        buy(2, 5);
        buy(3, 5);
        ask(70_000, 5);
        ask(70_000, 10);

        assertThat(dispatcher.dispatch()).isEqualTo(3);

        assertThat(reported(3)).extracting(Execution::orderId).containsExactly(1L, 2L, 3L);
        assertThat(dispatcher.pendingCount()).isZero();
        assertThat(dispatcher.deadCount()).isZero();
    }

    @Test
    void 응답이_없으면_목록에_그대로_두고_복구된_뒤_같은_체결부터_다시_보낸다() {
        buy(1, 5);
        buy(2, 5);
        List<Execution> executions = ask(70_000, 10);
        when(securityClient.report(any())).thenThrow(new SecurityUnavailableException("down", null));

        assertThat(dispatcher.dispatch()).isZero();
        assertThat(dispatcher.dispatch()).isZero();
        assertThat(dispatcher.pendingCount()).isEqualTo(2); // 하나도 잃지 않는다
        verify(securityClient, times(2)).report(executions.get(0)); // 맨 앞에서 멈추고 뒤 체결을 먼저 보내지 않는다

        reset(securityClient);
        securityAccepts();
        assertThat(dispatcher.dispatch()).isEqualTo(2);

        assertThat(reported(2)).containsExactlyElementsOf(executions);
        assertThat(dispatcher.pendingCount()).isZero();
    }

    @Test
    void 중간에_응답이_끊기면_보낸_것만_빠지고_나머지는_남는다() {
        buy(1, 5);
        buy(2, 5);
        buy(3, 5);
        List<Execution> executions = ask(70_000, 15);
        when(securityClient.report(executions.get(0))).thenReturn(SecurityClient.Result.ACCEPTED);
        when(securityClient.report(executions.get(1))).thenThrow(new SecurityUnavailableException("down", null));

        assertThat(dispatcher.dispatch()).isEqualTo(1);

        assertThat(dispatcher.pendingCount()).isEqualTo(2);
        assertThat(ExecutionDispatcher.parse(redis.opsForList().index(ExecutionDispatcher.OUTBOX, 0)))
                .isEqualTo(executions.get(1));
    }

    @Test
    void 거부된_체결은_따로_보관하고_다음_체결은_계속_보낸다() {
        buy(1, 5);
        buy(2, 5);
        buy(3, 5);
        List<Execution> executions = ask(70_000, 15);
        securityAccepts();
        when(securityClient.report(argThat(e -> e != null && e.orderId() == 2L))).thenReturn(SecurityClient.Result.REJECTED);

        assertThat(dispatcher.dispatch()).isEqualTo(3);

        assertThat(dispatcher.pendingCount()).isZero();
        assertThat(dispatcher.deadCount()).isEqualTo(1);
        assertThat(ExecutionDispatcher.parse(redis.opsForList().index(ExecutionDispatcher.DEAD, 0)))
                .isEqualTo(executions.get(1));
    }

    @Test
    void 다른_서버가_전달_잠금을_쥐고_있으면_아무것도_보내지_않고_그_잠금도_건드리지_않는다() {
        securityAccepts();
        buy(1, 5);
        ask(70_000, 5);
        redis.opsForValue().set(ExecutionDispatcher.LOCK, "other-server-token");

        assertThat(dispatcher.dispatch()).isZero();

        verify(securityClient, never()).report(any());
        assertThat(dispatcher.pendingCount()).isEqualTo(1);
        assertThat(redis.opsForValue().get(ExecutionDispatcher.LOCK)).isEqualTo("other-server-token");
    }

    @Test
    void 전달이_끝나면_잠금을_풀고_실패로_끝나도_푼다() {
        buy(1, 5);
        ask(70_000, 5);
        when(securityClient.report(any())).thenThrow(new SecurityUnavailableException("down", null));
        dispatcher.dispatch();
        assertThat(redis.hasKey(ExecutionDispatcher.LOCK)).isFalse();

        reset(securityClient);
        when(securityClient.report(any())).thenThrow(new IllegalStateException("unexpected"));
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> dispatcher.dispatch())
                .isInstanceOf(IllegalStateException.class);
        assertThat(redis.hasKey(ExecutionDispatcher.LOCK)).isFalse();
        assertThat(dispatcher.pendingCount()).isEqualTo(1); // 보내지 못한 체결은 그대로 남는다
    }

    @Test
    void 잠금의_만료_시간이_걸려_있어_잠금을_쥔_서버가_죽어도_영원히_막히지_않는다() {
        securityAccepts();
        buy(1, 5);
        ask(70_000, 5);
        when(securityClient.report(any())).thenAnswer(invocation -> {
            Long ttl = redis.getExpire(ExecutionDispatcher.LOCK); // 전달 도중의 잠금
            assertThat(ttl).isBetween(1L, 30L);
            return SecurityClient.Result.ACCEPTED;
        });

        assertThat(dispatcher.dispatch()).isEqualTo(1);
    }

    @Test
    void 전달이_동시에_여러_번_불려도_체결마다_한_번만_보낸다() throws Exception {
        securityAccepts();
        for (long id = 1; id <= 50; id++) {
            buy(id, 1);
        }
        ask(70_000, 50);

        ExecutorService pool = Executors.newFixedThreadPool(8);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Integer>> futures = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            futures.add(pool.submit(() -> {
                start.await();
                return dispatcher.dispatch();
            }));
        }
        start.countDown();
        int handled = 0;
        for (Future<Integer> future : futures) handled += future.get();
        pool.shutdown();

        assertThat(handled).isEqualTo(50);
        assertThat(reported(50)).extracting(Execution::executionId).doesNotHaveDuplicates();
        assertThat(dispatcher.pendingCount()).isZero();
    }
}
