package com.kwiyoon.nwebtoon.content.cache;

import com.kwiyoon.nwebtoon.common.cache.RedisCacheClient;
import com.kwiyoon.nwebtoon.common.cache.TwoLevelCache;
import com.kwiyoon.nwebtoon.common.cache.TwoLevelCacheFactory;
import com.kwiyoon.nwebtoon.content.service.ContentCacheLoader;
import java.time.Duration;
import org.springframework.stereotype.Component;

/** 회차 이미지 목록 캐시. 키는 회차 번호(ID). 앱 메모리 → Redis → DB 순으로 찾는다. */
@Component
public class EpisodeImagesCache {

  static final String NAME = "episode-images";
  // 회차 수정이 삭제 실패와 상관없이 1분 안에 보이도록 다른 캐시와 같은 50초로 둔다
  private static final Duration TTL = Duration.ofSeconds(50);
  // 회차 하나당 이미지 수십 개 URL이라 작품 캐시보다 키가 많다. 인기 회차가 몰리므로 5천 개면 충분하다
  private static final int LOCAL_MAX_SIZE = 5_000;

  private final RedisCacheClient client;
  private final TwoLevelCache<Long, CachedEpisodeImages> local;

  public EpisodeImagesCache(
      RedisCacheClient client, TwoLevelCacheFactory factory, ContentCacheLoader loader) {
    this.client = client;
    this.local =
        factory.create(
            NAME,
            CachedEpisodeImages.class,
            String::valueOf,
            TTL,
            loader::loadEpisodeImages,
            LOCAL_MAX_SIZE);
  }

  public CachedEpisodeImages get(Long episodeId) {
    return local.get(episodeId);
  }

  /** 미리 채우기. force면 Redis에 있어도 DB에서 다시 읽어 만료 시간을 새로 준다. 독자 적중·미스 지표에는 잡히지 않는다. */
  public void warm(Long episodeId, boolean force) {
    local.warm(episodeId, force);
  }

  /** Redis를 먼저 지우고 이 서버의 앞단을 지운다. 순서가 반대면 그 사이에 앞단이 Redis의 옛 값을 다시 가져올 수 있다. */
  public boolean evict(Long episodeId) {
    boolean evicted = client.evict(NAME, String.valueOf(episodeId));
    local.invalidate(episodeId);
    return evicted;
  }

  /** 이 서버의 앞단에서만 그 키를 지운다. Redis를 건드리지 않아 요청 스레드에서 불러도 가볍다. */
  public void evictLocal(Long episodeId) {
    local.invalidate(episodeId);
  }

  /** 이 서버의 앞단만 모두 비운다. 테스트 사이에 값이 남지 않게 하는 용도다. */
  public void invalidateAllLocal() {
    local.invalidateAll();
  }
}
