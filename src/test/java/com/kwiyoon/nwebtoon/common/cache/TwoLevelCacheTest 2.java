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
import java.util.function.Function;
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
    Function<Long, String> slowLoader =
        key -> {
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
            pool.submit(
                () -> {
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
            true, key -> "v" + loads.incrementAndGet(), 100, REFRESH, EXPIRE, executor, ticker);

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
            true, key -> "v" + loads.incrementAndGet(), 100, REFRESH, EXPIRE, executor, ticker);

    assertThat(cache.get(1L)).isEqualTo("v1");
    // 갱신 작업이 돌지 못한 채 만료 시각을 넘긴다
    ticker.advance(EXPIRE.plusSeconds(1));
    assertThat(cache.get(1L)).isEqualTo("v2");
  }

  @Test
  @DisplayName("[#19-AC6] 이 서버의 앞단을 지우면 다음 요청이 다시 불러온다")
  void invalidateMakesNextLookupReload() {
    AtomicInteger loads = new AtomicInteger();
    TwoLevelCache<Long, String> cache =
        new TwoLevelCache<>(
            true,
            key -> "v" + loads.incrementAndGet(),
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
            key -> "v" + loads.incrementAndGet(),
            100,
            REFRESH,
            EXPIRE,
            Runnable::run,
            Ticker.systemTicker());

    assertThat(cache.get(1L)).isEqualTo("v1");
    assertThat(cache.get(1L)).isEqualTo("v2");
  }
}
