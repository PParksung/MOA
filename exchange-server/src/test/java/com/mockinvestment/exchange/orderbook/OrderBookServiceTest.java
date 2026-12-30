package com.mockinvestment.exchange.orderbook;

import com.mockinvestment.exchange.orderbook.dto.AddOrderRequest;
import com.mockinvestment.exchange.orderbook.dto.Execution;
import com.mockinvestment.exchange.orderbook.dto.OrderBookResponse;
import com.mockinvestment.exchange.orderbook.dto.QuoteRequest;
import com.mockinvestment.exchange.orderbook.dto.Side;
import com.mockinvestment.exchange.orderbook.service.OrderBookService;
import com.mockinvestment.exchange.support.RedisIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 대기열과 체결 규칙 테스트. 종목 id 는 1, 가격은 삼성전자 근처 값으로 쓴다.
 */
class OrderBookServiceTest extends RedisIntegrationTest {

    private static final long STOCK = 1L;

    @Autowired OrderBookService orderBook;

    private void buy(long orderId, long price, long quantity) {
        assertThat(orderBook.add(new AddOrderRequest(orderId, STOCK, Side.BUY, price, quantity))).isTrue();
    }

    private void sell(long orderId, long price, long quantity) {
        assertThat(orderBook.add(new AddOrderRequest(orderId, STOCK, Side.SELL, price, quantity))).isTrue();
    }

    /** 매도 1호가만 있는 시세 (유저 매수 주문을 체결시킨다) */
    private List<Execution> ask(long price, long quantity) {
        return orderBook.match(new QuoteRequest(STOCK, price, quantity, 1L, 0L));
    }

    /** 매수 1호가만 있는 시세 (유저 매도 주문을 체결시킨다) */
    private List<Execution> bid(long price, long quantity) {
        return orderBook.match(new QuoteRequest(STOCK, Long.MAX_VALUE / 2, 0L, price, quantity));
    }

    private List<OrderBookResponse.Level> bids() {
        return orderBook.getOrderBook(STOCK).bids();
    }

    @Test
    void 주문을_넣으면_가격별로_잔량과_주문_수가_쌓인다() {
        buy(1, 70_000, 10);
        buy(2, 70_000, 5);
        buy(3, 69_900, 7);

        assertThat(bids()).containsExactly(
                new OrderBookResponse.Level(70_000, 15, 2),   // 비싼 가격부터
                new OrderBookResponse.Level(69_900, 7, 1));
    }

    @Test
    void 같은_주문을_다시_넣어도_한_번만_들어간다() {
        buy(1, 70_000, 10);

        assertThat(orderBook.add(new AddOrderRequest(1L, STOCK, Side.BUY, 70_000L, 10L))).isFalse();
        assertThat(bids()).containsExactly(new OrderBookResponse.Level(70_000, 10, 1));
    }

    @Test
    void 매도_호가가_매수_지정가보다_비싸면_체결되지_않는다() {
        buy(1, 70_000, 10);

        assertThat(ask(70_100, 100)).isEmpty();
        assertThat(bids()).containsExactly(new OrderBookResponse.Level(70_000, 10, 1));
    }

    @Test
    void 체결가는_유저가_부른_가격이_아니라_실제_호가다() {
        buy(1, 70_000, 10);

        List<Execution> executions = ask(69_500, 100);

        assertThat(executions).hasSize(1);
        assertThat(executions.get(0).orderId()).isEqualTo(1);
        assertThat(executions.get(0).price()).isEqualTo(69_500);
        assertThat(executions.get(0).quantity()).isEqualTo(10);
        assertThat(executions.get(0).side()).isEqualTo(Side.BUY);
        assertThat(bids()).isEmpty(); // 전량 체결된 가격은 목록에서 사라진다
    }

    @Test
    void 비싸게_부른_매수_주문이_먼저_체결된다() {
        buy(1, 69_900, 10); // 먼저 왔지만 싸게 불렀다
        buy(2, 70_000, 10);

        List<Execution> executions = ask(69_900, 10);

        assertThat(executions).extracting(Execution::orderId).containsExactly(2L);
        assertThat(bids()).containsExactly(new OrderBookResponse.Level(69_900, 10, 1));
    }

