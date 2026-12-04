package com.kwiyoon.nwebtoon.content.dto;

import com.kwiyoon.nwebtoon.common.time.KstTime;
import com.kwiyoon.nwebtoon.content.domain.Episode;
import java.time.OffsetDateTime;
import java.util.List;

/** 등록·수정된 회차 정보 (작가용). */
public record EpisodeDetailResponse(
    Long webtoonId,
    int episodeNo,
    String title,
    ImageResponse thumbnail,
    List<EpisodeViewResponse.Image> images,
    OffsetDateTime openAt,
    OffsetDateTime freeAt,
    int price) {

  public static EpisodeDetailResponse from(Long webtoonId, Episode e) {
    return new EpisodeDetailResponse(
        webtoonId,
        e.getEpisodeNo(),
        e.getTitle(),
        ImageResponse.from(e.getThumbnail()),
        e.getImages().stream()
            .map(i ->
                new EpisodeViewResponse.Image(
                    i.getSeq(),
                    i.getImage().getUrl(),
                    i.getImage().getWidth(),
                    i.getImage().getHeight()))
            .toList(),
        KstTime.toOffset(e.getOpenAt()),
        KstTime.toOffset(e.getFreeAt()),
        e.getPrice());
  }
}
