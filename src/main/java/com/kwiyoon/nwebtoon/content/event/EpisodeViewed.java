package com.kwiyoon.nwebtoon.content.event;

import java.time.Clock;
import java.time.Instant;
import java.util.UUID;

/** 회차 보기가 성공했다는 사건. 조회수 집계는 이 사건을 받아 그날 조회수를 더한다. */
public record EpisodeViewed(String eventId, Instant occurredAt, long webtoonId) {

  public static EpisodeViewed of(long webtoonId, Clock clock) {
    return new EpisodeViewed(UUID.randomUUID().toString(), clock.instant(), webtoonId);
  }
}