    @Test
    void 같은_가격이면_먼저_온_주문부터_체결된다() {
        buy(1, 70_000, 3);
        buy(2, 70_000, 3);
        buy(3, 70_000, 3);

        List<Execution> executions = ask(70_000, 5);

        assertThat(executions).extracting(Execution::orderId).containsExactly(1L, 2L);
        assertThat(executions).extracting(Execution::quantity).containsExactly(3L, 2L);
        // 2번은 1주가 남아 줄 맨 앞을 지키고, 3번은 그대로
        assertThat(bids()).containsExactly(new OrderBookResponse.Level(70_000, 4, 2));
        assertThat(ask(70_000, 1)).extracting(Execution::orderId).containsExactly(2L);
    }

    @Test
    void 실제_호가_잔량까지만_체결되고_나머지는_대기한다() {
        buy(1, 70_000, 100);

        List<Execution> executions = ask(70_000, 30);

        assertThat(executions).extracting(Execution::quantity).containsExactly(30L);
        assertThat(bids()).containsExactly(new OrderBookResponse.Level(70_000, 70, 1));
    }

    @Test
    void 호가_하나로_여러_가격의_주문이_차례로_체결된다() {
        buy(1, 70_200, 5);
        buy(2, 70_100, 5);
        buy(3, 70_000, 5);
        buy(4, 69_900, 5); // 호가보다 싸게 불러 대상이 아니다

        List<Execution> executions = ask(70_000, 12);

        assertThat(executions).extracting(Execution::orderId).containsExactly(1L, 2L, 3L);
        assertThat(executions).extracting(Execution::quantity).containsExactly(5L, 5L, 2L);
        assertThat(executions).allMatch(e -> e.price() == 70_000);
        assertThat(bids()).containsExactly(
                new OrderBookResponse.Level(70_000, 3, 1),
                new OrderBookResponse.Level(69_900, 5, 1));
    }

    @Test
    void 체결마다_execution_id가_다르다() {
        buy(1, 70_000, 5);
        buy(2, 70_000, 5);

        List<Execution> first = ask(70_000, 7);
        List<Execution> second = ask(70_000, 3);

        List<String> ids = new ArrayList<>();
        first.forEach(e -> ids.add(e.executionId()));
        second.forEach(e -> ids.add(e.executionId()));
        assertThat(ids).hasSize(3).doesNotHaveDuplicates().allMatch(id -> id.length() <= 64);
    }

    @Test
    void 매도_주문은_싸게_부른_것부터_실제_매수_호가에_체결된다() {
        sell(1, 70_200, 5);
        sell(2, 70_000, 5);
        sell(3, 70_100, 5);

        List<Execution> executions = bid(70_100, 8);

        assertThat(executions).extracting(Execution::orderId).containsExactly(2L, 3L);
        assertThat(executions).extracting(Execution::quantity).containsExactly(5L, 3L);
        assertThat(executions).allMatch(e -> e.price() == 70_100 && e.side() == Side.SELL);
        assertThat(orderBook.getOrderBook(STOCK).asks()).containsExactly(
                new OrderBookResponse.Level(70_100, 2, 1),   // 싼 가격부터
                new OrderBookResponse.Level(70_200, 5, 1));
    }

    @Test
    void 매수_주문과_매도_주문은_서로_체결되지_않는다() {
        buy(1, 70_000, 5);
        sell(2, 69_000, 5); // 유저끼리는 가격이 맞아도 체결하지 않는다. 상대는 항상 실제 호가다

        assertThat(orderBook.getOrderBook(STOCK).bids()).hasSize(1);
        assertThat(orderBook.getOrderBook(STOCK).asks()).hasSize(1);
    }

    @Test
    void 취소하면_대기열에서_빠지고_남은_수량을_돌려준다() {
        buy(1, 70_000, 10);
        buy(2, 70_000, 5);

        assertThat(orderBook.cancel(1L)).isEqualTo(10);

        assertThat(bids()).containsExactly(new OrderBookResponse.Level(70_000, 5, 1));
        assertThat(ask(70_000, 100)).extracting(Execution::orderId).containsExactly(2L);
    }

    @Test
    void 일부_체결된_주문을_취소하면_남은_수량만_빠진다() {
        buy(1, 70_000, 10);
        ask(70_000, 4);

        assertThat(orderBook.cancel(1L)).isEqualTo(6);
        assertThat(bids()).isEmpty();
    }

