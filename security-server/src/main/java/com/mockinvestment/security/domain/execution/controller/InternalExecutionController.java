package com.mockinvestment.security.domain.execution.controller;

import com.mockinvestment.security.domain.execution.dto.ExecutionRequest;
import com.mockinvestment.security.domain.execution.dto.ExecutionResponse;
import com.mockinvestment.security.domain.execution.service.SettlementService;
import com.mockinvestment.security.global.lock.DeadlockRetry;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * exchange-server 전용 내부 API. /internal/** 은 사용자 토큰이 아니라 X-Internal-Api-Key 로 인증한다
 * (InternalApiKeyFilter). 게이트웨이는 이 경로를 외부에 라우팅하지 않는다.
 */
@RestController
@RequestMapping("/internal/v1/executions")
@RequiredArgsConstructor
public class InternalExecutionController {

    private final SettlementService settlementService;
    private final DeadlockRetry deadlockRetry;

    /**
     * 매수 체결 반영. 201 새로 반영 / 200 이미 반영된 체결 (재전송)
     * 404 없는 주문 / 409 닫힌 주문·남은 수량 초과·지정가보다 비싼 체결
     * 503 계좌 잠금을 제한 시간 안에 얻지 못함 (exchange-server 가 같은 체결을 다시 보낸다)
     */
    @PostMapping
    public ResponseEntity<ExecutionResponse> execute(@Valid @RequestBody ExecutionRequest request) {
        SettlementService.Result result = deadlockRetry.run("settleBuy", () -> settlementService.settleBuy(request));
        return ResponseEntity.status(result.created() ? HttpStatus.CREATED : HttpStatus.OK).body(result.response());
    }
}
