package com.kwiyoon.nwebtoon.common.cache;

import static org.assertj.core.api.Assertions.assertThat;

import com.github.benmanes.caffeine.cache.Ticker;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiFunction;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 앱 메모리 앞단만 따로 확인한다. Redis·DB 없이 세어 보는 불러오기 함수와 손으로 돌리는 시계를 쓴다. */
class TwoLevelCacheTest {

  private static final Duration REFRESH = Duration.ofSeconds(3);
  private static final Duration EXPIRE = Duration.ofSeconds(5);

  /** 넘겨받은 작업을 바로 돌리지 않고 쌓아 두었다가 테스트가 원할 때 돌린다. */
  private static class QueueExecutor implements Executor {
    private final List<Runnable> queue = new ArrayList<>();

    @Override
    public synchronized void execute(Runnable command) {
      queue.add(command);
    }

    synchronized void runAll() {
      while (!queue.isEmpty()) {
        queue.remove(0).run();
      }
    }
  }

  private static class FakeTicker implements Ticker {
    private final AtomicLong nanos = new AtomicLong();

    @Override
    public long read() {
      return nanos.get();
    }

    void advance(Duration duration) {
      nanos.addAndGet(duration.toNanos());
    }
  }

  @Test
  @DisplayName("[#19-AC6] 같은 키를 동시에 처음 찾아도 불러오기 함수는 서버 안에서 한 번만 실행된다")
  void concurrentFirstLookupsLoadOnce() throws Exception {
    AtomicInteger loads = new AtomicInteger();
    BiFunction<Long, LoadPath, String> slowLoader =
        (key, path) -> {
          loads.incrementAndGet();
          try {
            Thread.sleep(300);
          } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
          }
          return "value-" + key;
        };
    TwoLevelCache<Long, String> cache =
        new TwoLevelCache<>(
            true, slowLoader, 100, REFRESH, EXPIRE, Runnable::run, Ticker.systemTicker());

