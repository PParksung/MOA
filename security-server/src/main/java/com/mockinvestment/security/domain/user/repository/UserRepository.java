package com.mockinvestment.security.domain.user.repository;

import com.mockinvestment.security.domain.user.entity.User;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface UserRepository extends JpaRepository<User, Long> {

    boolean existsByEmail(String email);

    Optional<User> findByEmail(String email);

    /**
     * 사용자 행을 잠근다 (SELECT ... FOR UPDATE). 한 사용자에 대해 한 번에 하나만 실행돼야 하는 작업의
     * 줄 세우기용. 트랜잭션이 끝나면 풀린다.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from User u where u.id = :id")
    Optional<User> findByIdForUpdate(@Param("id") Long id);
}
