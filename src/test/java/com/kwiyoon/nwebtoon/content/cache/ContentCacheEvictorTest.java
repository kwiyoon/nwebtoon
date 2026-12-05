package com.kwiyoon.nwebtoon.content.cache;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.kwiyoon.nwebtoon.common.cache.RedisCacheClient;
import com.kwiyoon.nwebtoon.common.cache.TwoLevelCacheFactory;
import com.kwiyoon.nwebtoon.content.domain.Weekday;
import com.kwiyoon.nwebtoon.content.service.ContentCacheLoader;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** 커밋 뒤 첫 Redis 삭제가 요청 스레드를 붙잡지 않는지 본다. Redis 삭제는 래치로 붙잡아 느린 Redis를 흉내 낸다. */
class ContentCacheEvictorTest {

  private ContentCacheEvictor evictor;

  @AfterEach
  void tearDown() {
    if (evictor != null) {
      evictor.shutdown();
    }
    if (TransactionSynchronizationManager.isSynchronizationActive()) {
      TransactionSynchronizationManager.clearSynchronization();
    }
  }

  @Test
  @DisplayName("[#19-AC4] 커밋 직후 콜백은 느린 Redis를 기다리지 않고 바로 끝나며, 삭제는 그 뒤에 이뤄진다")
  void afterCommitDoesNotBlockOnRedis() throws Exception {
    WebtoonEpisodesCache episodes = mock(WebtoonEpisodesCache.class);
    WeekdayWebtoonsCache weekdays = mock(WeekdayWebtoonsCache.class);
    EpisodeImagesCache images = mock(EpisodeImagesCache.class);
    CountDownLatch redisEntered = new CountDownLatch(1);
    CountDownLatch releaseRedis = new CountDownLatch(1);
    when(episodes.evict(102L))
        .thenAnswer(inv -> {
          redisEntered.countDown();
          releaseRedis.await(10, TimeUnit.SECONDS);
          return true;
        });
    when(weekdays.evict(Weekday.TUE)).thenReturn(true);
    when(images.evict(7101L)).thenReturn(true);
    evictor =
        new ContentCacheEvictor(
            episodes,
            weekdays,
            images,
            new SimpleMeterRegistry(),
            Duration.ofSeconds(30),
            Duration.ofSeconds(1),
            Duration.ofSeconds(60));

    TransactionSynchronizationManager.initSynchronization();
    evictor.evictAfterCommit(102L, Weekday.TUE, 7101L);
    List<TransactionSynchronization> syncs =
        TransactionSynchronizationManager.getSynchronizations();
    try {
      // Redis 삭제가 래치에 걸려 있는 동안에도 afterCommit이 끝나야 한다 (막히면 이 줄에서 테스트가 멈춘다)
      syncs.forEach(TransactionSynchronization::afterCommit);

      // Redis 삭제는 별도 스레드에서 시작된다
      assertThat(redisEntered.await(5, TimeUnit.SECONDS)).isTrue();
    } finally {
      releaseRedis.countDown();
    }
    // 풀어 주면 나머지 키의 삭제도 이어진다
    org.awaitility.Awaitility.await()
        .atMost(Duration.ofSeconds(5))
        .untilAsserted(() -> {
          verify(weekdays).evict(Weekday.TUE);
          verify(images).evict(7101L);
        });
  }

  @Test
  @DisplayName("[#19-AC4] 같은 키를 불러오는 중이어도 커밋 직후 콜백은 앞단 삭제를 기다리지 않고, 불러오기가 끝나면 그 키가 지워진다")
  void afterCommitDoesNotWaitForInFlightLocalLoad() throws Exception {
    RedisCacheClient client = mock(RedisCacheClient.class);
    CountDownLatch loaderEntered = new CountDownLatch(1);
    CountDownLatch releaseLoader = new CountDownLatch(1);
    AtomicInteger loads = new AtomicInteger();
    when(client.get(any(), any(), any(), any(), any(), any()))
        .thenAnswer(inv -> {
          if (loads.incrementAndGet() == 1) {
            loaderEntered.countDown();
            releaseLoader.await(10, TimeUnit.SECONDS);
          }
          return new CachedWeekdayWebtoons(List.of());
        });
    when(client.evict(any(), any())).thenReturn(true);
    // 실제 Caffeine을 쓰는 앞단 캐시
    WeekdayWebtoonsCache weekdays =
        new WeekdayWebtoonsCache(
            client,
            new TwoLevelCacheFactory(client, new SimpleMeterRegistry(), true),
            mock(ContentCacheLoader.class));
    WebtoonEpisodesCache episodes = mock(WebtoonEpisodesCache.class);
    EpisodeImagesCache images = mock(EpisodeImagesCache.class);
    evictor =
        new ContentCacheEvictor(
            episodes,
            weekdays,
            images,
            new SimpleMeterRegistry(),
            Duration.ofSeconds(30),
            Duration.ofSeconds(1),
            Duration.ofSeconds(60));

    Thread reader = new Thread(() -> weekdays.get(Weekday.TUE));
    reader.setDaemon(true);
    reader.start();
    try {
      assertThat(loaderEntered.await(5, TimeUnit.SECONDS)).isTrue();

      TransactionSynchronizationManager.initSynchronization();
      evictor.evictAfterCommit(102L, Weekday.TUE, null);
      List<TransactionSynchronization> syncs =
          TransactionSynchronizationManager.getSynchronizations();
      // 불러오기가 붙잡혀 있는 동안에도 afterCommit이 곧바로 끝나야 한다
      org.junit.jupiter.api.Assertions.assertTimeoutPreemptively(
          Duration.ofSeconds(2), () -> syncs.forEach(TransactionSynchronization::afterCommit));
    } finally {
      releaseLoader.countDown();
    }
    reader.join(5000);
    // 불러오기가 끝난 뒤 그 키의 앞단 값이 지워져 있어야 한다 (다시 읽으면 새로 불러온다)
    org.awaitility.Awaitility.await()
        .atMost(Duration.ofSeconds(5))
        .untilAsserted(() -> {
          weekdays.get(Weekday.TUE);
          assertThat(loads.get()).isGreaterThanOrEqualTo(2);
        });
  }
}