    int threads = 20;
    ExecutorService pool = Executors.newFixedThreadPool(threads);
    CountDownLatch ready = new CountDownLatch(threads);
    CountDownLatch go = new CountDownLatch(1);
    try {
      List<Future<String>> results = new ArrayList<>();
      for (int i = 0; i < threads; i++) {
        results.add(
            pool.submit(() -> {
              ready.countDown();
              go.await();
              return cache.get(1L);
            }));
      }
      assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
      go.countDown();
      for (Future<String> result : results) {
        assertThat(result.get(10, TimeUnit.SECONDS)).isEqualTo("value-1");
      }
    } finally {
      pool.shutdownNow();
    }
    assertThat(loads.get()).isEqualTo(1);
  }

  @Test
  @DisplayName("[#19-AC6] 갱신 시각이 지나면 옛 값을 바로 주고, 뒤에서 불러온 새 값이 다음 요청부터 나온다")
  void refreshAheadServesOldValueThenNewValue() {
    AtomicInteger loads = new AtomicInteger();
    QueueExecutor executor = new QueueExecutor();
    FakeTicker ticker = new FakeTicker();
    TwoLevelCache<Long, String> cache =
        new TwoLevelCache<>(
            true,
            (key, path) -> "v" + loads.incrementAndGet(),
            100,
            REFRESH,
            EXPIRE,
            executor,
            ticker);

    assertThat(cache.get(1L)).isEqualTo("v1");
    executor.runAll();

    // 갱신 시각 전에는 그대로 앞단에서 답한다
    ticker.advance(Duration.ofSeconds(2));
    assertThat(cache.get(1L)).isEqualTo("v1");
    executor.runAll();
    assertThat(loads.get()).isEqualTo(1);

    // 갱신 시각이 지났다: 옛 값을 바로 주고, 새로 불러오기는 아직 일어나지 않았다
    ticker.advance(Duration.ofSeconds(2));
    assertThat(cache.get(1L)).isEqualTo("v1");
    assertThat(loads.get()).isEqualTo(1);

    // 뒤에서 불러오기가 끝나면 새 값이 나온다
    executor.runAll();
    assertThat(loads.get()).isEqualTo(2);
    assertThat(cache.get(1L)).isEqualTo("v2");
  }

  @Test
  @DisplayName("[#19-AC6] 만료 시각이 지나면 갱신이 끝나지 않았어도 옛 값을 주지 않고 새로 불러온다")
  void expiredValueIsNeverServed() {
    AtomicInteger loads = new AtomicInteger();
    QueueExecutor executor = new QueueExecutor();
    FakeTicker ticker = new FakeTicker();
    TwoLevelCache<Long, String> cache =
        new TwoLevelCache<>(
            true,
            (key, path) -> "v" + loads.incrementAndGet(),
            100,
            REFRESH,
            EXPIRE,
            executor,
            ticker);

    assertThat(cache.get(1L)).isEqualTo("v1");
    // 갱신 작업이 돌지 못한 채 만료 시각을 넘긴다
    ticker.advance(EXPIRE.plusSeconds(1));
    assertThat(cache.get(1L)).isEqualTo("v2");
  }

  @Test
  @DisplayName("[#19-AC6] 갱신이 끝나기 전에 만료 시각이 지나도 요청은 새로 불러오지 않고 그 갱신을 같이 기다린다")
  void requestAfterExpiryJoinsInFlightRefresh() throws Exception {
    AtomicInteger loads = new AtomicInteger();
    CountDownLatch refreshStarted = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    FakeTicker ticker = new FakeTicker();
    BiFunction<Long, LoadPath, String> loader =
        (key, path) -> {
          int n = loads.incrementAndGet();
          if (n == 2) {
            // 두 번째(갱신) 불러오기는 풀어 줄 때까지 끝나지 않는다
            refreshStarted.countDown();
            try {
              release.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
              Thread.currentThread().interrupt();
            }
          }
          return "v" + n;
        };
    ExecutorService refreshPool = Executors.newFixedThreadPool(2);
    ExecutorService requestPool = Executors.newFixedThreadPool(5);
    try {
      TwoLevelCache<Long, String> cache =
          new TwoLevelCache<>(true, loader, 100, REFRESH, EXPIRE, refreshPool, ticker);

      assertThat(cache.get(1L)).isEqualTo("v1");

      // 갱신 시각이 지났다: 옛 값을 주고, 갱신이 뒤에서 시작해 멈춰 있다
      ticker.advance(Duration.ofSeconds(4));
      assertThat(cache.get(1L)).isEqualTo("v1");
      assertThat(refreshStarted.await(5, TimeUnit.SECONDS)).isTrue();

      // 갱신이 진행 중인 채로 만료 시각까지 지났다
      ticker.advance(Duration.ofSeconds(2));
      List<Future<String>> results = new ArrayList<>();
      for (int i = 0; i < 5; i++) {
        results.add(requestPool.submit(() -> cache.get(1L)));
      }
      Thread.sleep(300);
      release.countDown();

      for (Future<String> result : results) {
        assertThat(result.get(10, TimeUnit.SECONDS)).isEqualTo("v2");
      }
    } finally {
      release.countDown();
      refreshPool.shutdownNow();
      requestPool.shutdownNow();
    }
    // 처음 한 번 + 갱신과 요청이 같이 쓴 한 번
    assertThat(loads.get()).isEqualTo(2);
  }

  @Test
  @DisplayName("[#19-AC6] 이 서버의 앞단을 지우면 다음 요청이 다시 불러온다")
  void invalidateMakesNextLookupReload() {
    AtomicInteger loads = new AtomicInteger();
    TwoLevelCache<Long, String> cache =
        new TwoLevelCache<>(
            true,
            (key, path) -> "v" + loads.incrementAndGet(),
            100,
            REFRESH,
            EXPIRE,
            Runnable::run,
            Ticker.systemTicker());

    assertThat(cache.get(1L)).isEqualTo("v1");
    assertThat(cache.get(1L)).isEqualTo("v1");
    cache.invalidate(1L);
    assertThat(cache.get(1L)).isEqualTo("v2");
  }

  @Test
  @DisplayName("[#19-AC6] 캐시를 끄면 앞단을 거치지 않고 매번 불러온다")
  void disabledBypassesLocalLayer() {
    AtomicInteger loads = new AtomicInteger();
    TwoLevelCache<Long, String> cache =
        new TwoLevelCache<>(
            false,
            (key, path) -> "v" + loads.incrementAndGet(),
            100,
            REFRESH,
            EXPIRE,
            Runnable::run,
            Ticker.systemTicker());

    assertThat(cache.get(1L)).isEqualTo("v1");
    assertThat(cache.get(1L)).isEqualTo("v2");
  }

  @Test
  @DisplayName(
      "[#19-AC7] 미리 채우기가 시작한 불러오기가 Redis 오류로 실패해도, 거기 붙은 독자 요청은 요청 경로로 한 번만 다시 불러와 답하고 미리 채우기는 멈춘다")
  void readerJoiningFailedWarmupFallsBackToRequestPath() throws Exception {
    AtomicInteger requestLoads = new AtomicInteger();
    CountDownLatch warmupEntered = new CountDownLatch(1);
    CountDownLatch releaseWarmup = new CountDownLatch(1);
    BiFunction<Long, LoadPath, String> loader =
        (key, path) -> {
          if (path.warmup()) {
            warmupEntered.countDown();
            await(releaseWarmup);
            throw new CacheUnavailableException("Redis 호출 실패", new RuntimeException("down"));
          }
          requestLoads.incrementAndGet();
          // 독자들이 모두 같은 불러오기에 붙을 수 있게 잠깐 머문다
          sleep(200);
          return "db-" + key;
        };
    TwoLevelCache<Long, String> cache =
        new TwoLevelCache<>(
            true, loader, 100, REFRESH, EXPIRE, Runnable::run, Ticker.systemTicker());

    int readers = 5;
    ExecutorService pool = Executors.newFixedThreadPool(readers + 1);
    try {
      Future<Throwable> warmup =
          pool.submit(() -> {
            try {
              cache.warm(1L, false);
              return null;
            } catch (Throwable t) {
              return t;
            }
          });
      assertThat(warmupEntered.await(5, TimeUnit.SECONDS)).isTrue();

      // 독자들이 기다리는 상태가 될 때까지 기다린 뒤 실패시킨다. 앞단이 같은 키의 독자를 하나로 묶으므로 하나는 미리 채우기의 불러오기에 붙어 대기(WAITING)하고
      // 나머지는 그 뒤에서 막힌다(BLOCKED)
      Thread[] readerThreads = new Thread[readers];
      List<Future<String>> results = new ArrayList<>();
      for (int i = 0; i < readers; i++) {
        java.util.concurrent.FutureTask<String> task =
            new java.util.concurrent.FutureTask<>(() -> cache.get(1L));
        readerThreads[i] = new Thread(task);
        readerThreads[i].start();
        results.add(task);
      }
      for (Thread t : readerThreads) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!waiting(t) && System.nanoTime() < deadline) {
          Thread.sleep(5);
        }
        assertThat(waiting(t)).isTrue();
      }
      releaseWarmup.countDown();

      for (Future<String> r : results) {
        assertThat(r.get(5, TimeUnit.SECONDS)).isEqualTo("db-1");
      }
      assertThat(warmup.get(5, TimeUnit.SECONDS)).isInstanceOf(CacheUnavailableException.class);
      assertThat(requestLoads.get()).isEqualTo(1);
    } finally {
      pool.shutdownNow();
    }
  }

  private static boolean waiting(Thread t) {
    return t.getState() == Thread.State.WAITING || t.getState() == Thread.State.BLOCKED;
  }

  private static void await(CountDownLatch latch) {
    try {
      latch.await(5, TimeUnit.SECONDS);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }

  private static void sleep(long millis) {
    try {
      Thread.sleep(millis);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }
}
