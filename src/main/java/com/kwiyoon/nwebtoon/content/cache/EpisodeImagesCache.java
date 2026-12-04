package com.kwiyoon.nwebtoon.content.cache;

import com.kwiyoon.nwebtoon.common.cache.RedisCacheClient;
import java.time.Duration;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 회차 이미지 목록 캐시. 키는 회차 번호(ID). */
@Component
@RequiredArgsConstructor
public class EpisodeImagesCache {

  static final String NAME = "episode-images";
  // 회차 수정이 삭제 실패와 상관없이 1분 안에 보이도록 다른 캐시와 같은 50초로 둔다
  private static final Duration TTL = Duration.ofSeconds(50);

  private final RedisCacheClient client;

  public CachedEpisodeImages get(Long episodeId, Supplier<CachedEpisodeImages> loader) {
    return client.get(NAME, String.valueOf(episodeId), CachedEpisodeImages.class, TTL, loader);
  }

  public boolean evict(Long episodeId) {
    return client.evict(NAME, String.valueOf(episodeId));
  }
}
