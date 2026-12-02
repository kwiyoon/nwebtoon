package com.kwiyoon.nwebtoon.cookie.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.LocalDateTime;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** 잔액 변동 기록. 쌓기만 하고 수정·삭제하지 않는다. 수량 합계 = 지갑 잔액. */
@Entity
@Table(
    name = "cookie_histories",
    uniqueConstraints =
        @UniqueConstraint(
            name = "uk_cookie_histories_user_idempotency_key",
            columnNames = {"user_id", "idempotency_key"}))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class CookieHistory {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @Column(nullable = false)
  private Long userId;

  @Enumerated(EnumType.STRING)
  @JdbcTypeCode(SqlTypes.VARCHAR)
  @Column(nullable = false, length = 10)
  private CookieHistoryType type;

  // 저장값은 부호 포함: 충전 +수량, 사용 −수량.
  // 부호를 포함해 저장해야 내역 합계 = 지갑 잔액이 된다
  @Column(nullable = false)
  private int amount;

  // 다른 패키지(content의 회차)는 번호로만 참조. 사용 기록일 때만 채운다
  private Long episodeId;

  // 충전 기록일 때만 채운다. 재시도로 인한 중복 충전을 막는다
  @Column(length = 36)
  private String idempotencyKey;

  @CreationTimestamp
  @Column(nullable = false, updatable = false)
  private LocalDateTime createdAt;

  private CookieHistory(
      Long userId, CookieHistoryType type, int amount, Long episodeId, String idempotencyKey) {
    this.userId = userId;
    this.type = type;
    this.amount = amount;
    this.episodeId = episodeId;
    this.idempotencyKey = idempotencyKey;
  }

  public static CookieHistory charge(Long userId, int amount, UUID idempotencyKey) {
    requirePositive(amount);
    if (idempotencyKey == null) {
      throw new IllegalArgumentException("idempotencyKey is required for a charge");
    }
    // UUID 표준 표기(소문자)로 저장해 같은 키는 항상 같은 문자열이 된다
    return new CookieHistory(
        userId, CookieHistoryType.CHARGE, amount, null, idempotencyKey.toString());
  }

  public static CookieHistory use(Long userId, int amount, Long episodeId) {
    requirePositive(amount);
    if (episodeId == null) {
      throw new IllegalArgumentException("episodeId is required for a use");
    }
    return new CookieHistory(userId, CookieHistoryType.USE, -amount, episodeId, null);
  }

  // 부호는 종류(충전/사용)로 정해지므로 수량은 항상 양수로 받는다
  private static void requirePositive(int amount) {
    if (amount < 1) {
      throw new IllegalArgumentException("amount must be at least 1: " + amount);
    }
  }
}
