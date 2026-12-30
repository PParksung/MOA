package com.mockinvestment.security.domain.cashwallet.repository;

import com.mockinvestment.security.domain.cashwallet.entity.CashWalletHistory;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface CashWalletHistoryRepository extends JpaRepository<CashWalletHistory, Long> {

    List<CashWalletHistory> findByCashWalletIdOrderByCreatedAtAsc(Long cashWalletId);

    /** 커서 페이징: 해당 계좌에서 id 가 cursor 보다 작은 내역을 최신순으로. 건수는 Pageable 로 제한 */
    List<CashWalletHistory> findByCashWalletIdAndIdLessThanOrderByIdDesc(Long cashWalletId, Long id, Pageable pageable);
}
