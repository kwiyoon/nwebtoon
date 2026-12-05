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
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

/**
 * 회차 보기 사건을 Redis Streams에 붙이는 어댑터. 요청 스레드는 보낼 일을 대기열에 넣고 바로 돌아가고, 전용 스레드 하나가 Redis에 보낸다.
 *
 * <p>다음 경우에는 Redis에 붙이지 않고 앱 메모리에 (날짜, 작품)별로 더해 두었다가 DB에 바로 반영한다. 캐시와 달리 조회수는 이 사건이 원본이라 버리면 사라진다.
 *
 * <ul>
 *   <li>Redis가 죽었거나 명령이 실패함
 *   <li>보내기 대기열이 참 (Redis가 느림)
 *   <li>대기열에서 너무 오래 기다림 (Redis가 끊기지 않고 느리기만 할 때, 뒤 사건이 앞 사건의 시간 초과를 줄줄이 기다리지 않게)
 *   <li>스트림이 상한에 닿음 (DB가 밀려 처리 안 된 사건이 쌓임. 오래된 사건을 잘라 내면 처리 전 조회가 사라지므로 새 사건을 붙이지 않음)
 * </ul>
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

  /** 스트림 길이를 확인하고 상한 아래일 때만 붙인다. 확인과 붙이기를 한 번에 해 여러 서버가 동시에 넘기지 않는다. 붙였으면 1, 꽉 찼으면 0 */
  private static final DefaultRedisScript<Long> ADD_IF_ROOM =
      new DefaultRedisScript<>(
          """
          if redis.call('XLEN', KEYS[1]) >= tonumber(ARGV[1]) then return 0 end
          redis.call('XADD', KEYS[1], '*', unpack(ARGV, 2))
          return 1
          """,
          Long.class);

  private final StringRedisTemplate redis;
  private final PendingViewCounts fallback;
  private final String streamKey;
  private final long maxLength;
  private final Duration maxQueueWait;
  private final Clock clock;
  private final ThreadPoolExecutor sender;
  private final Counter sent;
  private final Counter fellBack;
  private final Counter queueFull;
  private final Counter queueWaited;
  private final Counter streamFull;
  private final WarnThrottle warnThrottle = new WarnThrottle(TimeUnit.SECONDS.toNanos(10));

  public RedisStreamEpisodeViewedPublisher(
      StringRedisTemplate redis,
      PendingViewCounts fallback,
      MeterRegistry registry,
      @Value("${nwebtoon.view-count.stream.key:episode-viewed}") String streamKey,
      @Value("${nwebtoon.view-count.stream.max-length:500000}") long maxLength,
      @Value("${nwebtoon.view-count.stream.send-queue-size:1000}") int sendQueueSize,
      @Value("${nwebtoon.view-count.stream.max-queue-wait:1s}") Duration maxQueueWait,
      Clock clock) {
    this.redis = redis;
    this.fallback = fallback;
    this.streamKey = streamKey;
    // DB가 멈춰 처리 못 한 사건이 쌓여도 Redis 메모리를 다 쓰지 않게 길이에 상한을 둔다
    this.maxLength = maxLength;
    this.maxQueueWait = maxQueueWait;
    this.clock = clock;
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
    this.queueFull =
        Counter.builder("view.event.publish").tag("result", "queue_full").register(registry);
    this.queueWaited =
        Counter.builder("view.event.publish").tag("result", "queue_wait").register(registry);
    this.streamFull =
        Counter.builder("view.event.publish").tag("result", "stream_full").register(registry);
    Gauge.builder("view.event.send.queue", sender, e -> e.getQueue().size()).register(registry);
  }

  @Override
  public void publish(EpisodeViewed event) {
    try {
      sender.execute(() -> send(event));
    } catch (RejectedExecutionException e) {
      // 대기열이 찼다 = Redis가 느려 보내기가 밀렸다. 요청을 기다리게 하지 않고 앱 메모리로 돌린다
      toFallback(event, e, queueFull);
    }
  }

  private void send(EpisodeViewed event) {
    if (Duration.between(event.occurredAt(), clock.instant()).compareTo(maxQueueWait) > 0) {
      // 대기열에서 오래 기다렸다 = 앞 사건들이 Redis 시간 초과를 겪는 중. 이 사건까지 Redis를 기다리지 않는다
      toFallback(event, null, queueWaited);
      return;
    }
    try {
      Long added = redis.execute(ADD_IF_ROOM, List.of(streamKey), (Object[]) addArgs(event));
      if (added != null && added == 1) {
        sent.increment();
      } else {
        toFallback(event, null, streamFull);
      }
    } catch (RuntimeException e) {
      toFallback(event, e, fellBack);
    }
  }

  private void toFallback(EpisodeViewed event, Exception cause, Counter reason) {
    fallback.add(LocalDate.ofInstant(event.occurredAt(), TimeConfig.ZONE), event.webtoonId());
    reason.increment();
    if (warnThrottle.tryAcquire()) {
      log.warn(
          "조회 사건을 Redis에 붙이지 않고 앱 메모리에 모음: {}",
          cause != null ? cause.toString() : reason.getId().getTag("result"));
    }
  }

  private String[] addArgs(EpisodeViewed event) {
    List<String> args = new ArrayList<>();
    args.add(Long.toString(maxLength));
    toFields(event)
        .forEach((k, v) -> {
          args.add(k);
          args.add(v);
        });
    return args.toArray(String[]::new);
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
