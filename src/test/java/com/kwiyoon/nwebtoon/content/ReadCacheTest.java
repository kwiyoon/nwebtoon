package com.kwiyoon.nwebtoon.content;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.kwiyoon.nwebtoon.TestcontainersConfiguration;
import com.kwiyoon.nwebtoon.content.cache.ContentCacheEvictor;
import com.kwiyoon.nwebtoon.content.cache.EpisodeImagesCache;
import com.kwiyoon.nwebtoon.content.cache.WebtoonEpisodesCache;
import com.kwiyoon.nwebtoon.content.cache.WeekdayWebtoonsCache;
import com.kwiyoon.nwebtoon.content.service.ContentCacheLoader;
import com.kwiyoon.nwebtoon.support.MutableClock;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.persistence.EntityManagerFactory;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.testcontainers.containers.GenericContainer;

/**
 * 조회 API 캐시(Redis)를 켠 테스트. 캐시는 커밋된 값을 읽으므로 테스트 트랜잭션으로 감싸지 않고, 만든 줄을 끝에 지운다. 작품 102(화요일, 작가 9002)에
 * 11화(공개 이틀 전, 무료 전환 기준 1시간 뒤, 가격 2)와 12화(기준 10분 뒤 공개)를 넣고 고정 시계로 확인한다.
 */
@Import({TestcontainersConfiguration.class, ReadCacheTest.ClockConfig.class})
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(
    properties = {
      "nwebtoon.cache.enabled=true",
      "nwebtoon.cache.second-evict-delay=400ms",
      "nwebtoon.cache.evict-retry-interval=200ms",
      "spring.jpa.properties.hibernate.generate_statistics=true"
    })
class ReadCacheTest {

  static final LocalDateTime BASE = LocalDateTime.of(2027, 3, 2, 12, 0, 0);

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

  @TestConfiguration
  static class ClockConfig {
    @Bean
    @Primary
    MutableClock mutableClock() {
      return new MutableClock();
    }
  }

  @Autowired MockMvc mvc;
  @Autowired JdbcTemplate jdbc;
  @Autowired StringRedisTemplate redis;
  @Autowired MutableClock clock;
  @Autowired EntityManagerFactory entityManagerFactory;
  @Autowired ContentCacheEvictor evictor;
  @Autowired WebtoonEpisodesCache webtoonEpisodesCache;
  @Autowired EpisodeImagesCache episodeImagesCache;
  @Autowired WeekdayWebtoonsCache weekdayWebtoonsCache;
  @Autowired MeterRegistry meterRegistry;
  @MockitoSpyBean ContentCacheLoader loader;
  @MockitoSpyBean StringRedisTemplate spiedRedis;

  @BeforeEach
  void setUp() {
    // 앞 테스트에서 예약된 삭제가 이 테스트로 새어 들어오지 않게 비운다
    evictor.cancelPending();
    flushRedis();
    clearLocalCaches();
    clock.setTo(BASE);
    insertEpisode(7101, 11, BASE.minusDays(2), BASE.plusHours(1), 2);
    insertEpisode(7102, 12, BASE.plusMinutes(10), BASE.plusMinutes(10), 0);
  }

  @AfterEach
  void tearDown() {
    jdbc.update("DELETE FROM cookie_histories WHERE user_id = 2003");
    jdbc.update("DELETE FROM episode_passes WHERE episode_id IN (7101, 7102)");
    jdbc.update("DELETE FROM episode_images WHERE episode_id IN (7101, 7102)");
    jdbc.update("DELETE FROM episodes WHERE id IN (7101, 7102)");
    jdbc.update("DELETE FROM subscriptions WHERE webtoon_id = 102");
    jdbc.update("DELETE FROM daily_webtoon_views WHERE webtoon_id = 102");
    jdbc.update("UPDATE cookie_wallets SET balance = 0 WHERE user_id = 2003");
    jdbc.update("UPDATE webtoons SET subscriber_count = 0 WHERE id = 102");
    clock.reset();
    evictor.cancelPending();
    flushRedis();
    clearLocalCaches();
  }

  // 앱 메모리 앞단은 Redis를 비워도 남으므로 테스트 사이에 함께 비운다
  private void clearLocalCaches() {
    webtoonEpisodesCache.invalidateAllLocal();
    episodeImagesCache.invalidateAllLocal();
    weekdayWebtoonsCache.invalidateAllLocal();
  }

