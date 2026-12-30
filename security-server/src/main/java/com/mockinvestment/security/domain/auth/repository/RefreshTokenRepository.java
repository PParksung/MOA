package com.mockinvestment.security.domain.auth.repository;

import com.mockinvestment.security.domain.auth.entity.RefreshToken;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;

import java.util.List;
import java.util.Optional;

public interface RefreshTokenRepository extends JpaRepository<RefreshToken, Long> {

    Optional<RefreshToken> findByTokenHash(String tokenHash);

    List<RefreshToken> findByUserId(Long userId);

    /**
     * 아직 쓰지 않은 토큰일 때만 사용 처리한다. 반환값은 바뀐 행 수(1 = 내가 썼다, 0 = 이미 누가 썼다).
     * "안 썼는지 확인"과 "사용 처리"를 UPDATE 한 문장으로 묶어, 같은 토큰으로 동시에 들어온 요청 중
     * 하나만 통과시킨다. 조회 후 비교하는 방식은 두 요청이 모두 "안 썼음"을 보고 통과할 수 있다.
     */
    @Modifying(clearAutomatically = true)
    @Query("update RefreshToken t set t.usedAt = :now where t.id = :id and t.usedAt is null")
    int markUsedIfUnused(@Param("id") Long id, @Param("now") LocalDateTime now);

    @Modifying(clearAutomatically = true)
    @Query("delete from RefreshToken t where t.userId = :userId")
    int deleteAllByUserId(@Param("userId") Long userId);
}
