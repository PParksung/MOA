package com.mockinvestment.exchange.execution;

import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** 체결 전달 상태 확인용. pending 이 계속 늘면 security-server 로 전달이 안 되고 있는 것이다 */
@RestController
@RequestMapping("/internal/v1/outbox")
@RequiredArgsConstructor
public class InternalOutboxController {

    private final ExecutionDispatcher dispatcher;

    @GetMapping
    public Map<String, Long> status() {
        return Map.of("pending", dispatcher.pendingCount(), "dead", dispatcher.deadCount());
    }
}
