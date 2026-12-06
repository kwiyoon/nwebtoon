package com.kwiyoon.nwebtoon.stat.messaging;

import com.kwiyoon.nwebtoon.common.cache.WarnThrottle;
import com.kwiyoon.nwebtoon.common.time.TimeConfig;
import com.kwiyoon.nwebtoon.stat.dto.DailyViewKey;
import com.kwiyoon.nwebtoon.stat.service.ViewCountService;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Range;
import org.springframework.data.redis.connection.RedisStreamCommands.XClaimOptions;
import org.springframework.data.redis.connection.stream.Consumer;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.PendingMessage;
import org.springframework.data.redis.connection.stream.PendingMessages;
import org.springframework.data.redis.connection.stream.ReadOffset;
import org.springframework.data.redis.connection.stream.RecordId;
import org.springframework.data.redis.connection.stream.StreamOffset;
import org.springframework.data.redis.connection.stream.StreamReadOptions;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StreamOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

/**
 * Redis Streams에서 조회 사건을 묶어 받아 조회수에 반영하는 어댑터. 서버마다 하나씩 같은 소비자 그룹에 들어가고, 그룹이 한 사건을 한 소비자에게만 나눠 준다.
 *
 * <p>1초마다 쌓인 사건을 1,000건씩 묶어 가져와 (날짜, 작품)별로 합친 뒤 묶음마다 한 트랜잭션에서 +N 한다. 바로바로 소비하면 몇 건씩 가져가 커밋이 다시 초당
 * 수백 번이 되므로 일부러 모았다 가져간다. DB에 커밋한 뒤에 처리 확인하고 지운다. 그 사이 죽으면 다시 받아 한 번 더 더해질 수 있다 (조회수 오차로 허용).
 *
 * <p>받아 간 소비자가 죽어 처리 확인을 못 한 사건은 일정 시간 뒤 다른 소비자가 이어받는다. 없는 작품처럼 다시 해도 안 되는 사건은 바로 넘기고, DB 일시 오류로
 * 실패한 사건은 남겨 다시 시도한다.
 */
@Slf4j
@Component
@ConditionalOnExpression(
    "${nwebtoon.view-count.stream.enabled:true} and ${nwebtoon.view-count.consumer.enabled:true}")
public class RedisStreamViewEventConsumer {

  private static final String GROUP = "view-count";

  /**
   * 처리 확인은 됐는데 지우기가 실패해(Redis 시간 초과 등) 남은 사건을 잘라 낸다. 아직 처리 중인 사건 중 가장 오래된 것, 없으면 그룹이 마지막으로 나눠 준 사건의
   * 바로 다음보다 앞은 모두 처리가 끝난 사건이다.
   */
  private static final DefaultRedisScript<Long> TRIM_PROCESSED =
      new DefaultRedisScript<>(
          """
          local p = redis.call('XPENDING', KEYS[1], ARGV[1])
          local cut = nil
          if p[1] > 0 then
            cut = p[2]
          else
            for _, g in ipairs(redis.call('XINFO', 'GROUPS', KEYS[1])) do
              local name, last = nil, nil
              for i = 1, #g, 2 do
                if g[i] == 'name' then name = g[i + 1] end
                if g[i] == 'last-delivered-id' then last = g[i + 1] end
              end
              if name == ARGV[1] and last ~= '0-0' then
                local ms, seq = string.match(last, '(%d+)-(%d+)')
                cut = ms .. '-' .. (tonumber(seq) + 1)
              end
            end
          end
          if cut == nil then return 0 end
          return redis.call('XTRIM', KEYS[1], 'MINID', cut)
          """,
          Long.class);

  // MEMORY USAGE는 Spring Data Redis에 전용 메서드가 없어 스크립트로 부른다 (키가 없으면 0)
  private static final DefaultRedisScript<Long> MEMORY_USAGE =
      new DefaultRedisScript<>("return redis.call('MEMORY', 'USAGE', KEYS[1]) or 0", Long.class);

  private final StringRedisTemplate redis;
  private final ViewCountService viewCountService;
  private final Clock clock;
  private final String streamKey;
  private final String consumerName;
  private final Duration interval;
  private final int batchSize;
  private final Duration claimIdle;
  private final Duration claimInterval;
  private final long maxDeliveries;
  private final int maxBatchesPerTick;

  private final Counter consumed;
  private final Counter droppedInvalid;
  private final Counter droppedRetries;
  private final Counter droppedPermanent;
  private final Timer reflectDelay;
  private final AtomicLong streamLength = new AtomicLong();
  private final AtomicLong streamMemory = new AtomicLong();
  private final WarnThrottle warnThrottle = new WarnThrottle(TimeUnit.SECONDS.toNanos(10));

  private volatile boolean groupReady;
  private long lastClaimNanos;
  private ScheduledExecutorService executor;

