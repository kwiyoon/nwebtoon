package com.kwiyoon.nwebtoon.common.cache;

import java.time.Duration;

/** 캐시 만료 시간을 정하는 유일한 곳. 지금은 기준 시간을 그대로 쓴다. 키마다 시간을 흩뜨리는 지터는 여기에 넣는다. */
public final class CacheTtl {

  private CacheTtl() {}

  public static Duration resolve(Duration base) {
    return base;
  }
}
