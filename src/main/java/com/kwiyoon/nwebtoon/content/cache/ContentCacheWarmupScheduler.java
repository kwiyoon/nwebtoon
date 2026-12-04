package com.kwiyoon.nwebtoon.content.cache;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/** 30초마다 공개가 임박한 회차의 캐시를 채운다. nwebtoon.cache.warmup.enabled=false로 끌 수 있다. */
@Slf4j
@Configuration
@EnableScheduling
@RequiredArgsConstructor
@ConditionalOnProperty(
    name = "nwebtoon.cache.warmup.enabled",
    havingValue = "true",
    matchIfMissing = true)
public class ContentCacheWarmupScheduler {

  private final ContentCacheWarmer warmer;

  // 이미 있는 키는 건드리지 않아 가볍다. 스케줄러 스레드가 하나라 실행이 겹치지 않는다
  @Scheduled(fixedDelay = 30_000)
  public void run() {
    try {
      warmer.warmUp();
    } catch (RuntimeException e) {
      // 다음 주기에 다시 시도한다
      log.error("캐시 미리 채우기 실패", e);
    }
  }
}
