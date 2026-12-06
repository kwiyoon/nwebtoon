package com.kwiyoon.nwebtoon.content;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.kwiyoon.nwebtoon.TestcontainersConfiguration;
import com.kwiyoon.nwebtoon.common.time.TimeConfig;
import com.kwiyoon.nwebtoon.stat.service.DailyViewRowPreparer;
import com.kwiyoon.nwebtoon.stat.service.ViewCountService;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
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
import org.springframework.dao.QueryTimeoutException;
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
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.GenericContainer;

/**
 * 조회 사건 처리의 경계 상황: 계속 몰릴 때의 이어받기, DB 일시 오류, 스트림이 상한에 닿았을 때. 묶음 크기를 작게 두어 적은 사건으로도 "계속 몰림"을 만들고, 스트림
 * 상한을 0으로 두어 회차 보기의 사건은 모두 "스트림이 참" 경로로 가게 한다 (이 클래스의 다른 사건은 테스트가 스트림에 직접 붙인다).
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest(
    properties = {
      "nwebtoon.view-count.stream.enabled=true",
      "nwebtoon.view-count.stream.max-length=0",
      "nwebtoon.view-count.consumer.interval=200ms",
      "nwebtoon.view-count.consumer.batch-size=5",
      "nwebtoon.view-count.consumer.claim-idle=1s",
      "nwebtoon.view-count.consumer.claim-interval=300ms",
      "nwebtoon.view-count.fallback.flush-interval=300ms"
    })
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ViewCountConsumerEdgeTest {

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
  @MockitoSpyBean ViewCountService viewCountService;

  @BeforeEach
  void setUp() {
    redis.delete(STREAM);
    jdbc.update("DELETE FROM daily_webtoon_views");
    preparer.prepare(LocalDate.now(clock));
  }

  @AfterEach
  void tearDown() {
    jdbc.update("DELETE FROM daily_webtoon_views");
  }

  private long todayViews(long webtoonId) {
    List<Long> v =
        jdbc.queryForList(
            "SELECT view_count FROM daily_webtoon_views WHERE view_date = ? AND webtoon_id = ?",
            Long.class,
            LocalDate.now(clock),
            webtoonId);
    return v.isEmpty() ? 0 : v.getFirst();
  }

  private long pending() {
    var summary = redis.opsForStream().pending(STREAM, GROUP);
    return summary == null ? 0 : summary.getTotalPendingMessages();
  }

  private double counter(String name, String tag, String value) {
    var c = meters.find(name).tag(tag, value).counter();
    return c == null ? 0 : c.count();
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

  private Map<String, String> event(long webtoonId) {
    return Map.of(
        "eventId",
        "test-" + System.nanoTime(),
        "eventType",
        "EPISODE_VIEWED",
        "occurredAt",
        Long.toString(LocalDateTime.now(clock).atZone(TimeConfig.ZONE).toInstant().toEpochMilli()),
        "webtoonId",
        Long.toString(webtoonId));
  }

  private void add(long webtoonId) {
    redis.opsForStream().add(StreamRecords.newRecord().in(STREAM).ofMap(event(webtoonId)));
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

  @Test
  @DisplayName("[#21-AC7] 새 사건이 처리량보다 많이 계속 들어와도, 죽은 소비자가 남긴 사건을 이어받는다")
  void claimsEvenUnderSustainedLoad() throws Exception {
    // 스트림을 만들고 그룹이 생길 때까지 기다린다
    add(102);
    awaitGroup();
    // 죽은 소비자가 101 사건 하나를 받아 간 채 멈춘 상태를 만든다 (붙이기와 가져가기를 한 번에)
    redis.execute(
        new SessionCallback<List<Object>>() {
          @Override
          @SuppressWarnings({"unchecked", "rawtypes"})
          public List<Object> execute(RedisOperations ops) throws DataAccessException {
            ops.multi();
            ops.opsForStream().add(StreamRecords.newRecord().in(STREAM).ofMap(event(101)));
            ops.opsForStream()
                .read(
                    Consumer.from(GROUP, "dead-consumer"),
                    StreamReadOptions.empty().count(100),
                    StreamOffset.create(STREAM, ReadOffset.lastConsumed()));
            return ops.exec();
          }
        });
    // 소비자 처리량(묶음 5건 × 주기당 10묶음)보다 빠르게 새 사건을 계속 붙인다
    AtomicBoolean running = new AtomicBoolean(true);
    Thread load =
        new Thread(() -> {
          while (running.get()) {
            for (int i = 0; i < 30; i++) {
              add(102);
            }
            try {
              Thread.sleep(20);
            } catch (InterruptedException e) {
              return;
            }
          }
        });
    load.start();
    try {
      await(() -> todayViews(101) == 1, Duration.ofSeconds(6));
    } finally {
      running.set(false);
      load.join();
    }
  }

  @Test
  @DisplayName("[#21-AC7] 죽은 소비자가 남긴 사건이 많아도 한 번에 여러 묶음씩 이어받아 빨리 반영한다")
  void claimsManyPendingQuickly() throws Exception {
    add(102);
    awaitGroup();
    await(() -> todayViews(102) == 1, Duration.ofSeconds(5));
    // 죽은 소비자가 사건 200건을 받아 간 채 멈춘 상태 (묶음 5건이라 한 번에 한 묶음씩이면 이어받기 40번, 약 12초)
    redis.execute(
        new SessionCallback<List<Object>>() {
          @Override
          @SuppressWarnings({"unchecked", "rawtypes"})
          public List<Object> execute(RedisOperations ops) throws DataAccessException {
            ops.multi();
            for (int i = 0; i < 200; i++) {
              ops.opsForStream().add(StreamRecords.newRecord().in(STREAM).ofMap(event(101)));
            }
            ops.opsForStream()
                .read(
                    Consumer.from(GROUP, "dead-consumer"),
                    StreamReadOptions.empty().count(500),
                    StreamOffset.create(STREAM, ReadOffset.lastConsumed()));
            return ops.exec();
          }
        });

    // 유휴 1초 + 이어받기 간격 0.3초 안팎에 대부분을 이어받아야 한다
    await(() -> todayViews(101) == 200, Duration.ofSeconds(5));
  }

  @Test
  @DisplayName("[#21-AC7] DB 일시 오류로 실패한 사건은 넘기지 않고 남겨 두었다가 회복되면 반영한다. 하나씩 다시 시도하지 않는다")
  void transientDbErrorIsRetriedNotDropped() throws Exception {
    double droppedBefore =
        counter("view.count.dropped", "reason", "permanent")
            + counter("view.count.dropped", "reason", "retries");
    QueryTimeoutException timeout = new QueryTimeoutException("락 대기 시간 초과");
    doThrow(timeout)
        .doThrow(timeout)
        .doThrow(timeout)
        .doCallRealMethod()
        .when(viewCountService)
        .addAll(any());

    add(101);

    await(() -> todayViews(101) == 1 && pending() == 0, Duration.ofSeconds(10));
    verify(viewCountService, never()).add(any(), anyLong(), anyLong());
    assertThat(
            counter("view.count.dropped", "reason", "permanent")
                + counter("view.count.dropped", "reason", "retries")
                - droppedBefore)
        .isZero();
  }

  @Test
  @DisplayName("[#21-AC9] 스트림이 상한에 닿으면 새 사건은 붙이지 않고 앱 메모리를 거쳐 DB에 반영한다 (처리 전 사건을 잘라 내지 않음)")
  void fullStreamGoesToAppMemory() throws Exception {
    double before = counter("view.event.publish", "result", "stream_full");
    for (int i = 0; i < 3; i++) {
      mvc.perform(get("/api/v1/webtoons/101/episodes/1").header("X-User-Id", 2002))
          .andExpect(status().isOk());
    }

    await(() -> todayViews(101) == 3, Duration.ofSeconds(5));
    assertThat(counter("view.event.publish", "result", "stream_full") - before).isEqualTo(3);
    // 소비자가 그룹을 만들며 빈 스트림은 생길 수 있지만, 사건은 하나도 붙지 않는다
    assertThat(redis.hasKey(STREAM) ? redis.opsForStream().size(STREAM) : 0L).isZero();
  }
}
