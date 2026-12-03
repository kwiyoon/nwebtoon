package com.kwiyoon.nwebtoon.content.dto;

import java.time.OffsetDateTime;
import java.util.List;

/** 회차 보기. 이미지는 순서대로 전부 담는다. 이전/다음 회차 번호는 공개된 회차 기준. */
public record EpisodeViewResponse(
    Long webtoonId,
    int episodeNo,
    String title,
    List<Image> images,
    Integer prevEpisodeNo,
    Integer nextEpisodeNo,
    OffsetDateTime openAt) {

  public record Image(int seq, String url, int width, int height) {}
}
