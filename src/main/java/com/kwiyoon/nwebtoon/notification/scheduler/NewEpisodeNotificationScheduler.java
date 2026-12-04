package com.kwiyoon.nwebtoon.notification.scheduler;

import com.kwiyoon.nwebtoon.notification.service.NewEpisodeNotifier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/** 10초마다 공개된 미발송 회차를 확인한다. nwebtoon.notification.scheduler.enabled=false로 끌 수 있다. */
@Slf4j
@Configuration
@EnableScheduling
@RequiredArgsConstructor
@ConditionalOnProperty(
    name = "nwebtoon.notification.scheduler.enabled",
    havingValue = "true",
    matchIfMissing = true)
public class NewEpisodeNotificationScheduler {

  private final NewEpisodeNotifier notifier;

  // 10초마다 시작한다. 스케줄러 스레드가 하나라 실행이 겹치지 않고, 앞 실행이 10초를 넘기면 끝나자마자 다음 실행이 돈다.
  // 발송이 길어도 확인 주기가 밀리지 않게 확인과 발송을 나누는 건 이벤트 기반 발송 단계에서 한다
  @Scheduled(fixedRate = 10_000)
  public void run() {
    try {
      notifier.notifyOpenedEpisodes();
    } catch (RuntimeException e) {
      // 발송 시각을 기록하지 못한 회차는 다음 주기에 다시 처리된다
      log.error("새 회차 알림 처리 실패", e);
    }
  }
}
