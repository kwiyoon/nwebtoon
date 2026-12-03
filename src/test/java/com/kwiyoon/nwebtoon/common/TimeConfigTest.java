package com.kwiyoon.nwebtoon.common;

import static org.assertj.core.api.Assertions.assertThat;

import com.kwiyoon.nwebtoon.common.time.TimeConfig;
import java.time.Clock;
import java.time.LocalDateTime;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class TimeConfigTest {

  @Test
  @DisplayName("[#4-AC5] 서비스가 쓰는 시계는 밀리초 단위라 DB 전달 시 반올림으로 공개 시각을 넘지 않는다")
  void clockHasNoSubMillisecondPart() {
    Clock clock = new TimeConfig().clock();
    for (int i = 0; i < 1000; i++) {
      assertThat(LocalDateTime.now(clock).getNano() % 1_000_000).isZero();
    }
    assertThat(clock.getZone()).isEqualTo(TimeConfig.ZONE);
  }
}
