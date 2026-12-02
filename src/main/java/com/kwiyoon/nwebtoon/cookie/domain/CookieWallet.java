package com.kwiyoon.nwebtoon.cookie.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDateTime;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.UpdateTimestamp;

/** 독자별 현재 쿠키 잔액. 항상 쿠키 내역과 함께 바뀐다. */
@Entity
@Table(name = "cookie_wallets")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class CookieWallet {

  // 사용자당 지갑 하나. 사용자 번호가 기본 키
  @Id private Long userId;

  @Column(nullable = false)
  private int balance;

  @UpdateTimestamp
  @Column(nullable = false)
  private LocalDateTime updatedAt;

  public CookieWallet(Long userId) {
    this.userId = userId;
    this.balance = 0;
  }
}