  public RedisStreamViewEventConsumer(
      StringRedisTemplate redis,
      ViewCountService viewCountService,
      Clock clock,
      MeterRegistry registry,
      @Value("${nwebtoon.view-count.stream.key:episode-viewed}") String streamKey,
      @Value("${nwebtoon.view-count.consumer.interval:1s}") Duration interval,
      @Value("${nwebtoon.view-count.consumer.batch-size:1000}") int batchSize,
      @Value("${nwebtoon.view-count.consumer.claim-idle:30s}") Duration claimIdle,
      @Value("${nwebtoon.view-count.consumer.claim-interval:10s}") Duration claimInterval,
      @Value("${nwebtoon.view-count.consumer.max-deliveries:120}") long maxDeliveries,
      @Value("${nwebtoon.view-count.consumer.max-batches-per-tick:10}") int maxBatchesPerTick) {
    this.redis = redis;
    this.viewCountService = viewCountService;
    this.clock = clock;
    this.streamKey = streamKey;
    this.consumerName = hostName() + "-" + UUID.randomUUID().toString().substring(0, 8);
    this.interval = interval;
    this.batchSize = batchSize;
    this.claimIdle = claimIdle;
    this.claimInterval = claimInterval;
    this.maxDeliveries = maxDeliveries;
    this.maxBatchesPerTick = maxBatchesPerTick;
    this.consumed = Counter.builder("view.count.consumed").register(registry);
    this.droppedInvalid =
        Counter.builder("view.count.dropped").tag("reason", "invalid").register(registry);
    this.droppedRetries =
        Counter.builder("view.count.dropped").tag("reason", "retries").register(registry);
    this.droppedPermanent =
        Counter.builder("view.count.dropped").tag("reason", "permanent").register(registry);
    this.reflectDelay = Timer.builder("view.count.reflect.delay").register(registry);
    Gauge.builder("view.stream.length", streamLength, AtomicLong::get).register(registry);
    Gauge.builder("view.stream.memory", streamMemory, AtomicLong::get)
        .baseUnit("bytes")
        .register(registry);
  }

  @PostConstruct
  void start() {
    executor =
        Executors.newSingleThreadScheduledExecutor(r -> {
          Thread t = new Thread(r, "view-event-consumer");
          t.setDaemon(true);
          return t;
        });
    lastClaimNanos = System.nanoTime();
    long ms = interval.toMillis();
    executor.scheduleWithFixedDelay(this::tick, ms, ms, TimeUnit.MILLISECONDS);
  }

  @PreDestroy
  void stop() {
    executor.shutdownNow();
  }

  void tick() {
    try {
      ensureGroup();
      StreamOperations<String, Object, Object> ops = redis.opsForStream();
      // 쌓인 게 많으면 1,000건씩 끊어 처리한다. 사건이 쉬지 않고 들어와도 이어받기·정리가 굶지 않게 묶음마다 확인하고,
      // 한 주기에 처리할 묶음 수에 상한을 둔다
      boolean maintained = false;
      for (int i = 0; i < maxBatchesPerTick; i++) {
        // 이어받기는 한 주기에 한 번만 한다. DB가 느려 이어받기가 간격보다 오래 걸려도 같은 주기에 다시 시작하지 않아 주기당 처리량 상한을 지킨다
        if (!maintained && maintenanceDue()) {
          maintained = true;
          if (!maintain(ops)) {
            // 이어받은 사건 반영이 DB 일시 오류로 실패했다. 새 사건까지 읽어 같은 풀을 다시 두드리지 않는다
            break;
          }
        }
        List<MapRecord<String, Object, Object>> records =
            ops.read(
                Consumer.from(GROUP, consumerName),
                StreamReadOptions.empty().count(batchSize),
                StreamOffset.create(streamKey, ReadOffset.lastConsumed()));
        if (records == null || records.isEmpty()) {
          break;
        }
        // DB가 일시적으로 실패하면 이번 주기는 멈추고 다음 주기에 다시 한다 (같은 커넥션 풀에 재시도를 쏟지 않게)
        if (!process(ops, records) || records.size() < batchSize) {
          break;
        }
      }
    } catch (RuntimeException e) {
      // Redis가 재시작되면 스트림과 그룹이 함께 사라지므로 다음에 다시 만든다
      groupReady = false;
      if (warnThrottle.tryAcquire()) {
        log.warn("조회 사건을 받지 못함: {}", e.toString());
      }
    }
  }

  /** 이어받기·정리·지표 재기는 주기마다 한 번. 새 사건 읽기 루프 안에서도 확인해 계속 몰려도 미뤄지지 않는다. */
  private boolean maintenanceDue() {
    return System.nanoTime() - lastClaimNanos >= claimInterval.toNanos();
  }

