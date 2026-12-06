package com.kwiyoon.nwebtoon.stat.service;

import com.kwiyoon.nwebtoon.stat.port.WebtoonIdSource;
import jakarta.annotation.PreDestroy;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * 조회수 행을 하루 전에 0으로 미리 만든다. 소비자가 있는 행만 고치게 해서, 새 행을 넣을 때 생기는 구간 잠금(갭 락)으로 소비자끼리 데드락이 나는 것을 막는다.
 *
 * <p>매일 새벽 4시(한가한 시간)에 다음 날 행을 만든다. 자정에 그날 행을 만들면 그 순간 소비자의 쓰기와 부딪힌다. 앱이 켜질 때 오늘·내일 행도 만들어 스케줄을 놓친
 * 경우를 메운다.
 */
@Slf4j
@Component
public class DailyViewRowPreparer {

  private final ViewCountService viewCountService;
  private final WebtoonIdSource webtoonIdSource;
  private final Clock clock;
  private final LocalTime runAt;
  private ScheduledExecutorService executor;

  public DailyViewRowPreparer(
      ViewCountService viewCountService,
      WebtoonIdSource webtoonIdSource,
      Clock clock,
      @Value("${nwebtoon.view-count.prepare-rows-at:04:00}") LocalTime runAt) {
    this.viewCountService = viewCountService;
    this.webtoonIdSource = webtoonIdSource;
    this.clock = clock;
    this.runAt = runAt;
  }

  @EventListener(ApplicationReadyEvent.class)
  void onReady() {
    LocalDate today = LocalDate.now(clock);
    prepare(today);
    prepare(today.plusDays(1));
    executor =
        Executors.newSingleThreadScheduledExecutor(r -> {
          Thread t = new Thread(r, "view-row-preparer");
          t.setDaemon(true);
          return t;
        });
    LocalDateTime now = LocalDateTime.now(clock);
    LocalDateTime next = now.toLocalDate().atTime(runAt);
    if (!next.isAfter(now)) {
      next = next.plusDays(1);
    }
    executor.scheduleAtFixedRate(
        () -> prepare(LocalDate.now(clock).plusDays(1)),
        Duration.between(now, next).toMillis(),
        TimeUnit.DAYS.toMillis(1),
        TimeUnit.MILLISECONDS);
  }

  /** 그날 모든 작품의 행을 0으로 만든다. 실패해도 소비자가 행이 없을 때 넣으므로 조회수는 빠지지 않는다. */
  public void prepare(LocalDate date) {
    try {
      viewCountService.prepareRows(date, webtoonIdSource.allWebtoonIds());
    } catch (RuntimeException e) {
      log.error("{} 조회수 행을 미리 만들지 못함", date, e);
    }
  }

  @PreDestroy
  void stop() {
    if (executor != null) {
      executor.shutdownNow();
    }
  }
}
