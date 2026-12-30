package com.mockinvestment.exchange.execution;

import com.mockinvestment.exchange.orderbook.dto.Execution;
import com.mockinvestment.exchange.orderbook.dto.Side;
import lombok.RequiredArgsConstructor;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.connection.RedisListCommands.Direction;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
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
 * 한 번에 한 곳에서만 실행한다. 두 곳이 같은 맨 앞 항목을 읽어 각자 보내면, 한쪽이 뺀 뒤 다른 쪽이
 * 그다음 항목(아직 보내지 않은 체결)을 빼 버려 체결을 잃는다.
 *   - 같은 서버 안: synchronized
 *   - 서버 여러 대: Redis 잠금 (SET NX PX). 잠금 값은 실행마다 새로 만든 토큰이고, 풀 때는 값이 내 토큰일 때만 지운다.
 *     만료 시간이 지나 다른 서버가 잠금을 가져간 뒤에 내가 그 잠금을 지우는 일을 막는다.
 *     만료(30초) 전에 끝나도록 한 번 실행은 20초까지만 한다. 잠금을 쥔 서버가 죽어도 30초 뒤에는 다른 서버가 이어받는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ExecutionDispatcher {

    public static final String OUTBOX = "outbox:executions";
    public static final String DEAD = "outbox:executions:dead";
    private static final int MAX_PER_RUN = 500;
    static final String LOCK = "outbox:executions:lock";
    private static final Duration LOCK_TTL = Duration.ofSeconds(30);
    private static final long MAX_RUN_NANOS = Duration.ofSeconds(20).toNanos();
    private static final RedisScript<Long> UNLOCK = new DefaultRedisScript<>(
            "if redis.call('GET', KEYS[1]) == ARGV[1] then return redis.call('DEL', KEYS[1]) else return 0 end", Long.class);

    private final StringRedisTemplate redis;
    private final SecurityClient securityClient;

    @Scheduled(fixedDelayString = "${dispatch.delay-ms}")
    public void dispatchOnSchedule() {
        dispatch();
    }

    /** @return 이번에 목록에서 처리한 건수 (반영 + 거부) */
    public synchronized int dispatch() {
        String token = UUID.randomUUID().toString();
        Boolean locked = redis.opsForValue().setIfAbsent(LOCK, token, LOCK_TTL);
        if (!Boolean.TRUE.equals(locked)) {
            return 0; // 다른 서버가 보내는 중
        }
        try {
            return drain();
        } finally {
            redis.execute(UNLOCK, List.of(LOCK), token);
        }
    }

    private int drain() {
        long deadline = System.nanoTime() + MAX_RUN_NANOS;
        int handled = 0;
        while (handled < MAX_PER_RUN && System.nanoTime() < deadline) {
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
