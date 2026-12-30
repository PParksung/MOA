package com.mockinvestment.security.global.lock;

import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Component;

import java.sql.SQLException;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;

/**
 * 교착(deadlock)으로 취소된 트랜잭션을 다시 실행한다.
 *
 * 잠금 순서를 현금 계좌 → 주문으로 고정해 교착이 생기지 않게 설계했지만, InnoDB 는 인덱스 갭 잠금처럼
 * 코드에 보이지 않는 잠금도 잡기 때문에 교착을 0 으로 만들 수는 없다. MySQL 은 교착을 감지하면 한쪽 트랜잭션을
 * 통째로 취소한다(오류 1213). 취소된 쪽은 아무것도 반영되지 않았으므로 처음부터 다시 실행하면 된다.
 *
 * - 트랜잭션 바깥에서 감싸야 한다. 안에서 다시 실행하면 이미 취소된 트랜잭션 위에서 돌게 된다.
 * - 잠금 대기 시간 초과(오류 1205)는 다시 실행하지 않는다. 상대가 오래 잡고 있는 것이라 바로 다시 해도 또 기다린다.
 * - 다시 실행해도 결과가 같은 작업에만 쓴다 (주문 접수는 멱등성 키, 체결 반영은 execution_id 로 중복이 걸러진다).
 */
@Slf4j
@Component
public class DeadlockRetry {

    static final int MAX_ATTEMPTS = 3;
    private static final int MYSQL_DEADLOCK = 1213;

    public <T> T run(String name, Supplier<T> transaction) {
        for (int attempt = 1; ; attempt++) {
            try {
                return transaction.get();
            } catch (PessimisticLockingFailureException e) {
                if (!isDeadlock(e) || attempt >= MAX_ATTEMPTS) {
                    throw e;
                }
                log.warn("deadlock on {}, retrying (attempt {}/{})", name, attempt, MAX_ATTEMPTS);
                pause(attempt);
            }
        }
    }

    static boolean isDeadlock(Throwable e) {
        for (Throwable cause = e; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sql && sql.getErrorCode() == MYSQL_DEADLOCK) {
                return true;
            }
        }
        return false;
    }

    /** 같이 취소된 요청들이 같은 순간에 다시 부딪히지 않게 대기 시간을 흩뜨린다 */
    private static void pause(int attempt) {
        try {
            Thread.sleep(ThreadLocalRandom.current().nextLong(10, 30L * attempt + 10));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(interrupted);
        }
    }
}
