package com.mockinvestment.security.domain.order.repository;

import com.mockinvestment.security.domain.order.entity.Order;
import com.mockinvestment.security.domain.order.entity.OrderStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Collection;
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

    /** 대기열 전달 확인. 이미 표시된 주문은 건드리지 않는다 */
    @Transactional
    @Modifying(clearAutomatically = true)
    @Query("update Order o set o.exchangeSubmittedAt = :now where o.id = :id and o.exchangeSubmittedAt is null")
    int markSubmitted(@Param("id") Long id, @Param("now") LocalDateTime now);

    /** 접수된 지 일정 시간이 지났는데 아직 대기열 전달이 확인되지 않은 주문 (재전송 대상) */
    List<Order> findTop100ByStatusInAndExchangeSubmittedAtIsNullAndCreatedAtBeforeOrderByIdAsc(
            Collection<OrderStatus> statuses, LocalDateTime createdBefore);
}
