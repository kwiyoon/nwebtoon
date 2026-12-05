package com.kwiyoon.nwebtoon.common.cache;

import com.github.benmanes.caffeine.cache.CacheLoader;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.LoadingCache;
import com.github.benmanes.caffeine.cache.Ticker;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.cache.CaffeineCacheMetrics;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.Executor;
import java.util.function.BiFunction;

/**
 * 앱 메모리(Caffeine)를 Redis 앞에 둔 2단 캐시의 앞단. 앞단에 없으면 불러오기 함수(Redis, 그다음 DB)로 채운다.
 *
 * <p>같은 서버 안에서 같은 키를 동시에 처음 찾으면 Caffeine이 불러오기를 한 번만 실행하고 나머지는 그 결과를 기다린다. 이것이 서버 안
 * single-flight이고, Redis가 비어 있어도 DB로 가는 요청은 서버당 키마다 하나다.
 *
 * <p>갱신 시각(refreshAfterWrite)이 지난 뒤 처음 온 요청에는 옛 값을 바로 주고, 새 값은 별도 스레드에서 불러온다. 만료
 * 시각(expireAfterWrite)이 지나면 옛 값도 주지 않고 새로 불러올 때까지 기다린다. 불러오기 함수가 null을 주면(없는 값) 담지 않는다.
 *
 * <p>요청이 직접 불러오는 것과 뒤에서 갱신하는 것은 키마다 진행 중인 불러오기 하나를 같이 쓴다. 갱신이 아직 끝나지 않았는데 만료 시각이 지나도, 요청은 새로 불러오지
 * 않고 그 갱신이 끝나기를 기다린다.
 */
public class TwoLevelCache<K, V> {

  private final boolean enabled;
  private final BiFunction<K, LoadPath, V> remoteLoader;
  private final LoadingCache<K, V> local;
  // 키마다 진행 중인 불러오기. 요청 경로와 갱신 경로가 함께 쓴다
  private final ConcurrentMap<K, CompletableFuture<V>> inFlight = new ConcurrentHashMap<>();

  public TwoLevelCache(
      boolean enabled,
      BiFunction<K, LoadPath, V> remoteLoader,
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
            .build(
                new CacheLoader<K, V>() {
                  @Override
                  public V load(K key) {
                    return loadShared(key, LoadPath.REQUEST);
                  }

                  @Override
                  public CompletableFuture<V> asyncReload(K key, V oldValue, Executor executor) {
                    // 갱신 풀에서만 돌고, 같은 키가 이미 불러와지는 중이면 그 결과를 같이 쓴다
                    return CompletableFuture.supplyAsync(
                        () -> loadShared(key, LoadPath.REFRESH), executor);
                  }
                });
  }

  /**
   * 같은 키를 불러오는 중이면 그 결과를 기다리고, 아니면 직접 불러온다. 불러오기에서 난 예외는 기다린 쪽에도 그대로 올라간다. 먼저 시작한 쪽의 경로(요청/갱신)가
   * Redis 지표의 path 태그가 된다.
   *
   * <p>미리 채우기가 시작한 불러오기를 기다리다 Redis 오류(CacheUnavailableException)를 받은 경우, 요청·갱신 경로는 그 오류를 받지 않고 요청
   * 경로로 다시 불러온다. 이때도 키마다 진행 중인 불러오기 하나를 같이 쓰므로 DB로 가는 요청은 키마다 하나다. 미리 채우기는 그 예외를 그대로 받아 실행을 멈춘다.
   */
  private V loadShared(K key, LoadPath path) {
    while (true) {
      CompletableFuture<V> mine = new CompletableFuture<>();
      CompletableFuture<V> running = inFlight.putIfAbsent(key, mine);
      if (running != null) {
        try {
          return await(running);
        } catch (CacheUnavailableException e) {
          if (path.warmup()) {
            throw e;
          }
          // 실패한 불러오기가 남아 있어도 다시 붙지 않게 치우고, 요청 경로로 다시 시도한다
          inFlight.remove(key, running);
          path = LoadPath.REQUEST;
          continue;
        }
      }
      try {
        mine.complete(remoteLoader.apply(key, path));
      } catch (Throwable t) {
        mine.completeExceptionally(t);
      } finally {
        inFlight.remove(key, mine);
      }
      return await(mine);
    }
  }

  private static <V> V await(CompletableFuture<V> future) {
    try {
      return future.join();
    } catch (CompletionException e) {
      Throwable cause = e.getCause();
      if (cause instanceof RuntimeException runtime) {
        throw runtime;
      }
      if (cause instanceof Error error) {
        throw error;
      }
      throw e;
    }
  }

  /** 캐시를 껐으면 앞단도 거치지 않고 바로 불러오기 함수를 부른다. */
  public V get(K key) {
    if (!enabled) {
      return remoteLoader.apply(key, LoadPath.REQUEST);
    }
    return local.get(key);
  }

  /**
   * 미리 채우기용. 독자 요청이 아니므로 앞단 적중·미스 지표를 올리지 않는다(앞단을 asMap으로만 건드린다). force가 아니면 앞단에 있을 때 아무것도 하지 않고,
   * 없으면 Redis(없으면 DB) 경로로 채운다. force면 Redis에 있어도 DB에서 다시 읽어 Redis에 새 만료 시간으로 담고 앞단에도 넣는다.
   */
  public void warm(K key, boolean force) {
    if (!enabled) {
      return;
    }
    if (!force && local.asMap().containsKey(key)) {
      return;
    }
    V value;
    if (force) {
      // 진행 중인 불러오기에 붙지 않고 직접 DB에서 읽어 Redis에 새 만료 시간으로 담는다. 붙으면 그 불러오기가 Redis
      // 적중일 뿐일 때 만료 시간이 새로 안 잡혀 공개 전에 키가 사라질 수 있다. 미리 채우기는 10초마다 한 번 돌고 키마다
      // 한 번만 강제로 읽으므로, 늘어나는 DB 읽기는 키당 10초에 최대 한 번이다
      value = remoteLoader.apply(key, LoadPath.WARMUP_FORCE);
    } else {
      value = loadShared(key, LoadPath.WARMUP);
    }
    if (value == null) {
      return;
    }
    if (force) {
      putLocalWithoutWaiting(key, value);
    } else {
      local.asMap().put(key, value);
    }
  }

  /**
   * 강제 미리 채우기의 앞단 갱신. Redis에는 이미 새 만료 시간으로 담았으므로 앞단 갱신은 못 해도 된다. Caffeine의 put은 같은 키를 불러오는 중이면 그
   * 불러오기가 끝나기를 기다리는데, 미리 채우기는 한 스레드에서 키를 차례로 처리하므로 여기서 기다리면 뒤 키의 Redis 갱신까지 늦어진다. 그래서 같은 키를 불러오는
   * 중이면 앞단 갱신을 건너뛴다(그 불러오기가 Redis의 새 값을 읽거나 곧 만료돼 다시 불러온다). 아니면 진행 중 표시를 먼저 달고 값을 채워 둔 채로 넣어, 그 사이에
   * 시작한 불러오기가 이 값을 그대로 받아 가므로 서로 기다리지 않는다.
   */
  private void putLocalWithoutWaiting(K key, V value) {
    CompletableFuture<V> mine = new CompletableFuture<>();
    if (inFlight.putIfAbsent(key, mine) != null) {
      return;
    }
    mine.complete(value);
    try {
      local.asMap().put(key, value);
    } finally {
      inFlight.remove(key, mine);
    }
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
