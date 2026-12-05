package com.kwiyoon.nwebtoon.content;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.kwiyoon.nwebtoon.TestcontainersConfiguration;
import com.kwiyoon.nwebtoon.common.time.TimeConfig;
import com.kwiyoon.nwebtoon.stat.service.DailyViewRowPreparer;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessException;
import org.springframework.data.domain.Range;
import org.springframework.data.redis.connection.stream.Consumer;
import org.springframework.data.redis.connection.stream.ReadOffset;
import org.springframework.data.redis.connection.stream.StreamOffset;
import org.springframework.data.redis.connection.stream.StreamReadOptions;
import org.springframework.data.redis.connection.stream.StreamRecords;
import org.springframework.data.redis.core.RedisOperations;
import org.springframework.data.redis.core.SessionCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.GenericContainer;

/**
 * 조회수를 Redis Streams로 보내 묶어 반영하는 경로. 소비자는 짧은 간격으로 돌린다. 샘플 데이터의 작품 101: 1~3화 무료. 소비자가 다른 스레드에서 커밋하므로
 * 테스트 트랜잭션으로 감싸지 않고 만든 행을 끝에 지운다.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest(
    properties = {
      "nwebtoon.view-count.stream.enabled=true",
      "nwebtoon.view-count.consumer.interval=200ms",
      "nwebtoon.view-count.consumer.claim-idle=1s",
      "nwebtoon.view-count.consumer.claim-interval=300ms",
      "nwebtoon.view-count.fallback.flush-interval=300ms"
    })
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ViewCountStreamTest {

  static final String STREAM = "episode-viewed";
  static final String GROUP = "view-count";

  static final GenericContainer<?> REDIS =
      new GenericContainer<>("redis:7.4").withExposedPorts(6379);

  static {
    REDIS.start();
  }

  @DynamicPropertySource
  static void redisProperties(DynamicPropertyRegistry registry) {
    registry.add("spring.data.redis.host", REDIS::getHost);
    registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
  }

  @Autowired MockMvc mvc;
  @Autowired JdbcTemplate jdbc;
  @Autowired StringRedisTemplate redis;
  @Autowired Clock clock;
  @Autowired DailyViewRowPreparer preparer;
  @Autowired MeterRegistry meters;

  @BeforeEach
  void setUp() {
    // 앞 테스트가 남긴 사건이 섞이지 않게 스트림을 비운다. 그룹도 함께 사라지고 소비자가 다시 만든다
    redis.delete(STREAM);
    jdbc.update("DELETE FROM daily_webtoon_views");
    preparer.prepare(LocalDate.now(clock));
  }

  @AfterEach
  void tearDown() {
    jdbc.update("DELETE FROM daily_webtoon_views");
  }

  private long views(LocalDate date, long webtoonId) {
    List<Long> v =
        jdbc.queryForList(
            "SELECT view_count FROM daily_webtoon_views WHERE view_date = ? AND webtoon_id = ?",
            Long.class,
            date,
            webtoonId);
    return v.isEmpty() ? 0 : v.getFirst();
  }

  private long todayViews(long webtoonId) {
    return views(LocalDate.now(clock), webtoonId);
  }

  private long pending() {
    var summary = redis.opsForStream().pending(STREAM, GROUP);
    return summary == null ? 0 : summary.getTotalPendingMessages();
  }

  private static void await(BooleanSupplier condition, Duration timeout) throws Exception {
    long end = System.nanoTime() + timeout.toNanos();
    while (!condition.getAsBoolean()) {
      if (System.nanoTime() > end) {
        throw new AssertionError("시간 안에 조건을 만족하지 못함");
      }
      Thread.sleep(50);
    }
  }

  private static Map<String, String> event(LocalDateTime occurredAt, long webtoonId) {
    return Map.of(
        "eventId",
        "test-" + System.nanoTime(),
        "eventType",
        "EPISODE_VIEWED",
        "occurredAt",
        Long.toString(occurredAt.atZone(TimeConfig.ZONE).toInstant().toEpochMilli()),
        "webtoonId",
        Long.toString(webtoonId));
  }

  @Test
  @DisplayName(
      "[#21-AC1·AC3·AC11] 같은 작품에 회차 보기 100건이 동시에 와도 모두 200이고, 스트림을 거쳐 조회수가 정확히 +100. 반영 뒤 스트림은 비고 메모리 지표가 나온다")
  void concurrentViewsReachDbThroughStream() throws Exception {
    CountDownLatch start = new CountDownLatch(1);
    ExecutorService pool = Executors.newFixedThreadPool(20);
    List<Future<Integer>> results = new ArrayList<>();
    for (int i = 0; i < 100; i++) {
      results.add(
          pool.submit(() -> {
            start.await();
            return mvc.perform(get("/api/v1/webtoons/101/episodes/2").header("X-User-Id", 2002))
                .andReturn()
                .getResponse()
                .getStatus();
          }));
    }
    start.countDown();
    for (var r : results) {
      assertThat(r.get(60, TimeUnit.SECONDS)).isEqualTo(200);
    }
    pool.shutdown();

    await(() -> todayViews(101) == 100, Duration.ofSeconds(5));
    await(() -> redis.opsForStream().size(STREAM) == 0 && pending() == 0, Duration.ofSeconds(5));
    assertThat(todayViews(101)).isEqualTo(100);
    // Grafana에서 스트림이 Redis 메모리를 얼마나 쓰는지 볼 수 있어야 한다
    await(
        () -> {
          var g = meters.find("view.stream.memory").gauge();
          return g != null && g.value() > 0;
        },
        Duration.ofSeconds(5));
  }

  @Test
  @DisplayName("[#21-AC4·AC5] 자정 직전 조회는 처리 시각과 상관없이 그날에 더하고, 미리 만든 행이 없는 날도 그때 넣는다")
  void dateComesFromOccurredAt() throws Exception {
    LocalDate day = LocalDate.of(2027, 2, 1);
    redis
        .opsForStream()
        .add(
            StreamRecords.newRecord()
                .in(STREAM)
                .ofMap(event(day.atTime(23, 59, 59, 999_000_000), 101)));

    await(() -> views(day, 101) == 1, Duration.ofSeconds(5));
    assertThat(views(day.plusDays(1), 101)).isZero();
  }

  @Test
  @DisplayName("[#21-AC7] 받아 간 소비자가 처리 확인 없이 멈추면 다른 소비자가 이어받아 반영한다")
  void claimsFromDeadConsumer() throws Exception {
    // 스트림을 비우며 그룹도 사라졌으므로 소비자가 다시 만들 때까지 기다린다
    await(
        () -> {
          try {
            return redis.opsForStream().groups(STREAM).stream()
                .anyMatch(g -> g.groupName().equals(GROUP));
          } catch (RuntimeException e) {
            return false;
          }
        },
        Duration.ofSeconds(5));
    // 앱의 소비자보다 먼저 가져가도록 붙이기와 가져가기를 한 번에 실행한다
    redis.execute(
        new SessionCallback<List<Object>>() {
          @Override
          @SuppressWarnings({"unchecked", "rawtypes"})
          public List<Object> execute(RedisOperations ops) throws DataAccessException {
            ops.multi();
            ops.opsForStream()
                .add(
                    StreamRecords.newRecord()
                        .in(STREAM)
                        .ofMap(event(LocalDateTime.now(clock), 101)));
            ops.opsForStream()
                .read(
                    Consumer.from(GROUP, "dead-consumer"),
                    StreamReadOptions.empty().count(10),
                    StreamOffset.create(STREAM, ReadOffset.lastConsumed()));
            return ops.exec();
          }
        });
    assertThat(
            redis
                .opsForStream()
                .pending(STREAM, Consumer.from(GROUP, "dead-consumer"), Range.unbounded(), 10)
                .size())
        .isEqualTo(1);

    await(() -> todayViews(101) == 1 && pending() == 0, Duration.ofSeconds(8));
  }

  @Test
  @DisplayName("[#21-AC7] 없는 작품처럼 다시 해도 안 되는 사건과 읽을 수 없는 사건은 바로 넘기고 건수를 남긴다. 같은 묶음의 다른 작품은 반영된다")
  void dropsPoisonAfterMaxDeliveries() throws Exception {
    double before = dropped("permanent") + dropped("invalid");
    redis
        .opsForStream()
        .add(StreamRecords.newRecord().in(STREAM).ofMap(event(LocalDateTime.now(clock), 999_999)));
    redis
        .opsForStream()
        .add(StreamRecords.newRecord().in(STREAM).ofMap(event(LocalDateTime.now(clock), 101)));
    redis.opsForStream().add(StreamRecords.newRecord().in(STREAM).ofMap(Map.of("broken", "1")));

    await(() -> todayViews(101) == 1, Duration.ofSeconds(5));
    await(() -> pending() == 0 && redis.opsForStream().size(STREAM) == 0, Duration.ofSeconds(15));
    assertThat(dropped("permanent") + dropped("invalid") - before).isEqualTo(2);
  }

  @Test
  @DisplayName("[#21-AC3] 처리 확인 뒤 지우기가 실패해 남은 사건은 주기적으로 잘라 낸다")
  void trimsAcknowledgedLeftovers() throws Exception {
    awaitGroup();
    // 앱의 소비자보다 먼저 가져가 처리 확인만 하고 지우지 않은 상태를 만든다
    redis.execute(
        new SessionCallback<List<Object>>() {
          @Override
          @SuppressWarnings({"unchecked", "rawtypes"})
          public List<Object> execute(RedisOperations ops) throws DataAccessException {
            ops.multi();
            ops.opsForStream()
                .add(
                    StreamRecords.newRecord()
                        .in(STREAM)
                        .ofMap(event(LocalDateTime.now(clock), 101)));
            ops.opsForStream()
                .read(
                    Consumer.from(GROUP, "acked-consumer"),
                    StreamReadOptions.empty().count(10),
                    StreamOffset.create(STREAM, ReadOffset.lastConsumed()));
            return ops.exec();
          }
        });
    var pendingIds =
        redis
            .opsForStream()
            .pending(STREAM, Consumer.from(GROUP, "acked-consumer"), Range.unbounded(), 10);
    pendingIds.forEach(m -> redis.opsForStream().acknowledge(STREAM, GROUP, m.getId()));
    assertThat(redis.opsForStream().size(STREAM)).isEqualTo(1);

    await(() -> redis.opsForStream().size(STREAM) == 0, Duration.ofSeconds(5));
  }

  private void awaitGroup() throws Exception {
    await(
        () -> {
          try {
            return redis.opsForStream().groups(STREAM).stream()
                .anyMatch(g -> g.groupName().equals(GROUP));
          } catch (RuntimeException e) {
            return false;
          }
        },
        Duration.ofSeconds(5));
  }

  private double dropped(String reason) {
    var c = meters.find("view.count.dropped").tag("reason", reason).counter();
    return c == null ? 0 : c.count();
  }
}