  private void flushRedis() {
    redis.execute(
        (org.springframework.data.redis.core.RedisCallback<Object>)
            connection -> {
              connection.serverCommands().flushAll();
              return null;
            });
  }

  private void insertEpisode(
      long id, int no, LocalDateTime openAt, LocalDateTime freeAt, int price) {
    jdbc.update(
        "INSERT INTO episodes (id, webtoon_id, episode_no, title, thumbnail_url, thumbnail_width,"
            + " thumbnail_height, open_at, free_at, price, created_at, updated_at) VALUES (?, 102, ?, ?,"
            + " 'https://img/t.jpg', 1, 1, ?, ?, ?, NOW(), NOW())",
        id,
        no,
        no + "화",
        openAt,
        freeAt,
        price);
    jdbc.update(
        "INSERT INTO episode_images (episode_id, seq, url, width, height) VALUES (?, 1, ?, 1, 1),"
            + " (?, 2, ?, 1, 1)",
        id,
        "https://img/" + no + "-a.jpg",
        id,
        "https://img/" + no + "-b.jpg");
  }

  private Statistics statistics() {
    return entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
  }

  private ResultActions detail(long userId) throws Exception {
    return mvc.perform(
        get("/api/v1/webtoons/102").param("order", "ASC").header("X-User-Id", userId));
  }

  private ResultActions view(int episodeNo) throws Exception {
    return mvc.perform(get("/api/v1/webtoons/102/episodes/" + episodeNo).header("X-User-Id", 2001));
  }

  private ResultActions list(String sort) throws Exception {
    return mvc.perform(
        get("/api/v1/webtoons")
            .param("weekday", "TUE")
            .param("sort", sort)
            .header("X-User-Id", 2001));
  }

  @Test
  @DisplayName("[#19-AC1] 캐시에 있으면 요일별 목록과 회차 보기는 작품·회차 정보를 DB에서 다시 읽지 않는다")
  void hitDoesNotTouchDb() throws Exception {
    Statistics stats = statistics();
    stats.clear();
    list("POPULAR").andExpect(status().isOk());
    long afterMiss = stats.getPrepareStatementCount();
    assertThat(afterMiss).isPositive();

    list("POPULAR").andExpect(status().isOk());
    list("UPDATE").andExpect(status().isOk());
    // 같은 캐시 값으로 정렬만 달리해 답하므로 DB 쿼리가 늘지 않는다
    assertThat(stats.getPrepareStatementCount()).isEqualTo(afterMiss);

    // 회차 보기: 조회수 쓰기만 매번 일어나고, 작품·회차·이미지 읽기는 첫 번째에만 있다
    clock.setTo(BASE.plusHours(2));
    stats.clear();
    view(11).andExpect(status().isOk());
    long first = stats.getPrepareStatementCount();
    stats.clear();
    view(11).andExpect(status().isOk());
    long second = stats.getPrepareStatementCount();
    stats.clear();
    view(11).andExpect(status().isOk());
    long third = stats.getPrepareStatementCount();
    assertThat(second).isLessThan(first);
    assertThat(third).isEqualTo(second);
    verify(loader, times(1)).loadWebtoonEpisodes(102L);
    verify(loader, times(1)).loadEpisodeImages(7101L);
  }

  @Test
  @DisplayName("[#19-AC2] 공개 전 회차는 캐시에 있어도 나오지 않고, 공개 시각이 지나면 캐시를 지우지 않아도 나온다")
  void unpublishedIsFilteredAtResponseTime() throws Exception {
    clock.setTo(BASE.plusMinutes(10).minusSeconds(1));
    detail(2001)
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.episodes.items[*].episodeNo").value(not(hasItem(12))))
        .andExpect(jsonPath("$.episodes.totalCount").value(2));
    view(12).andExpect(status().isNotFound());
    assertThat(redis.hasKey("webtoon-episodes:102")).isTrue();

    clock.setTo(BASE.plusMinutes(10));
    detail(2001)
        .andExpect(jsonPath("$.episodes.items[*].episodeNo").value(hasItem(12)))
        .andExpect(jsonPath("$.episodes.totalCount").value(3));
    view(12).andExpect(status().isOk());
    // 다음 회차에도 공개된 12화가 나온다
    clock.setTo(BASE.plusHours(1));
    view(11).andExpect(jsonPath("$.nextEpisodeNo").value(12));
    // 캐시는 그대로 두고 값만 다시 읽었다
    assertThat(redis.hasKey("webtoon-episodes:102")).isTrue();
    verify(loader, times(1)).loadWebtoonEpisodes(102L);
  }

