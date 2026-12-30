package com.mockinvestment.exchange.orderbook.service;

import com.mockinvestment.exchange.orderbook.dto.AddOrderRequest;
import com.mockinvestment.exchange.orderbook.dto.Execution;
import com.mockinvestment.exchange.orderbook.dto.OrderBookResponse;
import com.mockinvestment.exchange.orderbook.dto.QuoteRequest;
import com.mockinvestment.exchange.orderbook.dto.Side;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * 미체결 지정가 주문 대기열 (Redis).
 *   ob:{stock_id}:{side}             ZSET  주문이 있는 가격 목록 (score = 가격)
 *   ob:{stock_id}:{side}:{price}     LIST  그 가격의 주문 id, 먼저 온 순서
 *   ob:{stock_id}:{side}:total-unit  HASH  가격별 잔량 합계
 *   ob:order:{order_id}              HASH  주문 정보와 남은 수량
 *   outbox:executions                LIST  security-server 로 보낼 체결 (ExecutionDispatcher 가 꺼내 보낸다)
 * 주문 하나를 넣거나 체결할 때 키 여러 개가 함께 바뀐다. 명령을 따로 보내면 그 사이에 다른 요청이 끼어들어
 * 잔량과 대기열이 어긋나므로, 변경은 전부 Lua 스크립트로 한다 (Redis 는 스크립트를 중간에 끊지 않고 실행한다).
 *
 * 스크립트 안에서 키 이름을 만들어 쓰므로 Redis Cluster 에서는 그대로 쓸 수 없다. 단일 Redis 전제.
 */
@Service
@RequiredArgsConstructor
public class OrderBookService {

    private static final RedisScript<Long> ADD = script("lua/add_order.lua", Long.class);
    private static final RedisScript<Long> CANCEL = script("lua/cancel_order.lua", Long.class);
    @SuppressWarnings("rawtypes")
    private static final RedisScript<List> MATCH = script("lua/match.lua", List.class);

    private final StringRedisTemplate redis;

    private static <T> RedisScript<T> script(String path, Class<T> type) {
        DefaultRedisScript<T> script = new DefaultRedisScript<>();
        script.setLocation(new ClassPathResource(path));
        script.setResultType(type);
        return script;
    }

    /** 주문을 대기열에 넣는다. 같은 주문이 이미 있으면 false (다시 보내도 두 번 들어가지 않는다) */
    public boolean add(AddOrderRequest request) {
        Long added = redis.execute(ADD, List.of(),
                str(request.orderId()), str(request.stockId()), request.side().name(),
                str(request.price()), str(request.quantity()));
        return added != null && added == 1;
    }

    /** 주문을 대기열에서 뺀다. 빠진 잔량을 돌려주고, 대기열에 없는 주문이면 -1 */
    public long cancel(Long orderId) {
        Long remaining = redis.execute(CANCEL, List.of(), str(orderId));
        return remaining == null ? -1 : remaining;
    }

    /**
     * 시세 1건을 반영해 체결한다. 유저의 매수 주문은 실제 매도 1호가에, 매도 주문은 실제 매수 1호가에 체결된다.
     * 체결가는 유저가 부른 가격이 아니라 실제 호가다 (70,000원에 사겠다고 했어도 69,500원에 팔겠다는 물량이 있으면 69,500원).
     * 여기서 돌려주는 목록은 확인용이다. security-server 전달은 스크립트가 남긴 전달 대기 목록으로 한다.
     */
    public List<Execution> match(QuoteRequest quote) {
        List<Execution> executions = new ArrayList<>();
        executions.addAll(matchSide(quote.stockId(), Side.BUY, quote.askPrice(), quote.askQuantity()));
        executions.addAll(matchSide(quote.stockId(), Side.SELL, quote.bidPrice(), quote.bidQuantity()));
        return executions;
    }

    private List<Execution> matchSide(Long stockId, Side side, long price, long quantity) {
        if (quantity <= 0) {
            return List.of();
        }
        String batchId = UUID.randomUUID().toString(); // 체결 id = 배치 id + 순번 (64자 이내). 스크립트도 같은 규칙으로 만든다
        List<?> fills = redis.execute(MATCH, List.of(), str(stockId), side.name(), str(price), str(quantity), batchId);
        if (fills == null || fills.isEmpty()) {
            return List.of();
        }
        List<Execution> executions = new ArrayList<>(fills.size() / 2);
        for (int i = 0; i < fills.size(); i += 2) {
            long orderId = Long.parseLong(fills.get(i).toString());
            long fillQuantity = Long.parseLong(fills.get(i + 1).toString());
            executions.add(new Execution(batchId + ":" + (i / 2), orderId, side, price, fillQuantity));
        }
        return executions;
    }

    /** 대기 주문 현황 (확인용 조회). 여러 명령으로 읽으므로 체결 중에는 가격별 수치가 순간적으로 어긋날 수 있다 */
    public OrderBookResponse getOrderBook(Long stockId) {
        return new OrderBookResponse(stockId, levels(stockId, Side.BUY), levels(stockId, Side.SELL));
    }

    private List<OrderBookResponse.Level> levels(Long stockId, Side side) {
        String book = "ob:" + stockId + ":" + side.name();
        Set<String> prices = side == Side.BUY
                ? redis.opsForZSet().reverseRange(book, 0, -1)
                : redis.opsForZSet().range(book, 0, -1);
        List<OrderBookResponse.Level> levels = new ArrayList<>();
        if (prices == null) {
            return levels;
        }
        for (String price : prices) {
            Object total = redis.opsForHash().get(book + ":total-unit", price);
            Long orders = redis.opsForList().size(book + ":" + price);
            levels.add(new OrderBookResponse.Level(Long.parseLong(price),
                    total == null ? 0 : Long.parseLong(total.toString()), orders == null ? 0 : orders));
        }
        return levels;
    }

    private static String str(Long value) {
        return String.valueOf(value);
    }
}
