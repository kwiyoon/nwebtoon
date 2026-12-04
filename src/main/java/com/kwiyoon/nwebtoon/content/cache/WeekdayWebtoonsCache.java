package com.kwiyoon.nwebtoon.content.cache;

import com.kwiyoon.nwebtoon.common.cache.RedisCacheClient;
import com.kwiyoon.nwebtoon.content.domain.Weekday;
import java.time.Duration;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 요일별 작품 목록 캐시. 키는 요일. */
@Component
@RequiredArgsConstructor
public class WeekdayWebtoonsCache {

  static final String NAME = "weekday-webtoons";
  private static final Duration TTL = Duration.ofSeconds(50);

  private final RedisCacheClient client;

  public CachedWeekdayWebtoons get(Weekday weekday, Supplier<CachedWeekdayWebtoons> loader) {
    return client.get(NAME, weekday.name(), CachedWeekdayWebtoons.class, TTL, loader);
  }

  public boolean evict(Weekday weekday) {
    return client.evict(NAME, weekday.name());
  }
}
