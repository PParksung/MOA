package com.mockinvestment.security.domain.order.repository;

import com.mockinvestment.security.domain.order.entity.Order;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface OrderRepository extends JpaRepository<Order, Long> {

    Optional<Order> findByUserIdAndIdempotencyKey(Long userId, String idempotencyKey);

    List<Order> findByUserId(Long userId);

    /** 주문의 소유자 id 만 읽는다 (엔티티를 영속성 컨텍스트에 올리지 않는다) */
    @Query("select o.userId from Order o where o.id = :id")
    Optional<Long> findUserIdById(@Param("id") Long id);

    /** 체결·취소처럼 주문 상태를 바꾸는 경로 전용. 현금 계좌를 먼저 잠근 뒤에 호출한다 (잠금 순서 고정) */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from Order o where o.id = :id")
    Optional<Order> findByIdForUpdate(@Param("id") Long id);
}
