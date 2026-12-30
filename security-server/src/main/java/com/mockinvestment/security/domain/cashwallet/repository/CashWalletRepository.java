package com.mockinvestment.security.domain.cashwallet.repository;

import com.mockinvestment.security.domain.cashwallet.entity.CashWallet;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface CashWalletRepository extends JpaRepository<CashWallet, Long> {

    Optional<CashWallet> findByUserId(Long userId);

    /**
     * 잔액을 바꾸는 경로 전용 조회. SELECT ... FOR UPDATE 로 계좌 행을 잠가 트랜잭션이 끝날 때까지
     * 같은 계좌를 바꾸려는 다른 트랜잭션을 기다리게 한다 (비관적 락).
     * 낙관적 락(@Version)은 충돌 시 실패시키고 재시도해야 하는데, 주문은 같은 계좌에 몰리는 일이 흔해
     * 재시도가 반복된다. 그래서 줄을 세우는 쪽을 골랐다.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select w from CashWallet w where w.userId = :userId")
    Optional<CashWallet> findByUserIdForUpdate(@Param("userId") Long userId);
}
