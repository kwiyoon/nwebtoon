package com.kwiyoon.nwebtoon.content.domain;

import jakarta.persistence.AttributeOverride;
import jakarta.persistence.AttributeOverrides;
import jakarta.persistence.Column;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDateTime;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** 연재 작품. 작가 한 명이 연재하고, 연재 요일은 하나다. */
@Entity
@Table(name = "webtoons")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Webtoon {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  // 다른 패키지(common의 사용자)는 번호로만 참조
  @Column(nullable = false)
  private Long authorId;

  @Column(nullable = false, length = 100)
  private String title;

  @Column(length = 1000)
  private String description;

  // 요일별 작품 목록의 기준. 작품당 하나
  @Enumerated(EnumType.STRING)
  @JdbcTypeCode(SqlTypes.VARCHAR)
  @Column(nullable = false, length = 3)
  private Weekday weekday;

  // 작품 목록에 보이는 대표 이미지
  @Embedded
  @AttributeOverrides({
    @AttributeOverride(
        name = "url",
        column = @Column(name = "thumbnail_url", nullable = false, length = 500)),
    @AttributeOverride(
        name = "width",
        column = @Column(name = "thumbnail_width", nullable = false)),
    @AttributeOverride(
        name = "height",
        column = @Column(name = "thumbnail_height", nullable = false))
  })
  private Image thumbnail;

  // 관심 등록자 수. 요청마다 세지 않도록 관심 등록·취소 때 ±1 한다
  @Column(nullable = false)
  private long subscriberCount;

  @CreationTimestamp
  @Column(nullable = false, updatable = false)
  private LocalDateTime createdAt;

  public Webtoon(
      Long authorId, String title, String description, Weekday weekday, Image thumbnail) {
    this.authorId = authorId;
    this.title = title;
    this.description = description;
    this.weekday = weekday;
    this.thumbnail = thumbnail;
  }

  /** 관심 행을 실제로 넣었을 때만 부른다. 작품 행 락을 잡은 상태여야 한다. */
  public void increaseSubscriberCount() {
    subscriberCount++;
  }

  /** 관심 행을 실제로 지웠을 때만 부른다. 작품 행 락을 잡은 상태여야 한다. */
  public void decreaseSubscriberCount() {
    subscriberCount--;
  }
}
