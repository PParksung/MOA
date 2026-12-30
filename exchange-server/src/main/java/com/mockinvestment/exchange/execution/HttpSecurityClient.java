package com.mockinvestment.exchange.execution;

import com.mockinvestment.exchange.orderbook.dto.Execution;
import org.springframework.beans.factory.annotation.Value;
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
 * POST {security}/internal/v1/executions. 연결 1초, 응답 3초까지 기다린다.
 * 401·403 은 키 설정이 어긋난 것이다. 거부로 다루면 모든 체결이 버려지므로 불가로 다뤄 다시 보낸다.
 */
@Component
public class HttpSecurityClient implements SecurityClient {

    private final RestClient restClient;

    public HttpSecurityClient(@Value("${security.server-url}") String baseUrl,
                              @Value("${internal.api-key}") String apiKey) {
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(1)).build());
        factory.setReadTimeout(Duration.ofSeconds(3));
        this.restClient = RestClient.builder()
                .baseUrl(baseUrl)
                .requestFactory(factory)
                .defaultHeader("X-Internal-Api-Key", apiKey)
                .build();
    }

    @Override
    public Result report(Execution execution) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("execution_id", execution.executionId());
        body.put("order_id", execution.orderId());
        body.put("price", execution.price());
        body.put("quantity", execution.quantity());
        try {
            restClient.post().uri("/internal/v1/executions")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .toBodilessEntity();
            return Result.ACCEPTED;
        } catch (RestClientResponseException e) {
            int status = e.getStatusCode().value();
            if (e.getStatusCode().is4xxClientError() && status != 401 && status != 403) {
                return Result.REJECTED;
            }
            throw new SecurityUnavailableException("security error on execution " + execution.executionId() + ": " + status, e);
        } catch (RuntimeException e) {
            throw new SecurityUnavailableException("security unreachable on execution " + execution.executionId(), e);
        }
    }
}
