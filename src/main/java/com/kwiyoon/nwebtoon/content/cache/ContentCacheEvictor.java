package com.kwiyoon.nwebtoon.content.cache;

import com.kwiyoon.nwebtoon.content.domain.Weekday;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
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
  private final Duration secondEvictDelay;
  private final ScheduledExecutorService scheduler =
      Executors.newSingleThreadScheduledExecutor(runnable -> {
        Thread thread = new Thread(runnable, "cache-second-evict");
        thread.setDaemon(true);
        return thread;
      });

  public ContentCacheEvictor(
      WebtoonEpisodesCache webtoonEpisodesCache,
      WeekdayWebtoonsCache weekdayWebtoonsCache,
      EpisodeImagesCache episodeImagesCache,
      @Value("${nwebtoon.cache.second-evict-delay:1s}") Duration secondEvictDelay) {
    this.webtoonEpisodesCache = webtoonEpisodesCache;
    this.weekdayWebtoonsCache = weekdayWebtoonsCache;
    this.episodeImagesCache = episodeImagesCache;
    this.secondEvictDelay = secondEvictDelay;
  }

  @PreDestroy
  void shutdown() {
    scheduler.shutdownNow();
  }

  /**
   * 그 작품의 회차 캐시와 그 요일의 목록 캐시를 지운다. imagesEpisodeId가 있으면 그 회차의 이미지 캐시도 지운다. 진행 중인 트랜잭션이 없으면 바로 지운다.
   * 어느 쪽 삭제가 실패해도 경고만 남긴다.
   */
  public void evictAfterCommit(Long webtoonId, Weekday weekday, Long imagesEpisodeId) {
    Runnable evict =
        () -> {
          try {
            webtoonEpisodesCache.evict(webtoonId);
            weekdayWebtoonsCache.evict(weekday);
            if (imagesEpisodeId != null) {
              episodeImagesCache.evict(imagesEpisodeId);
            }
          } catch (RuntimeException e) {
            log.warn("캐시 삭제 실패, 만료 시간에 맡깁니다: webtoonId={}, 원인={}", webtoonId, e.toString());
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
            evictTwice.run();
          }
        });
  }
}
