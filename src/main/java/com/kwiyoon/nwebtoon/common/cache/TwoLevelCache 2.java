package com.kwiyoon.nwebtoon.common.cache;

import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.LoadingCache;
import com.github.benmanes.caffeine.cache.Ticker;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.cache.CaffeineCacheMetrics;
import java.time.Duration;
import java.util.concurrent.Executor;
import java.util.function.Function;

/**
 * 앱 메모리(Caffeine)를 Redis 앞에 둔 2단 캐시의 앞단. 앞단에 없으면 불러오기 함수(Redis, 그다음 DB)로 채운다.
 *
 * <p>같은 서버 안에서 같은 키를 동시에 처음 찾으면 Caffeine이 불러오기를 한 번만 실행하고 나머지는 그 결과를 기다린다. 이것이 서버 안 single-flight이고, Redis가
 * 비어 있어도 DB로 가는 요청은 서버당 키마다 하나다.
 *
 * <p>갱신 시각(refreshAfterWrite)이 지난 뒤 처음 온 요청에는 옛 값을 바로 주고, 새 값은 별도 스레드에서 불러온다. 만료 시각(expireAfterWrite)이 지나면 옛 값도
 * 주지 않고 새로 불러올 때까지 기다린다. 불러오기 함수가 null을 주면(없는 값) 담지 않는다.
 */
public class TwoLevelCache<K, V> {

  private final boolean enabled;
  private final Function<K, V> remoteLoader;
  private final LoadingCache<K, V> local;

  public TwoLevelCache(
      boolean enabled,
      Function<K, V> remoteLoader,
      int maximumSize,
      Duration refreshAfterWrite,
      Duration expireAfterWrite,
      Executor refreshExecutor,
      Ticker ticker) {
    this.enabled = enabled;
    this.remoteLoader = remoteLoader;
    this.local =
        Caffeine.newBuilder()
            .maximumSize(maximumSize)
            .refreshAfterWrite(refreshAfterWrite)
            .expireAfterWrite(expireAfterWrite)
            .executor(refreshExecutor)
            .ticker(ticker)
            .recordStats()
            .build(key -> remoteLoader.apply(key));
  }

  /** 캐시를 껐으면 앞단도 거치지 않고 바로 불러오기 함수를 부른다. */
  public V get(K key) {
    if (!enabled) {
      return remoteLoader.apply(key);
    }
    return local.get(key);
  }

  /** 이 서버의 앞단에서만 지운다. 다른 서버의 앞단은 만료 시간 안에 사라진다. */
  public void invalidate(K key) {
    local.invalidate(key);
  }

  public void invalidateAll() {
    local.invalidateAll();
  }

  /** 앞단 적중·미스를 cache.gets{cache=이름, result=hit|miss}로 기록한다. */
  public void bindMetrics(MeterRegistry meterRegistry, String cacheName) {
    CaffeineCacheMetrics.monitor(meterRegistry, local, cacheName);
  }
}
