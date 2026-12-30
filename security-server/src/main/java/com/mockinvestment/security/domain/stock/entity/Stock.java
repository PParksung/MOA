package com.mockinvestment.security.domain.stock.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/** 종목. 기준 데이터라 애플리케이션에서는 읽기만 한다 (행은 마이그레이션으로 넣는다) */
@Entity
@Table(name = "stock")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Stock {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 종목코드 (예: 005930) */
    @Column(nullable = false, length = 12)
    private String code;

    @Column(nullable = false, length = 100)
    private String name;

    /** KOSPI / KOSDAQ */
    @Column(nullable = false, length = 20)
    private String market;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;
}
