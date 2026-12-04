package com.kwiyoon.nwebtoon.content.dto;

import java.time.LocalDate;
import java.util.List;

/** 날짜별 조회수 상위 작품. */
public record WebtoonRankingResponse(LocalDate date, List<Item> items) {

  public record Item(
      int rank, Long webtoonId, String title, ImageResponse thumbnail, long viewCount) {}
}
