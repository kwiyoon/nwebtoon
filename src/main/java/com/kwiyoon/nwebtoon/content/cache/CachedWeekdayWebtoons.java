package com.kwiyoon.nwebtoon.content.cache;

import com.kwiyoon.nwebtoon.content.dto.ImageResponse;
import java.time.LocalDateTime;
import java.util.List;

/** 한 요일의 작품들. 최근 공개 시각은 채운 시점 기준이고, 그 뒤에 공개될 시각을 함께 담아 응답할 때 보정한다. */
public record CachedWeekdayWebtoons(List<Item> items) {

  public record Item(
      Long id,
      String title,
      String author,
      ImageResponse thumbnail,
      long subscriberCount,
      LocalDateTime lastOpenAt,
      List<LocalDateTime> upcomingOpenAts) {

    /** 요청 시각 기준 가장 최근에 공개된 시각. 채운 뒤 공개 시각이 지난 회차도 반영한다. 공개된 회차가 없으면 null. */
    public LocalDateTime lastOpenAtOf(LocalDateTime now) {
      LocalDateTime last = lastOpenAt;
      for (LocalDateTime openAt : upcomingOpenAts) {
        if (!openAt.isAfter(now) && (last == null || openAt.isAfter(last))) {
          last = openAt;
        }
      }
      return last;
    }
  }
}
