package com.mockinvestment.security.global.lock;

import com.mockinvestment.security.global.exception.BusinessException;
import com.mockinvestment.security.global.exception.ErrorCode;
import org.junit.jupiter.api.Test;
import org.springframework.dao.CannotAcquireLockException;

import java.sql.SQLException;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DeadlockRetryTest {

    private final DeadlockRetry retry = new DeadlockRetry();

    private static CannotAcquireLockException mysqlError(int code) {
        return new CannotAcquireLockException("lock failure",
                new RuntimeException(new SQLException("mysql", code == 1213 ? "40001" : "HY000", code)));
    }

    @Test
    void 교착으로_취소되면_다시_실행해_성공한_결과를_돌려준다() {
        AtomicInteger calls = new AtomicInteger();

        String result = retry.run("test", () -> {
            if (calls.incrementAndGet() < 3) {
                throw mysqlError(1213);
            }
            return "ok";
        });

        assertThat(result).isEqualTo("ok");
        assertThat(calls).hasValue(3);
    }

    @Test
    void 세_번_모두_교착이면_더_하지_않고_예외를_던진다() {
        AtomicInteger calls = new AtomicInteger();

        assertThatThrownBy(() -> retry.run("test", () -> {
            calls.incrementAndGet();
            throw mysqlError(1213);
        })).isInstanceOf(CannotAcquireLockException.class);

        assertThat(calls).hasValue(DeadlockRetry.MAX_ATTEMPTS);
    }

    @Test
    void 잠금_대기_시간_초과는_다시_실행하지_않는다() {
        AtomicInteger calls = new AtomicInteger();

        assertThatThrownBy(() -> retry.run("test", () -> {
            calls.incrementAndGet();
            throw mysqlError(1205);
        })).isInstanceOf(CannotAcquireLockException.class);

        assertThat(calls).hasValue(1);
    }

    @Test
    void 잔액_부족_같은_업무_예외는_다시_실행하지_않는다() {
        AtomicInteger calls = new AtomicInteger();

        assertThatThrownBy(() -> retry.run("test", () -> {
            calls.incrementAndGet();
            throw new BusinessException(ErrorCode.INSUFFICIENT_BALANCE);
        })).isInstanceOf(BusinessException.class);

        assertThat(calls).hasValue(1);
    }
}
