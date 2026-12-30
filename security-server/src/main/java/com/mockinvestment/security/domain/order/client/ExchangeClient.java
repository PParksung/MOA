package com.mockinvestment.security.domain.order.client;

import com.mockinvestment.security.domain.order.entity.OrderSide;

/** exchange-server 대기열 호출. 구현은 HTTP 이고, 테스트에서는 가짜로 바꾼다 */
public interface ExchangeClient {

    /**
     * 주문을 대기열에 넣는다. 같은 주문을 다시 보내도 두 번 들어가지 않는다.
     * @throws ExchangeRejectedException    exchange-server 가 요청을 거부했다 (다시 보내도 결과가 같다)
     * @throws ExchangeUnavailableException 응답을 받지 못했다. 들어갔는지 알 수 없다
     */
    void addOrder(Long orderId, Long stockId, OrderSide side, long price, long quantity);

    /**
     * 주문을 대기열에서 뺀다. 대기열에 없던 주문이어도 정상으로 끝난다.
     * @throws ExchangeUnavailableException 응답을 받지 못했다. 빠졌는지 알 수 없다
     */
    void cancelOrder(Long orderId);
}
