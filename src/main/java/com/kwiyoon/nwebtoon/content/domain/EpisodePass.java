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

/** 독자가 유료 회차를 볼 수 있는 영구 소장 권리. 구매할 때 발급된다. */
@Entity
@Table(
    name = "episode_passes",
    uniqueConstraints =
        @UniqueConstraint(
            name = "uk_episode_passes_user_episode",
            columnNames = {"user_id", "episode_id"}))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class EpisodePass {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  // 다른 패키지(common의 사용자)는 번호로만 참조
  @Column(nullable = false)
  private Long userId;

  // 독자와 회차의 짝만 저장하는 테이블이라 객체 연결 없이 번호로 둔다
  @Column(nullable = false)
  private Long episodeId;

  @CreationTimestamp
  @Column(nullable = false, updatable = false)
  private LocalDateTime purchasedAt;

  public EpisodePass(Long userId, Long episodeId) {
    this.userId = userId;
    this.episodeId = episodeId;
  }
}
