package com.mockinvestment.security.domain.reconciliation;

import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 대사 결과 조회 (내부 API 키 필요). consistent 가 false 면 mismatches 에 어긋난 대상이 나온다 */
@RestController
@RequestMapping("/internal/v1/reconciliation")
@RequiredArgsConstructor
public class InternalReconciliationController {

    private final ReconciliationService reconciliationService;

    @GetMapping
    public ReconciliationService.Report check() {
        return reconciliationService.check();
    }
}
