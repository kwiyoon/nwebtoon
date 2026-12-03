package com.kwiyoon.nwebtoon.content.dto;

import com.kwiyoon.nwebtoon.content.domain.EpisodeAccess;
import com.kwiyoon.nwebtoon.content.domain.Weekday;
import java.time.OffsetDateTime;
import java.util.List;

/** 작품 상세 + 공개된 회차 목록(페이지 번호 방식). */
public record WebtoonDetailResponse(Webtoon webtoon, EpisodePage episodes) {

  public record Webtoon(
      Long webtoonId,
      String title,
      String author,
      Weekday weekday,
      String description,
      long subscriberCount,
      boolean subscribedByMe) {}

  public record EpisodePage(
      List<Episode> items, int page, int size, long totalCount, int totalPages) {}

  public record Episode(
      int episodeNo,
      String title,
      ImageResponse thumbnail,
      OffsetDateTime openAt,
      EpisodeAccess access,
      int price,
      OffsetDateTime freeAt,
      boolean purchasedByMe) {}
}
