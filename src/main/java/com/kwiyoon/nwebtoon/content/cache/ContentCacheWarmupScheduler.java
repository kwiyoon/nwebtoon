package com.kwiyoon.nwebtoon.content.cache;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * 10초마다 공개가 임박한 회차의 캐시를 채운다. nwebtoon.cache.warmup.enabled=false로 끌 수 있다.
 *
 * <p>알림 스케줄러와 스레드를 나누려고 전용 스레드 하나를 직접 띄운다. 미리 채우기가 느려져도 10초 알림 작업이 밀리지 않는다. 앞 실행이 끝난 뒤 간격을 두고 다시 돌아
 * 실행이 겹치지 않는다.
 */
@Slf4j
@Component
@ConditionalOnProperty(
    name = "nwebtoon.cache.warmup.enabled",
    havingValue = "true",
    matchIfMissing = true)
public class ContentCacheWarmupScheduler {

  private final ContentCacheWarmer warmer;
  private final Duration interval;
  private ScheduledExecutorService executor;

  public ContentCacheWarmupScheduler(
      ContentCacheWarmer warmer,
      @Value("${nwebtoon.cache.warmup.interval:10s}") Duration interval) {
    this.warmer = warmer;
    this.interval = interval;
  }

  @PostConstruct
  void start() {
    executor =
        Executors.newSingleThreadScheduledExecutor(runnable -> {
          Thread thread = new Thread(runnable, "cache-warmup");
          thread.setDaemon(true);
          return thread;
        });
    executor.scheduleWithFixedDelay(this::run, 0, interval.toMillis(), TimeUnit.MILLISECONDS);
  }

  @PreDestroy
  void stop() {
    if (executor != null) {
      executor.shutdownNow();
    }
  }

  void run() {
    try {
      warmer.warmUp();
    } catch (RuntimeException e) {
      // 예외가 밖으로 나가면 이후 실행이 멈추므로 여기서 받고 다음 주기에 다시 시도한다
      log.error("캐시 미리 채우기 실패", e);
    }
  }
}
