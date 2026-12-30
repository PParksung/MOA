package com.mockinvestment.security.domain.cashwallet.service;

import com.mockinvestment.security.domain.cashwallet.dto.CashHistoryResponse;
import com.mockinvestment.security.domain.cashwallet.dto.CashWalletResponse;
import com.mockinvestment.security.domain.cashwallet.entity.CashWallet;
import com.mockinvestment.security.domain.cashwallet.entity.CashWalletHistory;
import com.mockinvestment.security.domain.cashwallet.repository.CashWalletHistoryRepository;
import com.mockinvestment.security.domain.cashwallet.repository.CashWalletRepository;
import com.mockinvestment.security.global.crypto.AesGcmEncryptor;
import com.mockinvestment.security.global.exception.BusinessException;
import com.mockinvestment.security.global.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * 현금 계좌 조회 전용 서비스. 잔액을 바꾸는 로직(CashWalletService)과 분리해 읽기 전용 트랜잭션으로 둔다.
 * 모든 조회는 토큰에서 꺼낸 사용자 id 로만 한다. 계좌 id 를 요청으로 받지 않으므로 남의 계좌를 볼 수 없다.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class CashWalletQueryService {

    public static final int DEFAULT_PAGE_SIZE = 20;
    public static final int MAX_PAGE_SIZE = 100;

    private final CashWalletRepository cashWalletRepository;
    private final CashWalletHistoryRepository historyRepository;
    private final AesGcmEncryptor encryptor;

    public CashWalletResponse getWallet(Long userId) {
        CashWallet wallet = findWallet(userId);
        return CashWalletResponse.of(wallet, encryptor.decrypt(wallet.getAccountNo()));
    }

    /**
     * 거래내역을 최신순으로 돌려준다 (커서 페이징).
     * OFFSET 방식은 뒤 페이지로 갈수록 앞의 행을 읽고 버리는 양이 늘고, 조회 도중 새 내역이 생기면
     * 페이지 경계가 밀려 같은 행이 두 번 나온다. 그래서 "마지막으로 본 id 보다 작은 것"을 조건으로 건다.
     * id 는 AUTO_INCREMENT 라 생성 순서와 같고, created_at 과 달리 겹치는 값이 없다.
     *
     * @param cursor 이전 페이지의 next_cursor. 첫 페이지는 null
     * @param size   한 페이지 건수. 범위를 벗어나면 1~100 으로 맞춘다
     */
    public CashHistoryResponse getHistory(Long userId, Long cursor, Integer size) {
        CashWallet wallet = findWallet(userId);
        int pageSize = size == null ? DEFAULT_PAGE_SIZE : Math.max(1, Math.min(size, MAX_PAGE_SIZE));
        long before = cursor == null ? Long.MAX_VALUE : cursor;

        // 한 건 더 읽어서 다음 페이지가 있는지 판단한다 (COUNT 쿼리를 따로 날리지 않는다)
        List<CashWalletHistory> rows = historyRepository.findByCashWalletIdAndIdLessThanOrderByIdDesc(
                wallet.getId(), before, PageRequest.of(0, pageSize + 1));

        boolean hasNext = rows.size() > pageSize;
        List<CashWalletHistory> page = hasNext ? rows.subList(0, pageSize) : rows;
        Long nextCursor = hasNext ? page.get(page.size() - 1).getId() : null;

        return new CashHistoryResponse(page.stream().map(CashHistoryResponse.Item::from).toList(), nextCursor);
    }

    private CashWallet findWallet(Long userId) {
        // 가입과 계좌 개설이 한 트랜잭션이라 정상적으로는 항상 있다
        return cashWalletRepository.findByUserId(userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.CASH_WALLET_NOT_FOUND));
    }
}
