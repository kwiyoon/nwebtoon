package com.kwiyoon.nwebtoon.common.cache;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.github.benmanes.caffeine.cache.Ticker;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import tools.jackson.databind.json.JsonMapper;

/**
 * 미리 채우기가 시작한 불러오기에 독자 요청이 붙었을 때, Redis 조회나 저장이 실패해도 독자는 DB 값으로 답하고 미리 채우기만 멈추는지 본다. 실제 Redis
 * 클라이언트와 앞단을 이어 붙이고 Redis 호출만 가짜로 바꾼다.
 */
class WarmupSharedLoadFallbackTest {

  private static final String CACHE = "test-cache";

  @Test
  @DisplayName("[#19-AC7] 미리 채우기의 Redis 조회가 실패해도 거기 붙은 독자 요청은 DB 값으로 답하고, 미리 채우기는 멈춘다")
  void readerFallsBackWhenWarmupGetFails() throws Exception {
    run(true);
  }

  @Test
  @DisplayName("[#19-AC7] 미리 채우기의 Redis 저장이 실패해도 거기 붙은 독자 요청은 DB 값으로 답하고, 미리 채우기는 멈춘다")
  void readerFallsBackWhenWarmupSetFails() throws Exception {
    run(false);
  }

  @SuppressWarnings("unchecked")
  private void run(boolean failGet) throws Exception {
    CountDownLatch warmupEntered = new CountDownLatch(1);
    CountDownLatch releaseWarmup = new CountDownLatch(1);
    AtomicInteger dbLoads = new AtomicInteger();
    // 가장 먼저 들어온 호출(미리 채우기)만 붙잡았다가 실패시킨다
    AtomicInteger firstCall = new AtomicInteger();

    ValueOperations<String, String> ops = mock(ValueOperations.class);
    StringRedisTemplate redis = mock(StringRedisTemplate.class);
    when(redis.opsForValue()).thenReturn(ops);
    if (failGet) {
      when(ops.get(anyString()))
          .thenAnswer(inv -> {
            if (firstCall.getAndIncrement() == 0) {
              warmupEntered.countDown();
              releaseWarmup.await(5, TimeUnit.SECONDS);
              throw new IllegalStateException("redis get down");
            }
            return null;
          });
    } else {
      when(ops.get(anyString())).thenReturn(null);
      org.mockito.Mockito.doAnswer(
              inv -> {
                if (firstCall.getAndIncrement() == 0) {
                  throw new IllegalStateException("redis set down");
                }
                return null;
              })
          .when(ops)
          .set(anyString(), anyString(), any(Duration.class));
    }
    RedisCacheClient client =
        new RedisCacheClient(
            redis, JsonMapper.builder().build(), new SimpleMeterRegistry(), true, false);

    TwoLevelCache<Long, String> cache =
        new TwoLevelCache<>(
            true,
            (key, path) ->
                client.get(
                    CACHE,
                    String.valueOf(key),
                    String.class,
                    Duration.ofSeconds(50),
                    path,
                    () -> {
                      dbLoads.incrementAndGet();
                      if (!failGet && path.warmup()) {
                        // 저장이 실패하기 전에 독자가 붙을 수 있게 DB 읽기를 붙잡아 둔다
                        warmupEntered.countDown();
                        try {
                          releaseWarmup.await(5, TimeUnit.SECONDS);
                        } catch (InterruptedException e) {
                          Thread.currentThread().interrupt();
                        }
                      }
                      return "db-" + key;
                    }),
            100,
            Duration.ofSeconds(3),
            Duration.ofSeconds(5),
            Runnable::run,
            Ticker.systemTicker());

    ExecutorService pool = Executors.newFixedThreadPool(2);
    try {
      Future<?> warmup = pool.submit(() -> cache.warm(1L, false));
      assertThat(warmupEntered.await(5, TimeUnit.SECONDS)).isTrue();

      Thread[] holder = new Thread[1];
      java.util.concurrent.FutureTask<String> readerTask =
          new java.util.concurrent.FutureTask<>(() -> cache.get(1L));
      holder[0] = new Thread(readerTask);
      holder[0].start();
      // 독자가 미리 채우기의 불러오기에 붙어 기다리는 상태가 될 때까지 기다린다
      long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
      while (holder[0].getState() != Thread.State.WAITING && System.nanoTime() < deadline) {
        Thread.sleep(5);
      }
      assertThat(holder[0].getState()).isEqualTo(Thread.State.WAITING);
      releaseWarmup.countDown();

      assertThat(readerTask.get(5, TimeUnit.SECONDS)).isEqualTo("db-1");
      assertThatThrownBy(() -> warmup.get(5, TimeUnit.SECONDS))
          .hasCauseInstanceOf(CacheUnavailableException.class);
    } finally {
      pool.shutdownNow();
    }
  }
}
