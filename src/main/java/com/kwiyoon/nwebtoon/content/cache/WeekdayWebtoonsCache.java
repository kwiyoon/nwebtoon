package com.kwiyoon.nwebtoon.content.cache;

import com.kwiyoon.nwebtoon.common.cache.RedisCacheClient;
import com.kwiyoon.nwebtoon.common.cache.TwoLevelCache;
import com.kwiyoon.nwebtoon.common.cache.TwoLevelCacheFactory;
import com.kwiyoon.nwebtoon.content.domain.Weekday;
import com.kwiyoon.nwebtoon.content.service.ContentCacheLoader;
import java.time.Duration;
import org.springframework.stereotype.Component;

/** 요일별 작품 목록 캐시. 키는 요일. 앱 메모리 → Redis → DB 순으로 찾는다. */
@Component
public class WeekdayWebtoonsCache {

  static final String NAME = "weekday-webtoons";
  private static final Duration TTL = Duration.ofSeconds(50);
  // 키가 요일 7개뿐이다
  private static final int LOCAL_MAX_SIZE = 7;

  private final RedisCacheClient client;
  private final TwoLevelCache<Weekday, CachedWeekdayWebtoons> local;

  public WeekdayWebtoonsCache(
      RedisCacheClient client, TwoLevelCacheFactory factory, ContentCacheLoader loader) {
    this.client = client;
    this.local =
        factory.create(
            NAME,
            CachedWeekdayWebtoons.class,
            Weekday::name,
            TTL,
            loader::loadWeekdayWebtoons,
            LOCAL_MAX_SIZE);
  }

  public CachedWeekdayWebtoons get(Weekday weekday) {
    return local.get(weekday);
  }

  /** 미리 채우기. force면 Redis에 있어도 DB에서 다시 읽어 만료 시간을 새로 준다. 독자 적중·미스 지표에는 잡히지 않는다. */
  public void warm(Weekday weekday, boolean force) {
    local.warm(weekday, force);
  }

  /** Redis를 먼저 지우고 이 서버의 앞단을 지운다. 순서가 반대면 그 사이에 앞단이 Redis의 옛 값을 다시 가져올 수 있다. */
  public boolean evict(Weekday weekday) {
    boolean evicted = client.evict(NAME, weekday.name());
    local.invalidate(weekday);
    return evicted;
  }

  /** 이 서버의 앞단에서만 그 키를 지운다. Redis를 건드리지 않아 요청 스레드에서 불러도 가볍다. */
  public void evictLocal(Weekday weekday) {
    local.invalidate(weekday);
  }

  /** 이 서버의 앞단만 모두 비운다. 테스트 사이에 값이 남지 않게 하는 용도다. */
  public void invalidateAllLocal() {
    local.invalidateAll();
  }
}
