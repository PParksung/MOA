package com.mockinvestment.security.domain.stockwallet.repository;

import com.mockinvestment.security.domain.stockwallet.entity.StockWallet;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface StockWalletRepository extends JpaRepository<StockWallet, Long> {

    Optional<StockWallet> findByUserIdAndStockId(Long userId, Long stockId);
}
