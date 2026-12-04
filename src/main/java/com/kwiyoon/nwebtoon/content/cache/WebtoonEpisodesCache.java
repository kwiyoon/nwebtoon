package com.kwiyoon.nwebtoon.content.cache;

import com.kwiyoon.nwebtoon.common.cache.RedisCacheClient;
import com.kwiyoon.nwebtoon.common.cache.TwoLevelCache;
import com.kwiyoon.nwebtoon.common.cache.TwoLevelCacheFactory;
import com.kwiyoon.nwebtoon.content.service.ContentCacheLoader;
import java.time.Duration;
import org.springframework.stereotype.Component;

/** 작품 정보와 전체 회차 캐시. 키는 작품 번호. 앱 메모리 → Redis → DB 순으로 찾는다. */
@Component
public class WebtoonEpisodesCache {

  static final String NAME = "webtoon-episodes";
  private static final Duration TTL = Duration.ofSeconds(50);
  // 작품이 약 1,000개고 작품당 약 20KB라, 2천 개면 인기 작품을 모두 담고도 앱 메모리 부담(약 40MB 이하)이 작다
  private static final int LOCAL_MAX_SIZE = 2_000;

  private final RedisCacheClient client;
  private final TwoLevelCache<Long, CachedWebtoonEpisodes> local;

  public WebtoonEpisodesCache(
      RedisCacheClient client, TwoLevelCacheFactory factory, ContentCacheLoader loader) {
    this.client = client;
    this.local =
        factory.create(
            NAME,
            CachedWebtoonEpisodes.class,
            String::valueOf,
            TTL,
            loader::loadWebtoonEpisodes,
            LOCAL_MAX_SIZE);
  }

  public CachedWebtoonEpisodes get(Long webtoonId) {
    return local.get(webtoonId);
  }

  /** Redis를 먼저 지우고 이 서버의 앞단을 지운다. 순서가 반대면 그 사이에 앞단이 Redis의 옛 값을 다시 가져올 수 있다. */
  public boolean evict(Long webtoonId) {
    boolean evicted = client.evict(NAME, String.valueOf(webtoonId));
    local.invalidate(webtoonId);
    return evicted;
  }

  /** 이 서버의 앞단만 모두 비운다. 테스트 사이에 값이 남지 않게 하는 용도다. */
  public void invalidateAllLocal() {
    local.invalidateAll();
  }
}
