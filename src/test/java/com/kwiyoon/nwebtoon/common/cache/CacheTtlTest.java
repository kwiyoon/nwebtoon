package com.kwiyoon.nwebtoon.common.cache;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class CacheTtlTest {

  private static final Duration BASE = Duration.ofSeconds(50);

  @Test
  @DisplayName("[#19-AC6] 지터를 켜면 만료 시간은 기준 50초의 ±10% 안(45~55초)이고 값이 흩어진다")
  void jitterStaysWithinTenPercent() {
    Set<Duration> seen = new HashSet<>();
    for (int i = 0; i < 2_000; i++) {
      Duration ttl = CacheTtl.resolve(BASE, true);
      assertThat(ttl).isBetween(Duration.ofSeconds(45), Duration.ofSeconds(55));
      seen.add(ttl);
    }
    assertThat(seen.size()).isGreaterThan(100);
    // 앞단 5초를 더해도 1분을 넘지 않는다
    assertThat(Duration.ofSeconds(55).plus(Duration.ofSeconds(5)))
        .isLessThanOrEqualTo(Duration.ofSeconds(60));
  }

  @Test
  @DisplayName("[#19-AC6] 지터를 끄면 만료 시간은 항상 기준 50초 그대로다")
  void jitterDisabledReturnsBase() {
    for (int i = 0; i < 100; i++) {
      assertThat(CacheTtl.resolve(BASE, false)).isEqualTo(BASE);
    }
  }
}
