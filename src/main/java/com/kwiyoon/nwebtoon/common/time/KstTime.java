package com.kwiyoon.nwebtoon.common.time;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;

/** DB에 저장된 서울 시각을 응답용 +09:00 시각으로 바꾼다. */
public final class KstTime {

  private KstTime() {}

  /** 요청으로 받은 시각(어느 오프셋이든)을 서울 시각으로 바꾼다. */
  public static LocalDateTime toLocal(OffsetDateTime time) {
    // 밀리초로 잘라 시계와 같은 기준으로 맞춘다. DB 저장(마이크로초) 시 반올림으로 두 시각이 같아지는 것을 막는다
    return time == null
        ? null
        : time.atZoneSameInstant(TimeConfig.ZONE)
            .toLocalDateTime()
            .truncatedTo(java.time.temporal.ChronoUnit.MILLIS);
  }

  public static OffsetDateTime toOffset(LocalDateTime time) {
    return time == null ? null : time.atZone(TimeConfig.ZONE).toOffsetDateTime();
  }
}