  private boolean maintain(StreamOperations<String, Object, Object> ops) {
    lastClaimNanos = System.nanoTime();
    boolean ok = reclaim(ops);
    trimProcessed();
    observeStream(ops);
    return ok;
  }

  private void ensureGroup() {
    if (groupReady) {
      return;
    }
    try {
      byte[] key = streamKey.getBytes(StandardCharsets.UTF_8);
      redis.execute(
          (RedisCallback<String>)
              c -> c.streamCommands().xGroupCreate(key, GROUP, ReadOffset.from("0"), true));
    } catch (RuntimeException e) {
      if (!String.valueOf(e.getMessage()).contains("BUSYGROUP")
          && !(e.getCause() != null
              && String.valueOf(e.getCause().getMessage()).contains("BUSYGROUP"))) {
        throw e;
      }
    }
    groupReady = true;
  }

  /**
   * 처리 확인 없이 오래 남은 사건을 이어받는다. 배달 횟수 상한은 끝없이 도는 사건을 막는 마지막 안전망이다. DB 일시 오류로는 넘기지 않도록 상한을 넉넉히 둔다 (기본
   * 120번 ≈ 이어받기 30초 기준 약 1시간).
   */
  private boolean reclaim(StreamOperations<String, Object, Object> ops) {
    // DB 장애 뒤처럼 밀린 사건이 많으면 한 번에 여러 묶음을 이어받는다 (10초에 1,000건씩이면 수천 건 회복에 1분을 넘김)
    for (int i = 0; i < maxBatchesPerTick; i++) {
      PendingMessages pending =
          ops.pending(streamKey, GROUP, Range.unbounded(), batchSize, claimIdle);
      if (pending.isEmpty()) {
        return true;
      }
      List<RecordId> toClaim = new ArrayList<>();
      List<RecordId> toDrop = new ArrayList<>();
      for (PendingMessage m : pending) {
        (m.getTotalDeliveryCount() >= maxDeliveries ? toDrop : toClaim).add(m.getId());
      }
      if (!toDrop.isEmpty()) {
        done(ops, toDrop);
        droppedRetries.increment(toDrop.size());
        log.warn("{}번 배달돼도 처리되지 않은 조회 사건 {}건을 넘김", maxDeliveries, toDrop.size());
      }
      if (!toClaim.isEmpty()) {
        // 다른 서버가 먼저 가져간 사건은 유휴 시간이 초기화돼 여기서 빠진다
        List<MapRecord<String, Object, Object>> claimed =
            ops.claim(
                streamKey,
                GROUP,
                consumerName,
                XClaimOptions.minIdle(claimIdle).ids(toClaim.toArray(RecordId[]::new)));
        if (!claimed.isEmpty() && !process(ops, claimed)) {
          return false;
        }
      }
      if (pending.size() < batchSize) {
        return true;
      }
    }
    return true;
  }

