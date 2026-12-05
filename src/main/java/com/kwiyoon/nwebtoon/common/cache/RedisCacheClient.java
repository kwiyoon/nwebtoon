package com.kwiyoon.nwebtoon.common.cache;

import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.function.Supplier;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Redis에 JSON 문자열로 값을 두는 읽기 캐시. 캐시마다 값 타입이 정해져 있어 타입 정보는 저장하지 않는다.
 *
 * <p>Redis 호출이 실패하면(시간 초과·연결 실패·값 해석 실패) 경고만 남기고 불러오기 함수(DB)로 대신 답한다(미리 채우기는 예외를 올려 실행을 멈추게 한다).
 * 불러오기 함수의 예외는 그대로 올린다. 캐시를 끄면 항상 불러오기 함수만 부른다.
 */
@Slf4j
@Component
public class RedisCacheClient {

  private static final String METRIC = "nwebtoon.cache.requests";

  private static final long WARN_INTERVAL_NANOS = Duration.ofSeconds(1).toNanos();
  // Redis가 실패한 직후 이 시간 동안은 DB로 읽은 값을 Redis에 담지 않는다
  private static final long SKIP_SET_NANOS = Duration.ofSeconds(1).toNanos();

  private final WarnThrottle getWarn = new WarnThrottle(WARN_INTERVAL_NANOS);
  private final WarnThrottle setWarn = new WarnThrottle(WARN_INTERVAL_NANOS);
  private final WarnThrottle evictWarn = new WarnThrottle(WARN_INTERVAL_NANOS);
  // 마지막으로 Redis 호출이 실패한 시각(nanoTime). 0이면 아직 없다
  private volatile long lastFailureNanos;

  private final StringRedisTemplate redis;
  private final JsonMapper jsonMapper;
  private final MeterRegistry meterRegistry;
  private final boolean enabled;
  private final boolean ttlJitterEnabled;

  public RedisCacheClient(
      StringRedisTemplate redis,
      JsonMapper jsonMapper,
      MeterRegistry meterRegistry,
      @Value("${nwebtoon.cache.enabled:true}") boolean enabled,
      @Value("${nwebtoon.cache.ttl-jitter-enabled:true}") boolean ttlJitterEnabled) {
    this.redis = redis;
    this.jsonMapper = jsonMapper;
    this.meterRegistry = meterRegistry;
    this.enabled = enabled;
    this.ttlJitterEnabled = ttlJitterEnabled;
  }

  /** 캐시에 있으면 그 값, 없으면 loader 결과를 담고 돌려준다. loader가 null을 주면 담지 않는다. */
  public <T> T get(
      String cacheName,
      String key,
      Class<T> type,
      Duration baseTtl,
      LoadPath path,
      Supplier<T> loader) {
    if (!enabled) {
      return loader.get();
    }
    String redisKey = cacheName + ":" + key;
    if (!path.force()) {
      String json;
      try {
        json = redis.opsForValue().get(redisKey);
      } catch (RuntimeException e) {
        count(cacheName, "error", path);
        markFailure();
        if (path.warmup()) {
          throw new CacheUnavailableException("Redis 조회 실패: key=" + redisKey, e);
        }
        if (getWarn.tryAcquire()) {
          log.warn("Redis 조회 실패, DB로 대신 답합니다: key={}, 원인={}", redisKey, e.toString());
        }
        return loader.get();
      }
      // 조회가 성공했으니 Redis가 돌아온 것으로 본다
      lastFailureNanos = 0;
      if (json != null) {
        try {
          T cached = jsonMapper.readValue(json, type);
          count(cacheName, "hit", path);
          return cached;
        } catch (RuntimeException e) {
          // 값을 읽지 못하면 없는 것으로 보고 새로 채운다
          log.warn("캐시 값 해석 실패, 새로 채웁니다: key={}, 원인={}", redisKey, e.toString());
        }
      }
    }
    // 강제로 다시 읽는 미리 채우기는 miss가 아니라 refill로 센다 (웜업으로 채운 키 수)
    count(cacheName, path.force() ? "refill" : "miss", path);
    T loaded = loader.get();
    if (loaded != null && !recentlyFailed(path)) {
      try {
        redis
            .opsForValue()
            .set(
                redisKey,
                jsonMapper.writeValueAsString(loaded),
                CacheTtl.resolve(baseTtl, ttlJitterEnabled));
        // Redis에 담기까지 끝난 미리 채우기만 채운 키로 센다 (실패는 error로 따로 센다)
        if (path.warmup()) {
          count(cacheName, "warmed", path);
        }
      } catch (RuntimeException e) {
        markFailure();
        if (path.warmup()) {
          count(cacheName, "error", path);
          throw new CacheUnavailableException("Redis 저장 실패: key=" + redisKey, e);
        }
        if (setWarn.tryAcquire()) {
          log.warn("Redis 저장 실패, 담지 않고 답합니다: key={}, 원인={}", redisKey, e.toString());
        }
      }
    }
    return loaded;
  }

  /**
   * 키를 지운다. 실패해도 요청을 막지 않고 경고만 남긴다 (남은 값은 만료 시간에 사라진다). 지웠으면(또는 캐시를 껐으면) true, Redis 오류로 못 지웠으면
   * false를 돌려줘 호출한 쪽이 다시 시도할 수 있게 한다.
   */
  public boolean evict(String cacheName, String key) {
    if (!enabled) {
      return true;
    }
    String redisKey = cacheName + ":" + key;
    try {
      redis.delete(redisKey);
      return true;
    } catch (RuntimeException e) {
      count(cacheName, "evict_error", LoadPath.REQUEST);
      markFailure();
      if (evictWarn.tryAcquire()) {
        log.warn("Redis 삭제 실패, 만료 시간에 맡깁니다: key={}, 원인={}", redisKey, e.toString());
      }
      return false;
    }
  }

  private void markFailure() {
    lastFailureNanos = System.nanoTime();
  }

  // Redis가 방금 실패했으면 요청 경로에서는 값을 담지 않는다 (끊긴 동안 쓰기가 쌓이지 않게). 미리 채우기는 실패를 알려야 하므로 그대로 시도한다
  private boolean recentlyFailed(LoadPath path) {
    long last = lastFailureNanos;
    return !path.warmup() && last != 0 && System.nanoTime() - last < SKIP_SET_NANOS;
  }

  // path: 요청이 직접 불러온 것(request)과 앞단이 뒤에서 갱신한 것(refresh)을 가른다
  private void count(String cacheName, String result, LoadPath path) {
    meterRegistry
        .counter(METRIC, "cache", cacheName, "result", result, "path", path.tag())
        .increment();
  }
}
