package com.kwiyoon.nwebtoon.common.time;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;

/** DB에 저장된 서울 시각을 응답용 +09:00 시각으로 바꾼다. */
public final class KstTime {

  private KstTime() {}

  public static OffsetDateTime toOffset(LocalDateTime time) {
    return time == null ? null : time.atZone(TimeConfig.ZONE).toOffsetDateTime();
  }
}
