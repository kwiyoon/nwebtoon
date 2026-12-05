package com.kwiyoon.nwebtoon.common.cache;

import com.github.benmanes.caffeine.cache.Ticker;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Function;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 캐시마다 같은 설정의 2단 캐시를 만든다. Redis 쪽 불러오기(Redis, 그다음 DB)는 RedisCacheClient가 맡고, 이 클래스는 앞단의 시간 설정과 갱신
 * 스레드를 정한다.
 */
@Component
public class TwoLevelCacheFactory {

  // 앞단 만료는 5초다. Redis 만료 상한 55초 + 앞단 5초 = 60초라 "1분 안에 반영" 기준을 넘지 않는다
  static final Duration LOCAL_EXPIRE_AFTER_WRITE = Duration.ofSeconds(5);
  // 만료 2초 전부터 옛 값을 주면서 뒤에서 새로 불러와, 인기 키에서 요청이 만료를 기다리지 않게 한다
  static final Duration LOCAL_REFRESH_AFTER_WRITE = Duration.ofSeconds(3);
  // 갱신은 공용 풀이 아니라 작은 고정 풀에서만 한다. 갱신이 DB를 몰아치지 않도록 동시에 2개까지만 돈다
  private static final int REFRESH_THREADS = 2;

  private final RedisCacheClient client;
  private final MeterRegistry meterRegistry;
  private final boolean enabled;
  private final ExecutorService refreshExecutor =
      Executors.newFixedThreadPool(
          REFRESH_THREADS,
          runnable -> {
            Thread thread = new Thread(runnable, "cache-refresh");
            thread.setDaemon(true);
            return thread;
          });

  public TwoLevelCacheFactory(
      RedisCacheClient client,
      MeterRegistry meterRegistry,
      @Value("${nwebtoon.cache.enabled:true}") boolean enabled) {
    this.client = client;
    this.meterRegistry = meterRegistry;
    this.enabled = enabled;
  }

  @PreDestroy
  void shutdown() {
    refreshExecutor.shutdownNow();
  }

  /**
   * @param name 캐시 이름 (Redis 키 앞부분이자 지표 태그)
   * @param keyOf 키를 Redis 키 뒷부분 문자열로 바꾸는 함수
   * @param dbLoader Redis에도 없을 때 DB에서 읽는 함수
   * @param maximumSize 앞단에 둘 수 있는 키 개수 상한
   */
  public <K, V> TwoLevelCache<K, V> create(
      String name,
      Class<V> type,
      Function<K, String> keyOf,
      Duration redisTtl,
      Function<K, V> dbLoader,
      int maximumSize) {
    TwoLevelCache<K, V> cache =
        new TwoLevelCache<>(
            enabled,
            (key, path) ->
                client.get(name, keyOf.apply(key), type, redisTtl, path, () -> dbLoader.apply(key)),
            maximumSize,
            LOCAL_REFRESH_AFTER_WRITE,
            LOCAL_EXPIRE_AFTER_WRITE,
            refreshExecutor,
            Ticker.systemTicker());
    if (enabled) {
      cache.bindMetrics(meterRegistry, name);
    }
    return cache;
  }
}
