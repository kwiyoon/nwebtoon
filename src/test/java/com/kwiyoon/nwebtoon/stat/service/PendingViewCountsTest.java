package com.kwiyoon.nwebtoon.stat.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

import com.kwiyoon.nwebtoon.stat.dto.DailyViewKey;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.time.LocalDate;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.QueryTimeoutException;

/** 앱 메모리에 모은 조회수를 서버 종료 때 잃지 않는지. DB는 가짜로 둔다. */
class PendingViewCountsTest {

  static final LocalDate DAY = LocalDate.of(2027, 2, 1);

  @Test
  @DisplayName("[#21-AC2] 종료 중 진행하던 반영이 실패하면 되돌려 놓은 몫까지 마지막 반영에 넣는다")
  void finalFlushWaitsForInFlightFlush() throws Exception {
    ViewCountService service = mock(ViewCountService.class);
    CountDownLatch inFlight = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    AtomicInteger calls = new AtomicInteger();
    Map<DailyViewKey, Long> saved = new ConcurrentHashMap<>();
    doAnswer(
            inv -> {
              if (calls.incrementAndGet() == 1) {
                // 첫 주기 반영: 종료가 시작될 때까지 붙잡혀 있다가 DB 시간 초과로 실패
                inFlight.countDown();
                release.await(5, TimeUnit.SECONDS);
                throw new QueryTimeoutException("DB 시간 초과");
              }
              saved.putAll(inv.getArgument(0));
              return null;
            })
        .when(service)
        .addAll(anyMap());

    PendingViewCounts pending =
        new PendingViewCounts(service, new SimpleMeterRegistry(), Duration.ofMillis(10));
    pending.add(DAY, 101L);
    pending.add(DAY, 101L);
    pending.start();
    assertThat(inFlight.await(2, TimeUnit.SECONDS)).isTrue();

    Thread stopper =
        new Thread(() -> {
          try {
            pending.stop();
          } catch (Exception e) {
            throw new IllegalStateException(e);
          }
        });
    stopper.start();
    // 종료가 진행 중인 반영을 기다리는 동안 그 반영이 실패한다
    Thread.sleep(200);
    release.countDown();
    stopper.join(10_000);

    assertThat(saved).containsEntry(new DailyViewKey(DAY, 101L), 2L);
  }
}