  @Test
  @DisplayName("[#19-AC3] 무료·유료 전환과 오늘 업데이트는 캐시된 원본 시각으로 응답할 때 계산한다")
  void timeBasedFieldsAreComputedPerResponse() throws Exception {
    detail(2001).andExpect(jsonPath("$.episodes.items[1].access").value("PAID"));
    clock.setTo(BASE.plusHours(1));
    detail(2001).andExpect(jsonPath("$.episodes.items[1].access").value("FREE"));
    verify(loader, times(1)).loadWebtoonEpisodes(102L);

    // 12화가 공개되기 전에는 오늘 업데이트가 아니고, 공개된 뒤에는 요일 목록을 다시 채우지 않고도 오늘 업데이트
    clock.setTo(BASE);
    list("UPDATE")
        .andExpect(jsonPath("$.items[?(@.webtoonId==102)].updatedToday").value(contains(false)));
    clock.setTo(BASE.plusMinutes(10));
    list("UPDATE")
        .andExpect(jsonPath("$.items[?(@.webtoonId==102)].updatedToday").value(contains(true)));
    // 자정이 지나면 다시 아니다
    clock.setTo(BASE.toLocalDate().plusDays(1).atStartOfDay());
    list("UPDATE")
        .andExpect(jsonPath("$.items[?(@.webtoonId==102)].updatedToday").value(contains(false)));
    verify(loader, times(1)).loadWeekdayWebtoons(com.kwiyoon.nwebtoon.content.domain.Weekday.TUE);
  }

  @Test
  @DisplayName("[#19-AC4] 회차를 수정하면 커밋 직후 목록과 회차 보기에 바로 보인다")
  void updateIsVisibleRightAfterCommit() throws Exception {
    clock.setTo(BASE.plusHours(2));
    detail(2001).andExpect(jsonPath("$.episodes.items[1].title").value("11화"));
    view(11).andExpect(jsonPath("$.images.length()").value(2));
    list("POPULAR").andExpect(status().isOk());
    assertThat(redis.hasKey("webtoon-episodes:102")).isTrue();
    assertThat(redis.hasKey("episode-images:7101")).isTrue();
    assertThat(redis.hasKey("weekday-webtoons:TUE")).isTrue();

    mvc.perform(
            patch("/api/v1/webtoons/102/episodes/11")
                .header("X-User-Id", 9002)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "{\"title\":\"고친 제목\",\"images\":[{\"url\":\"https://img/new.jpg\",\"width\":5,\"height\":5}]}"))
        .andExpect(status().isOk());

