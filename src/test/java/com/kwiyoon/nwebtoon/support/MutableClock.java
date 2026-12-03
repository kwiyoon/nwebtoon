package com.kwiyoon.nwebtoon.support;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;

/** 테스트에서 "지금"을 원하는 시각으로 고정하는 시계. */
public class MutableClock extends Clock {

  private static final ZoneId ZONE = ZoneId.of("Asia/Seoul");
  private Instant instant = Instant.now();

  public void setTo(LocalDateTime seoulTime) {
    this.instant = seoulTime.atZone(ZONE).toInstant();
  }

  public void reset() {
    this.instant = Instant.now();
  }

  @Override
  public ZoneId getZone() {
    return ZONE;
  }

  @Override
  public Clock withZone(ZoneId zone) {
    return Clock.fixed(instant, zone);
  }

  @Override
  public Instant instant() {
    return instant;
  }
}
