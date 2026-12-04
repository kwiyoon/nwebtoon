package com.kwiyoon.nwebtoon.support;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayDeque;
import java.util.Deque;

/** 테스트에서 "지금"을 원하는 시각으로 고정하는 시계. */
public class MutableClock extends Clock {

  private static final ZoneId ZONE = ZoneId.of("Asia/Seoul");
  private Instant instant = Instant.now();
  // 지정하면 instant()를 부를 때마다 차례로 돌려준다 (시각을 두 번 읽는 사이 시간이 흐르는 상황 재현)
  private final Deque<Instant> sequence = new ArrayDeque<>();

  public void setTo(LocalDateTime seoulTime) {
    this.instant = seoulTime.atZone(ZONE).toInstant();
  }

  public void reset() {
    this.instant = Instant.now();
    sequence.clear();
  }

  /** instant()를 부를 때마다 주어진 시각을 차례로 돌려주고, 다 쓰면 마지막 시각에 머문다. */
  public void tickThrough(LocalDateTime... seoulTimes) {
    sequence.clear();
    for (LocalDateTime time : seoulTimes) {
      sequence.add(time.atZone(ZONE).toInstant());
    }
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
    if (!sequence.isEmpty()) {
      instant = sequence.poll();
    }
    return instant;
  }
}