  /** 사건을 (날짜, 작품)별로 합쳐 반영한다. DB가 일시적으로 실패하면 false를 돌려주고 사건은 처리 확인 없이 남긴다 (다음 주기에 이어받기로 다시 시도). */
  private boolean process(
      StreamOperations<String, Object, Object> ops,
      List<MapRecord<String, Object, Object>> records) {
    Map<DailyViewKey, Long> counts = new HashMap<>();
    Map<DailyViewKey, List<RecordId>> idsByKey = new HashMap<>();
    Map<DailyViewKey, List<Instant>> occurredByKey = new HashMap<>();
    List<RecordId> invalid = new ArrayList<>();
    for (MapRecord<String, Object, Object> record : records) {
      ViewEventMessage message;
      try {
        message = ViewEventMessage.from(record.getValue());
      } catch (IllegalArgumentException e) {
        invalid.add(record.getId());
        continue;
      }
      // 조회 날짜는 처리한 시각이 아니라 조회가 일어난 시각 기준 (자정 직전 조회가 다음 날로 넘어가지 않게)
      DailyViewKey key =
          new DailyViewKey(
              LocalDate.ofInstant(message.occurredAt(), TimeConfig.ZONE), message.webtoonId());
      counts.merge(key, 1L, Long::sum);
      idsByKey.computeIfAbsent(key, k -> new ArrayList<>()).add(record.getId());
      occurredByKey.computeIfAbsent(key, k -> new ArrayList<>()).add(message.occurredAt());
    }
    if (!invalid.isEmpty()) {
      done(ops, invalid);
      droppedInvalid.increment(invalid.size());
      log.warn("읽을 수 없는 조회 사건 {}건을 넘김", invalid.size());
    }
    if (counts.isEmpty()) {
      return true;
    }
    List<DailyViewKey> appliedKeys = new ArrayList<>();
    try {
      viewCountService.addAll(counts);
      appliedKeys.addAll(counts.keySet());
    } catch (RuntimeException e) {
      if (!isPermanent(e)) {
        // 연결 실패·락 시간 초과처럼 DB 쪽 일시 오류. 하나씩 다시 시도하면 같은 풀에 부담만 더하므로 그대로 남긴다
        if (warnThrottle.tryAcquire()) {
          log.warn("조회수 묶음 반영 실패(일시 오류), 다음 주기에 다시 시도: {}", e.toString());
        }
        return false;
      }
      // 한 작품의 영구 오류(없는 작품 등) 때문에 묶음 전체가 막히지 않게 (날짜, 작품)마다 따로 다시 시도한다
      List<RecordId> permanent = new ArrayList<>();
      boolean transientFailure = false;
      for (Map.Entry<DailyViewKey, Long> entry : counts.entrySet()) {
        DailyViewKey key = entry.getKey();
        try {
          viewCountService.add(key.date(), key.webtoonId(), entry.getValue());
          appliedKeys.add(key);
        } catch (RuntimeException each) {
          if (!isPermanent(each)) {
            // 첫 일시 오류에서 멈춘다. 남은 작품은 처리 확인하지 않고 다음 주기에 다시 한다
            log.warn("조회수 반영 실패(일시 오류) {}: {}", key, each.toString());
            transientFailure = true;
            break;
          }
          // 다시 해도 같은 결과인 오류만 넘긴다
          permanent.addAll(idsByKey.get(key));
          log.warn("조회수 반영 불가 {}건 넘김 {}: {}", idsByKey.get(key).size(), key, each.toString());
        }
      }
      if (!permanent.isEmpty()) {
        done(ops, permanent);
        droppedPermanent.increment(permanent.size());
      }
      if (transientFailure) {
        ack(ops, appliedKeys, idsByKey, occurredByKey);
        return false;
      }
    }
    ack(ops, appliedKeys, idsByKey, occurredByKey);
    return true;
  }

  /** DB에 커밋된 (날짜, 작품)의 사건만 처리 확인하고 지운다. 지표는 커밋 시점 기준으로 센다 */
  private void ack(
      StreamOperations<String, Object, Object> ops,
      List<DailyViewKey> appliedKeys,
      Map<DailyViewKey, List<RecordId>> idsByKey,
      Map<DailyViewKey, List<Instant>> occurredByKey) {
    List<RecordId> applied = new ArrayList<>();
    appliedKeys.forEach(key -> applied.addAll(idsByKey.get(key)));
    if (applied.isEmpty()) {
      return;
    }
    consumed.increment(applied.size());
    // 반영 지연 = 조회가 일어난 시각부터 DB에 커밋될 때까지
    var now = clock.instant();
    for (DailyViewKey key : appliedKeys) {
      occurredByKey.get(key).forEach(t -> reflectDelay.record(Duration.between(t, now)));
    }
    done(ops, applied);
  }

  /** 다시 시도해도 같은 결과인 오류: 없는 작품(외래 키 위반) 같은 데이터 오류. 그 밖(연결 실패, 락 시간 초과, 데드락)은 일시 오류로 본다. */
  private static boolean isPermanent(RuntimeException e) {
    return e instanceof DataIntegrityViolationException;
  }

  /** 처리 확인하고 바로 지운다. 그날 합계는 DB가 들고 있으므로 스트림에는 아직 처리 안 된 사건만 둔다. */
  private void done(StreamOperations<String, Object, Object> ops, List<RecordId> ids) {
    RecordId[] array = ids.toArray(RecordId[]::new);
    ops.acknowledge(streamKey, GROUP, array);
    ops.delete(streamKey, array);
  }

  private void trimProcessed() {
    try {
      redis.execute(TRIM_PROCESSED, List.of(streamKey), GROUP);
    } catch (RuntimeException e) {
      if (warnThrottle.tryAcquire()) {
        log.warn("처리가 끝난 조회 사건을 잘라 내지 못함: {}", e.toString());
      }
    }
  }

  /** 지표용으로 스트림 길이와 메모리를 잰다. 실패해도 사건 받기는 계속한다. */
  private void observeStream(StreamOperations<String, Object, Object> ops) {
    try {
      Long size = ops.size(streamKey);
      streamLength.set(size == null ? 0 : size);
      Long usage = redis.execute(MEMORY_USAGE, List.of(streamKey));
      streamMemory.set(usage == null ? 0 : usage);
    } catch (RuntimeException e) {
      if (warnThrottle.tryAcquire()) {
        log.warn("조회 사건 스트림 크기를 재지 못함: {}", e.toString());
      }
    }
  }

  private static String hostName() {
    try {
      return InetAddress.getLocalHost().getHostName();
    } catch (Exception e) {
      return "app";
    }
  }
}
