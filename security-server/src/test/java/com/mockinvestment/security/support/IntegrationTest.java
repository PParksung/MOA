package com.mockinvestment.security.support;

import com.mockinvestment.security.domain.order.client.ExchangeClient;
import com.mockinvestment.security.domain.reconciliation.ReconciliationService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.containers.MySQLContainer;

/**
 * 스프링 컨텍스트가 필요한 통합 테스트 공통 베이스.
 * - MySQL 8.4 컨테이너를 JVM 당 1개만 띄워 모든 통합 테스트가 공유한다 (싱글턴 컨테이너 패턴).
 *   @Container 를 쓰면 테스트 클래스마다 컨테이너를 새로 띄워 느려지므로 static 블록에서 직접 start.
 *   종료는 Testcontainers 의 Ryuk 이 JVM 종료 시 정리한다.
 * - @ServiceConnection: 컨테이너 접속 정보를 spring.datasource.* 에 자동 주입 (application.yml 의 ${DB_*} 를 덮어씀)
 * - 컨테이너를 공유하므로 매 테스트 전에 데이터를 지운다 (FK 순서대로). 종목은 마이그레이션이 넣는 기준 데이터라 남긴다
 * - exchange-server 는 띄우지 않는다. 호출 지점(ExchangeClient)만 가짜로 바꾸고, 실제 HTTP 호출은 HttpExchangeClientTest 가 따로 확인한다
 * - 매 테스트가 끝날 때 대사(ReconciliationService)를 실행한다
 * - 시크릿은 테스트 전용 더미 값. 형식과 길이는 실제와 동일 (AES 32바이트, JWT 32바이트 이상)
 */
@SpringBootTest
@TestPropertySource(properties = {
        "jwt.secret=dGVzdC1qd3Qtc2VjcmV0LWtleS1mb3ItbW9hLXNlY3VyaXR5LXNlcnZlci10ZXN0cw==",
        "aes.key=dGVzdC1hZXMtMjU2LWdjbS1rZXktMzItYnl0ZXMhISE=",
        "internal.api-key=test-internal-api-key-for-moa-security-server",
        "scheduling.enabled=false",
        "spring.datasource.hikari.connection-init-sql=SET SESSION innodb_lock_wait_timeout = 2"
})
public abstract class IntegrationTest {

    @ServiceConnection
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.4.0")
            .withDatabaseName("moa_security");

    static {
        MYSQL.start();
    }

    @Autowired
    protected JdbcTemplate jdbcTemplate;

    /** exchange-server 호출은 가짜로 바꾼다. 따로 지정하지 않으면 전달에 성공한 것으로 동작한다 */
    @MockitoBean
    protected ExchangeClient exchangeClient;

    @Autowired
    protected ReconciliationService reconciliationService;

    /**
     * 모든 통합 테스트가 끝날 때 대사를 돌린다. 테스트가 확인하려던 것과 상관없이,
     * 계좌·원장·주문·체결 내역이 서로 어긋난 채로 끝나면 그 테스트는 실패한다.
     */
    @AfterEach
    void assertBooksAreConsistent() {
        ReconciliationService.Report report = reconciliationService.check();
        if (!report.consistent()) {
            throw new AssertionError("reconciliation failed: " + report.mismatches());
        }
    }

    @BeforeEach
    protected void cleanDatabase() {
        for (String table : new String[]{"matches", "stock_wallet_history", "stock_wallet", "cash_wallet_history", "orders", "authentication", "cash_wallet", "users"}) {
            jdbcTemplate.update("DELETE FROM " + table);
        }
    }
}