    @Test
    void 대기열에_없는_주문을_취소하면_음수를_돌려준다() {
        buy(1, 70_000, 10);
        ask(70_000, 10); // 전량 체결

        assertThat(orderBook.cancel(1L)).isEqualTo(-1);
        assertThat(orderBook.cancel(999L)).isEqualTo(-1);
    }

    @Test
    void 전부_체결되면_Redis에_키가_남지_않는다() {
        buy(1, 70_000, 10);
        buy(2, 69_900, 10);
        ask(69_900, 20);

        assertThat(redis.keys("ob:*")).isEmpty();
    }

    @Test
    void 시세가_동시에_몰려도_주문_수량보다_많이_체결되지_않는다() throws Exception {
        // 10주짜리 매수 주문 30건(총 300주)에 1~3주짜리 시세 400건을 동시에 보낸다 (총 800주)
        Map<Long, Long> ordered = new ConcurrentHashMap<>();
        for (long id = 1; id <= 30; id++) {
            buy(id, 70_000 + (id % 3) * 100, 10);
            ordered.put(id, 10L);
        }

        int quotes = 400;
        ExecutorService pool = Executors.newFixedThreadPool(32);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<List<Execution>>> futures = new ArrayList<>();
        for (int i = 0; i < quotes; i++) {
            long quantity = 1 + (i % 3);
            Callable<List<Execution>> call = () -> {
                start.await();
                return ask(70_000, quantity);
            };
            futures.add(pool.submit(call));
        }
        start.countDown();

        Map<Long, Long> filled = new ConcurrentHashMap<>();
        List<String> executionIds = new ArrayList<>();
        for (Future<List<Execution>> future : futures) {
            for (Execution e : future.get()) {
                filled.merge(e.orderId(), e.quantity(), Long::sum);
                executionIds.add(e.executionId());
            }
        }
        pool.shutdown();

        assertThat(filled).isEqualTo(ordered);                     // 주문마다 정확히 10주, 초과 체결 없음
        assertThat(executionIds).doesNotHaveDuplicates();
        assertThat(redis.keys("ob:*")).isEmpty();
    }

    @Test
    void 주문_추가와_체결과_취소가_동시에_일어나도_수량이_맞는다() throws Exception {
        int orders = 200; // 5주짜리 주문 200건 추가, 그 사이 시세 200건(3주씩), 짝수 주문은 취소 시도
        ExecutorService pool = Executors.newFixedThreadPool(32);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Long>> filledFutures = new ArrayList<>();
        List<Future<Long>> cancelledFutures = new ArrayList<>();

        for (int i = 1; i <= orders; i++) {
            long id = i;
            pool.submit(() -> {
                start.await();
                return orderBook.add(new AddOrderRequest(id, STOCK, Side.BUY, 70_000L, 5L));
            });
            filledFutures.add(pool.submit(() -> {
                start.await();
                return ask(70_000, 3).stream().mapToLong(Execution::quantity).sum();
            }));
            if (id % 2 == 0) {
                cancelledFutures.add(pool.submit(() -> {
                    start.await();
                    return Math.max(orderBook.cancel(id), 0);
                }));
            }
        }
        start.countDown();

        long filled = 0;
        for (Future<Long> future : filledFutures) filled += future.get();
        long cancelled = 0;
        for (Future<Long> future : cancelledFutures) cancelled += future.get();
        pool.shutdown();
        pool.awaitTermination(30, java.util.concurrent.TimeUnit.SECONDS);

        long waiting = bids().stream().mapToLong(OrderBookResponse.Level::quantity).sum();
        // 넣은 수량 = 체결 + 취소 + 아직 대기 중. 어디서도 새거나 두 번 세지 않는다
        assertThat(filled + cancelled + waiting).isEqualTo(orders * 5L);

        // 가격별 잔량 합계(HASH)와 주문별 남은 수량(order HASH)의 합이 일치한다
        long remainingByOrder = 0;
        for (String key : redis.keys("ob:order:*")) {
            remainingByOrder += Long.parseLong((String) redis.opsForHash().get(key, "remaining"));
        }
        assertThat(remainingByOrder).isEqualTo(waiting);
    }
}
