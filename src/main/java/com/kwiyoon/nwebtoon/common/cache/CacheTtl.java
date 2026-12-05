package com.kwiyoon.nwebtoon.common.cache;

import java.time.Duration;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 캐시 만료 시간을 정하는 유일한 곳. 기준 시간에 ±10% 지터를 더해 키마다 만료 시각을 흩뜨린다.
 *
 * <p>미리 채우기는 많은 키를 같은 순간에 채운다. 만료 시간이 같으면 그 키들이 한꺼번에 만료되고, 23시 몰림이 아직 이어지는 중에 모든 서버의 불러오기가 동시에 DB로
 * 몰린다(캐시 눈사태). 지터가 만료 시각을 흩뜨려 이를 막는다. 기준 50초면 45~55초이고, 앞단 5초를 더해도 상한이 60초라 "1분 안에 반영" 기준을 넘지 않는다.
 */
public final class CacheTtl {

  private static final double JITTER_RATIO = 0.1;

  private CacheTtl() {}

  /** 지터를 켠 만료 시간. */
  public static Duration resolve(Duration base) {
    return resolve(base, true);
  }

  /** 지터를 끄면(측정 비교용) 기준 시간을 그대로 돌려준다. */
  public static Duration resolve(Duration base, boolean jitterEnabled) {
    if (!jitterEnabled) {
      return base;
    }
    long baseMillis = base.toMillis();
    long bound = (long) (baseMillis * JITTER_RATIO);
    if (bound <= 0) {
      return base;
    }
    long offset = ThreadLocalRandom.current().nextLong(-bound, bound + 1);
    return Duration.ofMillis(baseMillis + offset);
  }
}
