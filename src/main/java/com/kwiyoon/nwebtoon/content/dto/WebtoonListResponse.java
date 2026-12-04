package com.kwiyoon.nwebtoon.content.dto;

import com.kwiyoon.nwebtoon.content.domain.Weekday;
import java.util.List;

/** 요일별 작품 목록. */
public record WebtoonListResponse(Weekday weekday, List<Item> items) {

  public record Item(
      Long webtoonId,
      String title,
      String author,
      ImageResponse thumbnail,
      long subscriberCount,
      boolean updatedToday) {}
}
