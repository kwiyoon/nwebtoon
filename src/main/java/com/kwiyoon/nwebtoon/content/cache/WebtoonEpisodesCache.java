package com.kwiyoon.nwebtoon.content.cache;

import com.kwiyoon.nwebtoon.common.cache.RedisCacheClient;
import java.time.Duration;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 작품 정보와 전체 회차 캐시. 키는 작품 번호. */
@Component
@RequiredArgsConstructor
public class WebtoonEpisodesCache {

  static final String NAME = "webtoon-episodes";
  private static final Duration TTL = Duration.ofSeconds(50);

  private final RedisCacheClient client;

  public CachedWebtoonEpisodes get(Long webtoonId, Supplier<CachedWebtoonEpisodes> loader) {
    return client.get(NAME, String.valueOf(webtoonId), CachedWebtoonEpisodes.class, TTL, loader);
  }

  public boolean evict(Long webtoonId) {
    return client.evict(NAME, String.valueOf(webtoonId));
  }
}
