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

  /** 충전. 같은 수량의 충전 내역과 함께 호출한다. */
  public void charge(int amount) {
    if (amount < 1) {
      throw new IllegalArgumentException("충전 수량은 1 이상이어야 합니다: " + amount);
    }
    if (!canCharge(amount)) {
      throw new IllegalArgumentException("잔액 한도를 넘는 충전입니다: 잔액 " + balance + ", 충전 " + amount);
    }
    this.balance += amount;
  }

  /** 충전 뒤 잔액이 저장 범위(int)를 넘지 않는지. 넘으면 음수로 뒤집혀 잔액 = 내역 합계가 깨진다. */
  public boolean canCharge(int amount) {
    return (long) balance + amount <= Integer.MAX_VALUE;
  }

  public boolean canUse(int amount) {
    return balance >= amount;
  }

  /** 사용. 같은 수량의 사용 내역과 함께 호출한다. 잔액보다 많이 쓸 수 없다. */
  public void use(int amount) {
    if (amount < 1 || !canUse(amount)) {
      throw new IllegalArgumentException("사용할 수 없는 수량입니다: " + amount + " (잔액 " + balance + ")");
    }
    this.balance -= amount;
  }
}
