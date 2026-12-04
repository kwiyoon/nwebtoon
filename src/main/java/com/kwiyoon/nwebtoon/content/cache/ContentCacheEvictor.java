package com.kwiyoon.nwebtoon.content.cache;

import com.kwiyoon.nwebtoon.content.domain.Weekday;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** 회차를 등록·수정한 트랜잭션이 커밋된 뒤에 관련 캐시를 지운다. 커밋 전에 지우면 다른 요청이 옛 값을 다시 채울 수 있다. */
@Component
@RequiredArgsConstructor
public class ContentCacheEvictor {

  private final WebtoonEpisodesCache webtoonEpisodesCache;
  private final WeekdayWebtoonsCache weekdayWebtoonsCache;
  private final EpisodeImagesCache episodeImagesCache;

  /**
   * 그 작품의 회차 캐시와 그 요일의 목록 캐시를 지운다. imagesEpisodeId가 있으면 그 회차의 이미지 캐시도 지운다. 진행 중인 트랜잭션이 없으면 바로 지운다.
   */
  public void evictAfterCommit(Long webtoonId, Weekday weekday, Long imagesEpisodeId) {
    Runnable evict =
        () -> {
          webtoonEpisodesCache.evict(webtoonId);
          weekdayWebtoonsCache.evict(weekday);
          if (imagesEpisodeId != null) {
            episodeImagesCache.evict(imagesEpisodeId);
          }
        };
    if (!TransactionSynchronizationManager.isSynchronizationActive()) {
      evict.run();
      return;
    }
    TransactionSynchronizationManager.registerSynchronization(
        new TransactionSynchronization() {
          @Override
          public void afterCommit() {
            evict.run();
          }
        });
  }
}
