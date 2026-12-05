package com.kwiyoon.nwebtoon.content.cache;

import com.kwiyoon.nwebtoon.content.domain.Weekday;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 회차를 등록·수정한 트랜잭션이 커밋된 뒤에 관련 캐시를 지운다. 커밋 전에 지우면 다른 요청이 옛 값을 다시 채울 수 있다.
 *
 * <p>커밋 직후 지운 뒤 잠시 있다가 한 번 더 지운다(지연 이중 삭제). 지우기 직전에 DB에서 옛 값을 읽기 시작한 요청이 지운 뒤에 그 옛 값을 Redis에 채울 수
 * 있어서, 두 번째 삭제로 그 틈을 줄인다.
 */
@Slf4j
@Component
public class ContentCacheEvictor {

  private final WebtoonEpisodesCache webtoonEpisodesCache;
  private final WeekdayWebtoonsCache weekdayWebtoonsCache;
  private final EpisodeImagesCache episodeImagesCache;
  private final MeterRegistry meterRegistry;
  private final Duration secondEvictDelay;
  private final Duration retryInterval;
  private final int maxRetries;
  private final ScheduledThreadPoolExecutor scheduler =
      new ScheduledThreadPoolExecutor(
          1,
          runnable -> {
            Thread thread = new Thread(runnable, "cache-second-evict");
            thread.setDaemon(true);
            return thread;
          });

  public ContentCacheEvictor(
      WebtoonEpisodesCache webtoonEpisodesCache,
      WeekdayWebtoonsCache weekdayWebtoonsCache,
      EpisodeImagesCache episodeImagesCache,
      MeterRegistry meterRegistry,
      @Value("${nwebtoon.cache.second-evict-delay:1s}") Duration secondEvictDelay,
      @Value("${nwebtoon.cache.evict-retry-interval:1s}") Duration retryInterval,
      @Value("${nwebtoon.cache.evict-retry-limit:60s}") Duration retryLimit) {
    this.webtoonEpisodesCache = webtoonEpisodesCache;
    this.weekdayWebtoonsCache = weekdayWebtoonsCache;
    this.episodeImagesCache = episodeImagesCache;
    this.meterRegistry = meterRegistry;
    this.secondEvictDelay = secondEvictDelay;
    this.retryInterval = retryInterval;
    this.maxRetries =
        (int) Math.max(1, retryLimit.toMillis() / Math.max(1, retryInterval.toMillis()));
  }

  @PreDestroy
  void shutdown() {
    scheduler.shutdownNow();
  }

  /** 예약돼 있는 두 번째 삭제와 재시도를 모두 취소한다. 테스트 사이에 예약이 새어 나가지 않게 하는 용도다. */
  public void cancelPending() {
    scheduler.getQueue().clear();
  }

  /**
   * 그 작품의 회차 캐시와 그 요일의 목록 캐시를 지운다. imagesEpisodeId가 있으면 그 회차의 이미지 캐시도 지운다. 진행 중인 트랜잭션이 없으면 바로 지운다.
   * 어느 쪽 삭제가 실패해도 경고만 남기고 다시 시도한다.
   */
  public void evictAfterCommit(Long webtoonId, Weekday weekday, Long imagesEpisodeId) {
    Runnable evict =
        () -> {
          evictKey(WebtoonEpisodesCache.NAME, () -> webtoonEpisodesCache.evict(webtoonId));
          evictKey(WeekdayWebtoonsCache.NAME, () -> weekdayWebtoonsCache.evict(weekday));
          if (imagesEpisodeId != null) {
            evictKey(EpisodeImagesCache.NAME, () -> episodeImagesCache.evict(imagesEpisodeId));
          }
        };
    Runnable evictLocal =
        () -> {
          webtoonEpisodesCache.evictLocal(webtoonId);
          weekdayWebtoonsCache.evictLocal(weekday);
          if (imagesEpisodeId != null) {
            episodeImagesCache.evictLocal(imagesEpisodeId);
          }
        };
    Runnable evictTwice =
        () -> {
          evict.run();
          try {
            scheduler.schedule(evict, secondEvictDelay.toMillis(), TimeUnit.MILLISECONDS);
          } catch (RuntimeException e) {
            log.warn("두 번째 캐시 삭제 예약 실패: webtoonId={}, 원인={}", webtoonId, e.toString());
          }
        };
    if (!TransactionSynchronizationManager.isSynchronizationActive()) {
      evictTwice.run();
      return;
    }
    TransactionSynchronizationManager.registerSynchronization(
        new TransactionSynchronization() {
          @Override
          public void afterCommit() {
            // 앱 메모리 삭제는 Redis를 거치지 않아 가벼우므로 바로 한다
            evictLocal.run();
            // JDBC 커넥션은 afterCommit 콜백이 모두 끝난 뒤에야 풀로 돌아간다. Redis가 느릴 때(키 3개 x 최대 100ms)
            // 이미 커밋된 DB 커넥션을 붙잡고 있지 않도록, 첫 번째 Redis 삭제는 요청 스레드 밖에서 한다
            try {
              scheduler.execute(evictTwice);
            } catch (RuntimeException e) {
              log.warn("첫 번째 캐시 삭제 예약 실패: webtoonId={}, 원인={}", webtoonId, e.toString());
            }
          }
        });
  }

  /**
   * 키 하나를 지우고, Redis 오류로 못 지웠으면 1초 간격으로 최대 60초까지 요청 스레드 밖에서 다시 시도한다. 지우는 데 성공하면 거기서 멈춘다.
   *
   * <p>Redis가 죽어 있는 동안에는 읽기가 어차피 DB로 가므로 옛 값이 보이지 않는다. 하지만 Redis가 살아나는 순간 곧 열릴 회차가 빠진 옛 값이 남아 있으면 안
   * 되므로, 살아나고 약 1초 안에 그 값이 지워져 있어야 "공개 후 3초" 규칙이 지켜진다.
   */
  private void evictKey(String cacheName, BooleanSupplier evict) {
    if (!tryEvict(cacheName, evict)) {
      scheduleRetry(cacheName, evict, 1);
    }
  }

  private boolean tryEvict(String cacheName, BooleanSupplier evict) {
    try {
      return evict.getAsBoolean();
    } catch (RuntimeException e) {
      log.warn("캐시 삭제 실패: cache={}, 원인={}", cacheName, e.toString());
      return false;
    }
  }

  private void scheduleRetry(String cacheName, BooleanSupplier evict, int attempt) {
    try {
      scheduler.schedule(
          () -> {
            meterRegistry
                .counter(
                    "nwebtoon.cache.requests",
                    "cache",
                    cacheName,
                    "result",
                    "evict_retry",
                    "path",
                    "request")
                .increment();
            if (!tryEvict(cacheName, evict)) {
              if (attempt < maxRetries) {
                scheduleRetry(cacheName, evict, attempt + 1);
              } else {
                log.warn("캐시 삭제 재시도를 마칩니다, 만료 시간에 맡깁니다: cache={}", cacheName);
              }
            }
          },
          retryInterval.toMillis(),
          TimeUnit.MILLISECONDS);
    } catch (RuntimeException e) {
      log.warn("캐시 삭제 재시도 예약 실패: cache={}, 원인={}", cacheName, e.toString());
    }
  }
}
