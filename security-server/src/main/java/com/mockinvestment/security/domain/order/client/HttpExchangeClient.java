package com.mockinvestment.security.domain.order.client;

import com.mockinvestment.security.domain.order.entity.OrderSide;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 연결 1초, 응답 2초까지만 기다린다. 사용자 요청 안에서 부르므로 exchange-server 가 느려져도 주문 API 가 같이 멈추지 않게 한다.
 * 401·403 은 키 설정이 어긋난 것이라 주문 탓이 아니다. 거부가 아니라 불가로 다뤄 주문을 취소하지 않는다.
 */
@Component
public class HttpExchangeClient implements ExchangeClient {

    private static final String API_KEY_HEADER = "X-Internal-Api-Key";

    private final RestClient restClient;

    public HttpExchangeClient(@Value("${exchange.server-url}") String baseUrl,
                              @Value("${internal.api-key}") String apiKey) {
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(1)).build());
        factory.setReadTimeout(Duration.ofSeconds(2));
        this.restClient = RestClient.builder()
                .baseUrl(baseUrl)
                .requestFactory(factory)
                .defaultHeader(API_KEY_HEADER, apiKey)
                .build();
    }

    @Override
    public void addOrder(Long orderId, Long stockId, OrderSide side, long price, long quantity) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("order_id", orderId);
        body.put("stock_id", stockId);
        body.put("side", side.name());
        body.put("price", price);
        body.put("quantity", quantity);
        try {
            restClient.post().uri("/internal/v1/orders")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .toBodilessEntity();
        } catch (RestClientResponseException e) {
            if (isRejection(e.getStatusCode())) {
                throw new ExchangeRejectedException("exchange rejected order " + orderId + ": " + e.getStatusCode());
            }
            throw new ExchangeUnavailableException("exchange error on order " + orderId + ": " + e.getStatusCode(), e);
        } catch (RuntimeException e) {
            throw new ExchangeUnavailableException("exchange unreachable on order " + orderId, e);
        }
    }

    @Override
    public void cancelOrder(Long orderId) {
        try {
            restClient.delete().uri("/internal/v1/orders/{id}", orderId)
                    .retrieve()
                    .toBodilessEntity();
        } catch (RestClientResponseException e) {
            if (e.getStatusCode().value() == HttpStatus.NOT_FOUND.value()) {
                return; // 대기열에 없던 주문
            }
            throw new ExchangeUnavailableException("exchange error on cancel " + orderId + ": " + e.getStatusCode(), e);
        } catch (RuntimeException e) {
            throw new ExchangeUnavailableException("exchange unreachable on cancel " + orderId, e);
        }
    }

    private static boolean isRejection(HttpStatusCode status) {
        return status.is4xxClientError() && status.value() != 401 && status.value() != 403;
    }
}