    // 첫 Redis 삭제는 커밋 콜백 밖의 별도 스레드에서 이뤄지므로 잠시 기다린다
    await()
        .atMost(Duration.ofSeconds(5))
        .untilAsserted(() -> {
          assertThat(redis.hasKey("webtoon-episodes:102")).isFalse();
          assertThat(redis.hasKey("episode-images:7101")).isFalse();
          assertThat(redis.hasKey("weekday-webtoons:TUE")).isFalse();
        });
    await()
        .atMost(Duration.ofSeconds(3))
        .untilAsserted(
            () -> detail(2001).andExpect(jsonPath("$.episodes.items[1].title").value("고친 제목")));
    view(11)
        .andExpect(jsonPath("$.images.length()").value(1))
        .andExpect(jsonPath("$.images[0].url").value("https://img/new.jpg"));
  }

  @Test
  @DisplayName("[#19-AC4] 첫 삭제 직후 옛 값이 다시 채워져도 지연된 두 번째 삭제가 지운다")
  void delayedSecondDeleteRemovesStaleValue() throws Exception {
    clock.setTo(BASE.plusHours(2));
    detail(2001).andExpect(status().isOk());
    view(11).andExpect(status().isOk());

    mvc.perform(
            patch("/api/v1/webtoons/102/episodes/11")
                .header("X-User-Id", 9002)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "{\"title\":\"고친 제목\",\"images\":[{\"url\":\"https://img/new.jpg\",\"width\":5,\"height\":5}]}"))
        .andExpect(status().isOk());
    await()
        .atMost(Duration.ofSeconds(5))
        .untilAsserted(() -> {
          assertThat(redis.hasKey("webtoon-episodes:102")).isFalse();
          assertThat(redis.hasKey("episode-images:7101")).isFalse();
        });

    // 지우기 직전에 옛 값을 읽던 요청이 첫 삭제 뒤에 옛 값을 채운 상황
    redis.opsForValue().set("webtoon-episodes:102", "stale", Duration.ofSeconds(50));
    redis.opsForValue().set("episode-images:7101", "stale", Duration.ofSeconds(50));
    redis.opsForValue().set("weekday-webtoons:TUE", "stale", Duration.ofSeconds(50));
    assertThat(redis.hasKey("webtoon-episodes:102")).isTrue();

    await()
        .atMost(Duration.ofSeconds(5))
        .untilAsserted(() -> {
          assertThat(redis.hasKey("webtoon-episodes:102")).isFalse();
          assertThat(redis.hasKey("episode-images:7101")).isFalse();
          assertThat(redis.hasKey("weekday-webtoons:TUE")).isFalse();
        });
    detail(2001).andExpect(jsonPath("$.episodes.items[1].title").value("고친 제목"));
  }

  @Test
  @DisplayName("[#19-AC4] 제목만 수정하면 이미지 캐시는 지우지 않는다")
  void titleOnlyUpdateKeepsImageKey() throws Exception {
    clock.setTo(BASE.plusHours(2));
    detail(2001).andExpect(status().isOk());
    view(11).andExpect(status().isOk());
    assertThat(redis.hasKey("episode-images:7101")).isTrue();

    mvc.perform(
            patch("/api/v1/webtoons/102/episodes/11")
                .header("X-User-Id", 9002)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"title\":\"고친 제목\"}"))
        .andExpect(status().isOk());

    assertThat(redis.hasKey("webtoon-episodes:102")).isFalse();
    // 지연된 두 번째 삭제(400ms)가 지난 뒤에도 이미지 키는 그대로다
    Thread.sleep(1000);
    assertThat(redis.hasKey("episode-images:7101")).isTrue();
  }

  @Test
  @DisplayName("[#19-AC4] Redis 삭제가 오류로 실패하면 성공할 때까지 다시 시도해 지운다")
  void evictRetriesUntilRedisAnswers() throws Exception {
    clock.setTo(BASE.plusHours(2));
    detail(2001).andExpect(status().isOk());
    assertThat(redis.hasKey("webtoon-episodes:102")).isTrue();
    double before =
        meterRegistry
            .counter(
                "nwebtoon.cache.requests",
                "cache",
                "webtoon-episodes",
                "result",
                "evict_retry",
                "path",
                "request")
            .count();

    // 삭제가 세 번 연속 오류를 내다가 그 뒤부터 정상 동작한다
    RuntimeException down = new RuntimeException("redis down");
    doThrow(down)
        .doThrow(down)
        .doThrow(down)
        .doCallRealMethod()
        .when(spiedRedis)
        .delete("webtoon-episodes:102");

    mvc.perform(
            patch("/api/v1/webtoons/102/episodes/11")
                .header("X-User-Id", 9002)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"title\":\"고친 제목\"}"))
        .andExpect(status().isOk());

    // 첫 삭제는 실패해서 옛 값이 남아 있다
    assertThat(redis.hasKey("webtoon-episodes:102")).isTrue();
    await()
        .atMost(Duration.ofSeconds(5))
        .untilAsserted(() -> assertThat(redis.hasKey("webtoon-episodes:102")).isFalse());
    double after =
        meterRegistry
            .counter(
                "nwebtoon.cache.requests",
                "cache",
                "webtoon-episodes",
                "result",
                "evict_retry",
                "path",
                "request")
            .count();
    assertThat(after).isGreaterThan(before);
  }

  @Test
  @DisplayName("[#19-AC4] 모든 캐시의 Redis 만료 시간은 55초 이하다")
  void ttlsAreAtMost55Seconds() throws Exception {
    clock.setTo(BASE.plusHours(2));
    detail(2001).andExpect(status().isOk());
    view(11).andExpect(status().isOk());
    list("POPULAR").andExpect(status().isOk());
    for (String key :
        new String[] {"webtoon-episodes:102", "episode-images:7101", "weekday-webtoons:TUE"}) {
      Long ttl = redis.getExpire(key);
      assertThat(ttl).as(key).isPositive().isLessThanOrEqualTo(55L);
    }
  }

  @Test
  @DisplayName("[#19-AC5] 내 관심·내 구매·관심 등록자 수는 캐시와 상관없이 등록·구매 직후 회차 목록에 바로 보인다")
  void userStateIsFresh() throws Exception {
    detail(2003)
        .andExpect(jsonPath("$.webtoon.subscribedByMe").value(false))
        .andExpect(jsonPath("$.webtoon.subscriberCount").value(0))
        .andExpect(jsonPath("$.episodes.items[1].purchasedByMe").value(false));
    view(11).andExpect(status().isForbidden());

    mvc.perform(post("/api/v1/webtoons/102/subscriptions").header("X-User-Id", 2003))
        .andExpect(status().isOk());
    detail(2003)
        .andExpect(jsonPath("$.webtoon.subscribedByMe").value(true))
        .andExpect(jsonPath("$.webtoon.subscriberCount").value(1));

    mvc.perform(
            post("/api/v1/users/me/cookies/charges")
                .header("X-User-Id", 2003)
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"amount\":2}"))
        .andExpect(status().isOk());
    mvc.perform(post("/api/v1/webtoons/102/episodes/11/purchases").header("X-User-Id", 2003))
        .andExpect(status().isOk());
    detail(2003).andExpect(jsonPath("$.episodes.items[1].purchasedByMe").value(true));
    mvc.perform(get("/api/v1/webtoons/102/episodes/11").header("X-User-Id", 2003))
        .andExpect(status().isOk());
    // 작품·회차 정보는 계속 캐시에서 답했다
    verify(loader, times(1)).loadWebtoonEpisodes(102L);
  }

  @Test
  @DisplayName("[#19-AC6] 같은 작품·회차를 동시에 처음 조회해도 DB 읽기는 서버 안에서 한 번만 일어난다")
  void concurrentFirstRequestsHitDbOnce() throws Exception {
    clock.setTo(BASE.plusHours(2));
    int threads = 20;
    ExecutorService pool = Executors.newFixedThreadPool(threads);
    CountDownLatch go = new CountDownLatch(1);
    try {
      List<Future<?>> results = new ArrayList<>();
      for (int i = 0; i < threads; i++) {
        results.add(
            pool.submit(() -> {
              go.await();
              view(11).andExpect(status().isOk());
              return null;
            }));
      }
      go.countDown();
      for (Future<?> result : results) {
        result.get(20, TimeUnit.SECONDS);
      }
    } finally {
      pool.shutdownNow();
    }
    verify(loader, times(1)).loadWebtoonEpisodes(102L);
    verify(loader, times(1)).loadEpisodeImages(7101L);
  }

  @Test
  @DisplayName("[#19-AC4] 회차를 수정하면 Redis와 함께 이 서버의 앱 메모리 캐시도 지워진다")
  void updateAlsoClearsLocalLayer() throws Exception {
    clock.setTo(BASE.plusHours(2));
    detail(2001).andExpect(jsonPath("$.episodes.items[1].title").value("11화"));
    // 앱 메모리에 있는 값은 Redis만 지워서는 사라지지 않으므로, 이 서버의 앞단까지 지워졌는지 바로 확인한다
    mvc.perform(
            patch("/api/v1/webtoons/102/episodes/11")
                .header("X-User-Id", 9002)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"title\":\"고친 제목\"}"))
        .andExpect(status().isOk());
    // 5초 만료를 기다리지 않고 새 제목이 보여야 한다. Redis 삭제가 별도 스레드에서 끝난 뒤에는 앞단도 다시 지워진다
    await()
        .atMost(Duration.ofSeconds(3))
        .untilAsserted(
            () -> detail(2001).andExpect(jsonPath("$.episodes.items[1].title").value("고친 제목")));
  }

  @Test
  @DisplayName("[#19-AC7] Redis가 응답하지 않아도 모든 조회 API가 DB로 답한다")
  void answersFromDbWhenRedisIsDown() throws Exception {
    clock.setTo(BASE.plusHours(2));
    var docker = REDIS.getDockerClient();
    docker.pauseContainerCmd(REDIS.getContainerId()).exec();
    try {
      list("POPULAR")
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.items[?(@.webtoonId==102)].title").exists());
      detail(2001)
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.episodes.items[*].episodeNo").value(hasItem(11)));
      view(11).andExpect(status().isOk()).andExpect(jsonPath("$.images.length()").value(2));
    } finally {
      docker.unpauseContainerCmd(REDIS.getContainerId()).exec();
    }
  }
}
