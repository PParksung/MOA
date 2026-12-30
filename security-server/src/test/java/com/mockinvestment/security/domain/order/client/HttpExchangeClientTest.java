package com.mockinvestment.security.domain.order.client;

import com.mockinvestment.security.domain.order.entity.OrderSide;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 실제 HTTP 로 주고받는지 확인한다. 로컬 포트에 작은 HTTP 서버를 띄워 exchange-server 인 척한다 */
class HttpExchangeClientTest {

    private static final String API_KEY = "test-internal-api-key-for-moa-security-server";

    private HttpServer server;
    private HttpExchangeClient client;
    private final AtomicInteger responseStatus = new AtomicInteger(201);
    private final AtomicReference<String> method = new AtomicReference<>();
    private final AtomicReference<String> path = new AtomicReference<>();
    private final AtomicReference<String> body = new AtomicReference<>();
    private final AtomicReference<String> apiKey = new AtomicReference<>();

    @BeforeEach
    void startServer() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            method.set(exchange.getRequestMethod());
            path.set(exchange.getRequestURI().getPath());
            apiKey.set(exchange.getRequestHeaders().getFirst("X-Internal-Api-Key"));
            body.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] response = "{}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(responseStatus.get(), response.length);
            exchange.getResponseBody().write(response);
            exchange.close();
        });
        server.start();
        client = new HttpExchangeClient("http://127.0.0.1:" + server.getAddress().getPort(), API_KEY);
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    @Test
    void 주문을_snake_case_본문과_내부_API_키로_보낸다() {
        client.addOrder(7L, 1L, OrderSide.BUY, 70_000, 10);

        assertThat(method.get()).isEqualTo("POST");
        assertThat(path.get()).isEqualTo("/internal/v1/orders");
        assertThat(apiKey.get()).isEqualTo(API_KEY);
        assertThat(body.get()).isEqualTo("{\"order_id\":7,\"stock_id\":1,\"side\":\"BUY\",\"price\":70000,\"quantity\":10}");
    }

    @Test
    void 이미_있는_주문이라는_200_응답도_성공이다() {
        responseStatus.set(200);
        assertThatCode(() -> client.addOrder(7L, 1L, OrderSide.BUY, 70_000, 10)).doesNotThrowAnyException();
    }

    @Test
    void 요청이_잘못됐다는_400은_거부다() {
        responseStatus.set(400);
        assertThatThrownBy(() -> client.addOrder(7L, 1L, OrderSide.BUY, 70_000, 10))
                .isInstanceOf(ExchangeRejectedException.class);
    }

    @Test
    void 키가_틀렸다는_401과_서버_오류_500은_거부가_아니라_불가다() {
        responseStatus.set(401);
        assertThatThrownBy(() -> client.addOrder(7L, 1L, OrderSide.BUY, 70_000, 10))
                .isInstanceOf(ExchangeUnavailableException.class);
        responseStatus.set(500);
        assertThatThrownBy(() -> client.addOrder(7L, 1L, OrderSide.BUY, 70_000, 10))
                .isInstanceOf(ExchangeUnavailableException.class);
    }

    @Test
    void 서버가_꺼져_있으면_불가다() {
        server.stop(0);
        assertThatThrownBy(() -> client.addOrder(7L, 1L, OrderSide.BUY, 70_000, 10))
                .isInstanceOf(ExchangeUnavailableException.class);
        assertThatThrownBy(() -> client.cancelOrder(7L)).isInstanceOf(ExchangeUnavailableException.class);
    }

    @Test
    void 취소는_DELETE로_보내고_대기열에_없다는_404도_정상이다() {
        responseStatus.set(200);
        client.cancelOrder(7L);
        assertThat(method.get()).isEqualTo("DELETE");
        assertThat(path.get()).isEqualTo("/internal/v1/orders/7");

        responseStatus.set(404);
        assertThatCode(() -> client.cancelOrder(7L)).doesNotThrowAnyException();

        responseStatus.set(500);
        assertThatThrownBy(() -> client.cancelOrder(7L)).isInstanceOf(ExchangeUnavailableException.class);
    }
}
