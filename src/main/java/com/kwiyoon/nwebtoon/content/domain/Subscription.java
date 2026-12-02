package com.kwiyoon.nwebtoon.content.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.LocalDateTime;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.CreationTimestamp;

/** 독자의 관심작품 등록. 취소하면 삭제한다. */
@Entity
@Table(
    name = "subscriptions",
    uniqueConstraints =
        @UniqueConstraint(
            name = "uk_subscriptions_user_webtoon",
            columnNames = {"user_id", "webtoon_id"}))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Subscription {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  // 다른 패키지(common의 사용자)는 번호로만 참조
  @Column(nullable = false)
  private Long userId;

  // 독자와 작품의 짝만 저장하는 테이블이라 객체 연결 없이 번호로 둔다
  @Column(nullable = false)
  private Long webtoonId;

  @CreationTimestamp
  @Column(nullable = false, updatable = false)
  private LocalDateTime createdAt;

  public Subscription(Long userId, Long webtoonId) {
    this.userId = userId;
    this.webtoonId = webtoonId;
  }
}
