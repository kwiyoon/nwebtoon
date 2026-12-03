package com.kwiyoon.nwebtoon.common.time;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;

/** DB에 저장된 서울 시각을 응답용 +09:00 시각으로 바꾼다. */
public final class KstTime {

  private KstTime() {}

  /** 요청으로 받은 시각(어느 오프셋이든)을 서울 시각으로 바꾼다. */
  public static LocalDateTime toLocal(OffsetDateTime time) {
    return time == null ? null : time.atZoneSameInstant(TimeConfig.ZONE).toLocalDateTime();
  }

  public static OffsetDateTime toOffset(LocalDateTime time) {
    return time == null ? null : time.atZone(TimeConfig.ZONE).toOffsetDateTime();
  }
}
