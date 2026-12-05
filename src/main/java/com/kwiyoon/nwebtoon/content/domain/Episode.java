package com.kwiyoon.nwebtoon.content.domain;

import jakarta.persistence.AttributeOverride;
import jakarta.persistence.AttributeOverrides;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

/** 작품의 한 회차. 공개 시각 전에는 어디에도 노출되지 않고, 무료 전환 시각이 지나면 누구나 볼 수 있다. 그 사이에는 가격만큼 쿠키로 구매한 독자만 볼 수 있다. */
@Entity
@Table(
    name = "episodes",
    uniqueConstraints =
        @UniqueConstraint(
            name = "uk_episodes_webtoon_episode_no",
            columnNames = {"webtoon_id", "episode_no"}))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Episode {

  // 회차 하나의 이미지 장수 범위
  public static final int MIN_IMAGES = 1;
  public static final int MAX_IMAGES = 200;

  /** 일정 변경이 막히는 공개 직전 구간. */
  public static final java.time.Duration RESCHEDULE_CUTOFF = java.time.Duration.ofMinutes(1);

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  // 같은 패키지(content)라 객체로 연결. 작품 정보가 필요할 때만 읽는다
  @ManyToOne(fetch = FetchType.LAZY, optional = false)
  @JoinColumn(name = "webtoon_id", nullable = false)
  private Webtoon webtoon;

  // 작품 안에서 몇 화인지. 같은 작품에 같은 번호는 하나만 있다
  @Column(nullable = false)
  private int episodeNo;

  @Column(nullable = false, length = 100)
  private String title;

  // 회차 목록에 보이는 대표 이미지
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

  // 이 시각부터 회차가 목록·개수·보기에 노출된다
  @Column(nullable = false)
  private LocalDateTime openAt;

  // 이 시각부터 구매 없이 누구나 볼 수 있다. 공개 시각 이후여야 한다
  @Column(nullable = false)
  private LocalDateTime freeAt;

  // 무료 전환 전 구매에 필요한 쿠키 수. 0이면 공개 즉시 무료
  @Column(nullable = false)
  private int price;

  // 이 회차의 알림을 모든 대상자에게 만든 뒤 기록. 비어 있으면 아직 안 보냄
  private LocalDateTime notifiedAt;

  // 회차를 이루는 이미지들. 순서(seq) 오름차순. 밖에서는 읽기만 가능
  @Getter(AccessLevel.NONE)
  @OneToMany(mappedBy = "episode", cascade = CascadeType.ALL, orphanRemoval = true)
  @OrderBy("seq ASC")
  private List<EpisodeImage> images = new ArrayList<>();

  @CreationTimestamp
  @Column(nullable = false, updatable = false)
  private LocalDateTime createdAt;

  @UpdateTimestamp
  @Column(nullable = false)
  private LocalDateTime updatedAt;

  public Episode(
      Webtoon webtoon,
      int episodeNo,
      String title,
      Image thumbnail,
      LocalDateTime openAt,
      LocalDateTime freeAt,
      int price,
      List<Image> images) {
    this.webtoon = webtoon;
    this.episodeNo = episodeNo;
    this.title = title;
    this.thumbnail = thumbnail;
    this.openAt = openAt;
    this.freeAt = freeAt;
    this.price = price;
    replaceImages(images);
  }

  /** 공개 시각이 지났는지. 공개 전 회차는 어떤 응답에도 나타나지 않는다. */
  public boolean isOpenAt(LocalDateTime now) {
    return !openAt.isAfter(now);
  }

  /** 요청 시각 기준 열람 상태. 가격 0이거나 무료 전환 시각이 지났으면 무료. */
  public EpisodeAccess accessAt(LocalDateTime now) {
    return accessOf(price, freeAt, now);
  }

  /** 열람 상태 규칙. 엔티티와 캐시에 담은 원본 값이 같은 규칙으로 판단하도록 한 곳에 둔다. */
  public static EpisodeAccess accessOf(int price, LocalDateTime freeAt, LocalDateTime now) {
    return price == 0 || !freeAt.isAfter(now) ? EpisodeAccess.FREE : EpisodeAccess.PAID;
  }

  public List<EpisodeImage> getImages() {
    return Collections.unmodifiableList(images);
  }

  /** 이미지 목록을 통째로 교체한다. 전달 순서대로 1부터 다시 매기므로 순서가 겹치지 않는다. 이미지를 바꾸는 유일한 방법이다. */
  public void replaceImages(List<Image> newImages) {
    // 기존 목록을 지우기 전에 검사해, 잘못된 입력이면 기존 이미지가 그대로 남는다
    validateImages(newImages);
    images.clear();
    for (Image image : newImages) {
      images.add(new EpisodeImage(this, images.size() + 1, image));
    }
  }

  /**
   * 기존 이미지를 모두 지운다. (회차, 순서) 고유 제약 때문에, 교체할 때는 이걸 호출하고 DB에 반영(flush)한 뒤 replaceImages로 새 이미지를 넣는다.
   * Hibernate는 새 줄을 먼저 넣고 옛 줄을 나중에 지우기 때문이다.
   */
  public void clearImages() {
    images.clear();
  }

  public static void validateImages(List<Image> newImages) {
    if (newImages == null || newImages.size() < MIN_IMAGES || newImages.size() > MAX_IMAGES) {
      throw new IllegalArgumentException(
          "이미지는 "
              + MIN_IMAGES
              + "~"
              + MAX_IMAGES
              + "장이어야 합니다: "
              + (newImages == null ? null : newImages.size()));
    }
    if (newImages.stream().anyMatch(java.util.Objects::isNull)) {
      throw new IllegalArgumentException("이미지 목록에 빈 값이 있습니다");
    }
  }

  /**
   * 공개 시각·무료 전환 시각·가격 규칙. 공개 시각은 지금 이후, 가격은 0 이상, 가격이 0보다 크면 무료 전환 시각이 공개 시각보다 늦어야 한다 (유료 구간이 있어야
   * 한다). 가격이 0이면 공개 시각부터 무료다.
   */
  public static void validateSchedule(
      LocalDateTime openAt, LocalDateTime freeAt, int price, LocalDateTime now) {
    if (openAt == null || freeAt == null) {
      throw new IllegalArgumentException("공개 시각과 무료 전환 시각이 필요합니다");
    }
    if (!openAt.isAfter(now)) {
      throw new IllegalArgumentException("공개 시각은 지금 이후여야 합니다");
    }
    if (price < 0) {
      throw new IllegalArgumentException("가격은 0 이상이어야 합니다");
    }
    if (price > 0 && !freeAt.isAfter(openAt)) {
      throw new IllegalArgumentException("유료 회차는 무료 전환 시각이 공개 시각보다 늦어야 합니다");
    }
  }

  public void changeTitle(String title) {
    this.title = title;
  }

  public void changeThumbnail(Image thumbnail) {
    this.thumbnail = thumbnail;
  }

  /**
   * 공개 1분 전까지만 공개 시각·무료 전환 시각·가격을 바꿀 수 있다. 공개된 회차와 공개가 임박한 회차는 금지. 수정이 커밋되기 전에 원래 공개 시각이 지나 독자에게 보인
   * 회차가, 커밋 후 다시 숨겨지는 일을 막는다.
   */
  public void reschedule(LocalDateTime openAt, LocalDateTime freeAt, int price, LocalDateTime now) {
    if (!this.openAt.isAfter(now.plus(RESCHEDULE_CUTOFF))) {
      throw new IllegalArgumentException("공개됐거나 공개 1분 전인 회차의 공개 시각·무료 전환 시각·가격은 바꿀 수 없습니다");
    }
    validateSchedule(openAt, freeAt, price, now);
    this.openAt = openAt;
    this.freeAt = freeAt;
    this.price = price;
  }
}
