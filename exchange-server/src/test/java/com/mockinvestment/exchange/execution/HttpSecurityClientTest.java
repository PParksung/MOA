package com.mockinvestment.exchange.execution;

import com.mockinvestment.exchange.orderbook.dto.Execution;
import com.mockinvestment.exchange.orderbook.dto.Side;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 실제 HTTP 로 주고받는지 확인한다. 로컬 포트에 작은 HTTP 서버를 띄워 security-server 인 척한다 */
class HttpSecurityClientTest {

    private static final String API_KEY = "test-internal-api-key-for-moa-exchange-server";
    private static final Execution EXECUTION = new Execution("batch:0", 7L, Side.BUY, 69_900, 4);

    private HttpServer server;
    private HttpSecurityClient client;
    private final AtomicInteger responseStatus = new AtomicInteger(201);
    private final AtomicReference<String> path = new AtomicReference<>();
    private final AtomicReference<String> body = new AtomicReference<>();
    private final AtomicReference<String> apiKey = new AtomicReference<>();

    @BeforeEach
    void startServer() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            path.set(exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath());
            apiKey.set(exchange.getRequestHeaders().getFirst("X-Internal-Api-Key"));
            body.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] response = "{}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(responseStatus.get(), response.length);
            exchange.getResponseBody().write(response);
            exchange.close();
        });
        server.start();
        client = new HttpSecurityClient("http://127.0.0.1:" + server.getAddress().getPort(), API_KEY);
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    @Test
    void 체결을_security_server가_받는_형식으로_보낸다() {
        assertThat(client.report(EXECUTION)).isEqualTo(SecurityClient.Result.ACCEPTED);

        assertThat(path.get()).isEqualTo("POST /internal/v1/executions");
        assertThat(apiKey.get()).isEqualTo(API_KEY);
        assertThat(body.get()).isEqualTo("{\"execution_id\":\"batch:0\",\"order_id\":7,\"price\":69900,\"quantity\":4}");
    }

    @Test
    void 이미_반영된_체결이라는_200도_반영으로_본다() {
        responseStatus.set(200);
        assertThat(client.report(EXECUTION)).isEqualTo(SecurityClient.Result.ACCEPTED);
    }

    @Test
    void 받을_수_없는_체결이라는_409와_404는_거부다() {
        responseStatus.set(409);
        assertThat(client.report(EXECUTION)).isEqualTo(SecurityClient.Result.REJECTED);
        responseStatus.set(404);
        assertThat(client.report(EXECUTION)).isEqualTo(SecurityClient.Result.REJECTED);
    }

    @Test
    void 키가_틀렸다는_401과_서버_오류_500은_거부가_아니라_불가다() {
        responseStatus.set(401);
        assertThatThrownBy(() -> client.report(EXECUTION)).isInstanceOf(SecurityUnavailableException.class);
        responseStatus.set(500);
        assertThatThrownBy(() -> client.report(EXECUTION)).isInstanceOf(SecurityUnavailableException.class);
    }

    @Test
    void 서버가_꺼져_있으면_불가다() {
        server.stop(0);
        assertThatThrownBy(() -> client.report(EXECUTION)).isInstanceOf(SecurityUnavailableException.class);
    }
}
