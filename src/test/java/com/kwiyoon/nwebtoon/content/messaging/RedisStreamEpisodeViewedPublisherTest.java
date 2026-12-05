package com.kwiyoon.nwebtoon.content.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.kwiyoon.nwebtoon.common.time.TimeConfig;
import com.kwiyoon.nwebtoon.content.event.EpisodeViewed;
import com.kwiyoon.nwebtoon.stat.service.PendingViewCounts;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

/** 보내기 어댑터가 Redis를 건너뛰고 앱 메모리로 돌리는 판단. Redis는 가짜로 둔다. */
class RedisStreamEpisodeViewedPublisherTest {

  static final Instant NOW = Instant.parse("2027-02-01T05:00:00Z");

  StringRedisTemplate redis = mock(StringRedisTemplate.class);
  PendingViewCounts fallback = mock(PendingViewCounts.class);
  SimpleMeterRegistry meters = new SimpleMeterRegistry();
  RedisStreamEpisodeViewedPublisher publisher;

  @BeforeEach
  void setUp() {
    publisher =
        new RedisStreamEpisodeViewedPublisher(
            redis,
            fallback,
            meters,
            "episode-viewed",
            500_000,
            1_000,
            Duration.ofSeconds(1),
            Clock.fixed(NOW, TimeConfig.ZONE));
  }

  @AfterEach
  void tearDown() throws InterruptedException {
    publisher.stop();
  }

  @Test
  @DisplayName("[#21-AC2] 대기열에서 1초 넘게 기다린 사건은 Redis를 기다리지 않고 앱 메모리로 돌린다")
  void longQueueWaitGoesToAppMemory() {
    publisher.publish(new EpisodeViewed("e-1", NOW.minusSeconds(2), 101L));

    verify(fallback, timeout(2_000)).add(LocalDate.ofInstant(NOW, TimeConfig.ZONE), 101L);
    verify(redis, never()).execute(any(RedisScript.class), anyList(), any(Object[].class));
    assertThat(meters.counter("view.event.publish", "result", "queue_wait").count()).isEqualTo(1);
  }

  @Test
  @DisplayName("[#21-AC1] 바로 꺼낸 사건은 Redis에 붙이고, 스트림이 꽉 찼다는 답이면 앱 메모리로 돌린다")
  void sendsOrFallsBackWhenFull() {
    when(redis.execute(any(RedisScript.class), anyList(), any(Object[].class)))
        .thenReturn(1L)
        .thenReturn(0L);

    publisher.publish(new EpisodeViewed("e-2", NOW, 101L));
    publisher.publish(new EpisodeViewed("e-3", NOW, 102L));

    verify(fallback, timeout(2_000)).add(any(), eq(102L));
    verify(fallback, never()).add(any(), eq(101L));
    assertThat(meters.counter("view.event.publish", "result", "sent").count()).isEqualTo(1);
    assertThat(meters.counter("view.event.publish", "result", "stream_full").count()).isEqualTo(1);
  }
}
