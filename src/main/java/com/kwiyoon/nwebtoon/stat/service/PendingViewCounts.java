package com.kwiyoon.nwebtoon.stat.service;

import com.kwiyoon.nwebtoon.stat.dto.DailyViewKey;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 메시징으로 보내지 못한 조회를 앱 메모리에 (날짜, 작품)별 숫자로 더해 두었다가 주기마다 DB에 바로 반영한다.
 *
 * <p>사건을 쌓지 않고 숫자만 더하므로 칸은 작품 수만큼만 생긴다 (Redis가 오래 죽어 있어도 커지지 않는다). 저절로 지워지는 캐시(Caffeine)는 쓰지 않는다. 이
 * 숫자가 원본이라 지워지면 조회수가 사라진다. 앱이 죽으면 마지막 주기 몫은 잃는다.
 */
@Slf4j
@Component
public class PendingViewCounts {

  private final ConcurrentHashMap<DailyViewKey, Long> counts = new ConcurrentHashMap<>();
  private final ViewCountService viewCountService;
  private final Duration flushInterval;
  private final Counter flushed;
  private ScheduledExecutorService executor;

  public PendingViewCounts(
      ViewCountService viewCountService,
      MeterRegistry registry,
      @Value("${nwebtoon.view-count.fallback.flush-interval:1s}") Duration flushInterval) {
    this.viewCountService = viewCountService;
    this.flushInterval = flushInterval;
    this.flushed = Counter.builder("view.count.fallback.flushed").register(registry);
    Gauge.builder("view.count.fallback.pending", counts, Map::size).register(registry);
  }

  public void add(LocalDate date, long webtoonId) {
    // merge는 키마다 원자적이라 주기 반영의 remove와 겹쳐도 빠지는 수가 없다
    counts.merge(new DailyViewKey(date, webtoonId), 1L, Long::sum);
  }

  @PostConstruct
  void start() {
    executor =
        Executors.newSingleThreadScheduledExecutor(r -> {
          Thread t = new Thread(r, "view-count-fallback");
          t.setDaemon(true);
          return t;
        });
    long ms = flushInterval.toMillis();
    executor.scheduleWithFixedDelay(this::flush, ms, ms, TimeUnit.MILLISECONDS);
  }

  void flush() {
    if (counts.isEmpty()) {
      return;
    }
    Map<DailyViewKey, Long> batch = new HashMap<>();
    for (DailyViewKey key : counts.keySet()) {
      Long n = counts.remove(key);
      if (n != null) {
        batch.put(key, n);
      }
    }
    try {
      viewCountService.addAll(batch);
      flushed.increment(batch.values().stream().mapToLong(Long::longValue).sum());
    } catch (RuntimeException e) {
      // DB도 실패하면 다음 주기에 다시 시도하도록 되돌려 놓는다
      batch.forEach((key, n) -> counts.merge(key, n, Long::sum));
      log.warn("앱 메모리에 모은 조회수를 DB에 반영하지 못함 ({}칸): {}", batch.size(), e.toString());
    }
  }

  @PreDestroy
  void stop() throws InterruptedException {
    // 진행 중인 반영이 끝나길(실패하면 되돌려 놓길) 기다린 뒤 마지막으로 반영한다. 기다리지 않으면 이미 꺼내 간 묶음이 마지막 반영에서 빠진다
    executor.shutdown();
    if (!executor.awaitTermination(5, TimeUnit.SECONDS)) {
      executor.shutdownNow();
    }
    flush();
    if (!counts.isEmpty()) {
      log.error(
          "종료하며 DB에 반영하지 못한 조회수 {}칸, 합계 {}건을 잃음",
          counts.size(),
          counts.values().stream().mapToLong(Long::longValue).sum());
    }
  }
}
