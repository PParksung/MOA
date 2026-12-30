package com.mockinvestment.security.domain.stockwallet.repository;

import com.mockinvestment.security.domain.stockwallet.entity.StockWalletHistory;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface StockWalletHistoryRepository extends JpaRepository<StockWalletHistory, Long> {

    List<StockWalletHistory> findByStockWalletIdOrderByIdAsc(Long stockWalletId);
}
