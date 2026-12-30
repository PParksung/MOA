package com.mockinvestment.exchange.support;

import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.TestPropertySource;
import org.testcontainers.containers.GenericContainer;

/**
 * 실제 Redis 7 컨테이너로 도는 통합 테스트 베이스. Lua 스크립트는 Redis 안에서 실행되므로 가짜로 대체할 수 없다.
 * 컨테이너는 JVM 당 1개만 띄워 공유하고(싱글턴), 매 테스트 전에 비운다.
 */
@SpringBootTest
@TestPropertySource(properties = "internal.api-key=test-internal-api-key-for-moa-exchange-server")
public abstract class RedisIntegrationTest {

    protected static final String API_KEY = "test-internal-api-key-for-moa-exchange-server";

    @ServiceConnection(name = "redis")
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);

    static {
        REDIS.start();
    }

    @Autowired
    protected StringRedisTemplate redis;

    @BeforeEach
    void flushRedis() {
        redis.execute((org.springframework.data.redis.core.RedisCallback<Object>) connection -> {
            connection.serverCommands().flushAll();
            return null;
        });
    }
}
