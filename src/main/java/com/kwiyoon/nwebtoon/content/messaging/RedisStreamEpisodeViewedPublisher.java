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
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

/**
 * 회차 보기 사건을 Redis Streams에 붙이는 어댑터. 요청 스레드는 사건을 대기열에 넣고 바로 돌아가고, 전용 스레드 하나가 쌓인 사건을 묶어 Redis에 보낸다.
 *
 * <p>다음 경우에는 Redis에 붙이지 않고 앱 메모리에 (날짜, 작품)별로 더해 두었다가 DB에 바로 반영한다. 캐시와 달리 조회수는 이 사건이 원본이라 버리면 사라진다.
 *
 * <ul>
 *   <li>Redis가 죽었거나 명령이 실패함
 *   <li>보내기 대기열이 참 (Redis가 느림)
 *   <li>대기열에서 너무 오래 기다림 (Redis가 끊기지 않고 느리기만 할 때, 뒤 사건이 앞 묶음의 시간 초과를 줄줄이 기다리지 않게)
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

  /**
   * 묶음을 한 번에 붙인다. 스트림 길이를 확인하고 상한까지만 붙여, 붙인 개수를 돌려준다 (나머지는 앱 메모리로). 확인과 붙이기를 한 번에 해 여러 서버가 동시에 상한을
   * 넘지 않는다. ARGV[1]은 상한, 그 뒤로 사건마다 칸 이름·값 8개
   */
  private static final DefaultRedisScript<Long> ADD_BATCH_IF_ROOM =
      new DefaultRedisScript<>(
          """
          local room = tonumber(ARGV[1]) - redis.call('XLEN', KEYS[1])
          local n = 0
          local i = 2
          while i <= #ARGV and n < room do
            redis.call('XADD', KEYS[1], '*', ARGV[i], ARGV[i + 1], ARGV[i + 2], ARGV[i + 3],
                ARGV[i + 4], ARGV[i + 5], ARGV[i + 6], ARGV[i + 7])
            n = n + 1
            i = i + 8
          end
          return n
          """,
          Long.class);

  /** 한 번에 붙이는 최대 사건 수 */
  static final int MAX_BATCH = 200;

  private final StringRedisTemplate redis;
  private final PendingViewCounts fallback;
  private final String streamKey;
  private final long maxLength;
  private final Duration maxQueueWait;
  private final Clock clock;
  private final BlockingQueue<EpisodeViewed> queue;
  private final Thread sender;
  private volatile boolean running = true;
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
    this.queue = new ArrayBlockingQueue<>(sendQueueSize);
    this.sender = new Thread(this::sendLoop, "view-event-sender");
    this.sender.setDaemon(true);
    this.sent = Counter.builder("view.event.publish").tag("result", "sent").register(registry);
    this.fellBack =
        Counter.builder("view.event.publish").tag("result", "fallback").register(registry);
    this.queueFull =
        Counter.builder("view.event.publish").tag("result", "queue_full").register(registry);
    this.queueWaited =
        Counter.builder("view.event.publish").tag("result", "queue_wait").register(registry);
    this.streamFull =
        Counter.builder("view.event.publish").tag("result", "stream_full").register(registry);
    Gauge.builder("view.event.send.queue", queue, BlockingQueue::size).register(registry);
    sender.start();
  }

  @Override
  public void publish(EpisodeViewed event) {
    if (!queue.offer(event)) {
      // 대기열이 찼다 = Redis가 느려 보내기가 밀렸다. 요청을 기다리게 하지 않고 앱 메모리로 돌린다
      toFallback(event, null, queueFull);
    }
  }

  /** 쌓인 사건을 최대 200건씩 꺼내 Redis 왕복 한 번으로 붙인다. 한 건씩 보내면 몰릴 때 보내기 스레드가 처리량 한계에 걸린다 */
  private void sendLoop() {
    List<EpisodeViewed> batch = new ArrayList<>(MAX_BATCH);
    while (running || !queue.isEmpty()) {
      try {
        EpisodeViewed first = queue.poll(100, TimeUnit.MILLISECONDS);
        if (first == null) {
          continue;
        }
        batch.add(first);
        queue.drainTo(batch, MAX_BATCH - 1);
        send(batch);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        return;
      } catch (RuntimeException e) {
        log.error("조회 사건 보내기 중 예상하지 못한 오류", e);
      } finally {
        batch.clear();
      }
    }
  }

  private void send(List<EpisodeViewed> batch) {
    List<EpisodeViewed> fresh = new ArrayList<>(batch.size());
    var now = clock.instant();
    for (EpisodeViewed event : batch) {
      if (Duration.between(event.occurredAt(), now).compareTo(maxQueueWait) > 0) {
        // 대기열에서 오래 기다렸다 = 앞 묶음이 Redis 시간 초과를 겪는 중. 이 사건까지 Redis를 기다리지 않는다
        toFallback(event, null, queueWaited);
      } else {
        fresh.add(event);
      }
    }
    if (fresh.isEmpty()) {
      return;
    }
    int added;
    try {
      Long result = redis.execute(ADD_BATCH_IF_ROOM, List.of(streamKey), (Object[]) addArgs(fresh));
      added = result == null ? 0 : result.intValue();
    } catch (RuntimeException e) {
      fresh.forEach(event -> toFallback(event, e, fellBack));
      return;
    }
    sent.increment(added);
    // 상한에 닿아 붙이지 못한 나머지
    for (int i = added; i < fresh.size(); i++) {
      toFallback(fresh.get(i), null, streamFull);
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

  private String[] addArgs(List<EpisodeViewed> events) {
    List<String> args = new ArrayList<>(1 + events.size() * 8);
    args.add(Long.toString(maxLength));
    for (EpisodeViewed event : events) {
      toFields(event)
          .forEach((k, v) -> {
            args.add(k);
            args.add(v);
          });
    }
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
    running = false;
    sender.join(2_000);
  }
}
