package com.kwiyoon.nwebtoon.content.cache;

import com.kwiyoon.nwebtoon.content.domain.Episode;
import com.kwiyoon.nwebtoon.content.domain.EpisodeAccess;
import com.kwiyoon.nwebtoon.content.domain.Weekday;
import com.kwiyoon.nwebtoon.content.dto.ImageResponse;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

/** 작품 하나의 정보와 공개 전을 포함한 모든 회차 (회차 번호 오름차순). 시각에 따라 달라지는 값은 원본 시각만 담는다. */
public record CachedWebtoonEpisodes(Info webtoon, List<Row> episodes) {

  public record Info(
      Long id,
      String title,
      String author,
      Weekday weekday,
      String description,
      ImageResponse thumbnail) {}

  public record Row(
      Long id,
      int episodeNo,
      String title,
      ImageResponse thumbnail,
      LocalDateTime openAt,
      LocalDateTime freeAt,
      int price) {

    /** 요청 시각 기준 열람 상태. */
    public EpisodeAccess accessAt(LocalDateTime now) {
      return Episode.accessOf(price, freeAt, now);
    }
  }

  /** 공개 시각이 지난 회차만 (회차 번호 오름차순). 공개 전 회차를 거르는 유일한 곳이다. */
  public List<Row> openedAt(LocalDateTime now) {
    return episodes.stream().filter(e -> !e.openAt().isAfter(now)).toList();
  }

  /** 공개된 회차 중 그 번호의 회차. 공개 전이거나 없으면 비어 있다. */
  public Optional<Row> findOpened(int episodeNo, LocalDateTime now) {
    return openedAt(now).stream().filter(e -> e.episodeNo() == episodeNo).findFirst();
  }
}
