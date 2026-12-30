package com.mockinvestment.exchange.execution;

import com.mockinvestment.exchange.orderbook.dto.Execution;
import com.mockinvestment.exchange.orderbook.dto.Side;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.connection.RedisListCommands.Direction;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * 전달 대기 목록(outbox:executions)의 체결을 먼저 생긴 순서대로 security-server 에 보낸다.
 *
 * 맨 앞 항목을 읽어서 보내고, 응답을 받은 뒤에 목록에서 뺀다. 빼기 전에 서버가 죽으면 같은 체결을 다시 보내게 되는데,
 * security-server 가 execution_id 로 중복을 걸러 한 번만 반영한다 (적어도 한 번 전달 + 받는 쪽 중복 제거).
 *
 *   반영됨       → 목록에서 뺀다
 *   거부됨 (4xx) → 다시 보내도 같으므로 outbox:executions:dead 로 옮기고 다음 체결로 넘어간다. 사람이 확인해야 하는 건이다
 *   응답 없음    → 그대로 두고 멈춘다. 다음 주기에 같은 체결부터 다시 보낸다 (순서 유지)
 *
 * synchronized: 서버 한 대 안에서 두 스레드가 같은 맨 앞 항목을 동시에 보내지 않게 한다.
 * 서버를 여러 대 띄우면 서버 사이에서는 막지 못한다. 그때는 Redis 잠금이나 전용 소비자가 필요하다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ExecutionDispatcher {

    public static final String OUTBOX = "outbox:executions";
    public static final String DEAD = "outbox:executions:dead";
    private static final int MAX_PER_RUN = 500;

    private final StringRedisTemplate redis;
    private final SecurityClient securityClient;

    @Scheduled(fixedDelayString = "${dispatch.delay-ms}")
    public void dispatchOnSchedule() {
        dispatch();
    }

    /** @return 이번에 목록에서 처리한 건수 (반영 + 거부) */
    public synchronized int dispatch() {
        int handled = 0;
        while (handled < MAX_PER_RUN) {
            String head = redis.opsForList().index(OUTBOX, 0);
            if (head == null) {
                break;
            }
            SecurityClient.Result result;
            try {
                result = securityClient.report(parse(head));
            } catch (SecurityUnavailableException e) {
                log.warn("execution not delivered, will retry: {}", e.getMessage());
                break;
            }
            if (result == SecurityClient.Result.REJECTED) {
                log.error("execution rejected by security-server, moved to dead list: {}", head);
                redis.opsForList().move(OUTBOX, Direction.LEFT, DEAD, Direction.RIGHT);
            } else {
                redis.opsForList().leftPop(OUTBOX);
            }
            handled++;
        }
        return handled;
    }

    public long pendingCount() {
        Long size = redis.opsForList().size(OUTBOX);
        return size == null ? 0 : size;
    }

    public long deadCount() {
        Long size = redis.opsForList().size(DEAD);
        return size == null ? 0 : size;
    }

    /** match.lua 가 넣는 형식: executionId|orderId|side|price|quantity */
    static Execution parse(String entry) {
        String[] parts = entry.split("\\|");
        return new Execution(parts[0], Long.parseLong(parts[1]), Side.valueOf(parts[2]),
                Long.parseLong(parts[3]), Long.parseLong(parts[4]));
    }
}
