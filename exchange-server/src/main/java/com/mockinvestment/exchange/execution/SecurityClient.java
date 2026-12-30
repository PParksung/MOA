package com.mockinvestment.exchange.execution;

import com.mockinvestment.exchange.orderbook.dto.Execution;

/** security-server 에 체결을 알린다. 구현은 HTTP 이고, 테스트에서는 가짜로 바꾼다 */
public interface SecurityClient {

    enum Result {
        /** 반영됐다 (이미 반영된 체결이라는 응답 포함) */
        ACCEPTED,
        /** security-server 가 이 체결을 받을 수 없다고 답했다. 다시 보내도 결과가 같다 */
        REJECTED
    }

    /** @throws SecurityUnavailableException 응답을 받지 못했다. 반영됐는지 알 수 없다 */
    Result report(Execution execution);
}
