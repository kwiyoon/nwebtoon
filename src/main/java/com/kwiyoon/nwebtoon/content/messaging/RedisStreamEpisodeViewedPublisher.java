package com.kwiyoon.nwebtoon.content.messaging;

import com.kwiyoon.nwebtoon.common.cache.WarnThrottle;
import com.kwiyoon.nwebtoon.common.time.TimeConfig;
import com.kwiyoon.nwebtoon.content.event.EpisodeViewed;
import com.kwiyoon.nwebtoon.content.event.EpisodeViewedPublisher;
import com.kwiyoon.nwebtoon.stat.service.PendingViewCounts;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PreDestroy;
import java.time.LocalDate;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.connection.RedisStreamCommands.XAddOptions;
import org.springframework.data.redis.connection.stream.StreamRecords;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * 회차 보기 사건을 Redis Streams에 붙이는 어댑터. 요청 스레드는 보낼 일을 대기열에 넣고 바로 돌아가고, 전용 스레드 하나가 Redis에 보낸다.
 *
 * <p>Redis가 죽었거나 느려 보내지 못하면(대기열이 차도) 버리지 않고 앱 메모리에 (날짜, 작품)별로 더해 두었다가 DB에 바로 반영한다. 캐시와 달리 조회수는 이
 * 사건이 원본이라 버리면 사라진다.
 */
@Slf4j
@Component
@ConditionalOnProperty(
    name = "nwebtoon.view-count.stream.enabled",
    havingValue = "true",
    matchIfMissing = true)
public class RedisStreamEpisodeViewedPublisher implements EpisodeViewedPublisher {

  // 받는 쪽(조회수 집계)과 맞춰야 하는 약속은 스트림 이름과 칸 이름뿐이다. 칸은 추가만 하고 이름을 바꾸거나 지우지 않는다
  static final String EVENT_TYPE = "EPISODE_VIEWED";
  static final String FIELD_EVENT_ID = "eventId";
  static final String FIELD_EVENT_TYPE = "eventType";
  static final String FIELD_OCCURRED_AT = "occurredAt";
  static final String FIELD_WEBTOON_ID = "webtoonId";

  private final StringRedisTemplate redis;
  private final PendingViewCounts fallback;
  private final String streamKey;
  private final XAddOptions addOptions;
  private final ThreadPoolExecutor sender;
  private final Counter sent;
  private final Counter fellBack;
  private final WarnThrottle warnThrottle = new WarnThrottle(TimeUnit.SECONDS.toNanos(10));

  public RedisStreamEpisodeViewedPublisher(
      StringRedisTemplate redis,
      PendingViewCounts fallback,
      MeterRegistry registry,
      @Value("${nwebtoon.view-count.stream.key:episode-viewed}") String streamKey,
      @Value("${nwebtoon.view-count.stream.max-length:500000}") long maxLength,
      @Value("${nwebtoon.view-count.stream.send-queue-size:10000}") int sendQueueSize) {
    this.redis = redis;
    this.fallback = fallback;
    this.streamKey = streamKey;
    // DB가 멈춰 처리 못 한 사건이 쌓여도 Redis 메모리를 다 쓰지 않게 길이에 상한을 둔다. 넘치면 오래된 것부터 잘린다 (대략 자르기라 빠르다)
    this.addOptions = XAddOptions.maxlen(maxLength).approximateTrimming(true);
    this.sender =
        new ThreadPoolExecutor(
            1,
            1,
            0,
            TimeUnit.MILLISECONDS,
            new ArrayBlockingQueue<>(sendQueueSize),
            r -> {
              Thread t = new Thread(r, "view-event-sender");
              t.setDaemon(true);
              return t;
            },
            new ThreadPoolExecutor.AbortPolicy());
    this.sent = Counter.builder("view.event.publish").tag("result", "sent").register(registry);
    this.fellBack =
        Counter.builder("view.event.publish").tag("result", "fallback").register(registry);
    Gauge.builder("view.event.send.queue", sender, e -> e.getQueue().size()).register(registry);
  }

  @Override
  public void publish(EpisodeViewed event) {
    try {
      sender.execute(() -> send(event));
    } catch (RejectedExecutionException e) {
      // 대기열이 찼다 = Redis가 느려 보내기가 밀렸다. 요청을 기다리게 하지 않고 앱 메모리로 돌린다
      toFallback(event, e);
    }
  }

  private void send(EpisodeViewed event) {
    try {
      redis
          .opsForStream()
          .add(StreamRecords.newRecord().in(streamKey).ofMap(toFields(event)), addOptions);
      sent.increment();
    } catch (RuntimeException e) {
      toFallback(event, e);
    }
  }

  private void toFallback(EpisodeViewed event, Exception cause) {
    fallback.add(LocalDate.ofInstant(event.occurredAt(), TimeConfig.ZONE), event.webtoonId());
    fellBack.increment();
    if (warnThrottle.tryAcquire()) {
      log.warn("조회 사건을 Redis에 보내지 못해 앱 메모리에 모음: {}", cause.toString());
    }
  }

  /** 스트림에 붙일 칸. 받는 쪽은 자기 DTO로 이 칸을 읽는다 */
  static Map<String, String> toFields(EpisodeViewed event) {
    return Map.of(
        FIELD_EVENT_ID, event.eventId(),
        FIELD_EVENT_TYPE, EVENT_TYPE,
        FIELD_OCCURRED_AT, Long.toString(event.occurredAt().toEpochMilli()),
        FIELD_WEBTOON_ID, Long.toString(event.webtoonId()));
  }

  @PreDestroy
  void stop() throws InterruptedException {
    // 대기열에 남은 것을 보낼 시간을 잠깐 준다. 못 보낸 것은 Redis 재시작과 같은 유실로 본다 (5초치 허용)
    sender.shutdown();
    sender.awaitTermination(2, TimeUnit.SECONDS);
  }
}
