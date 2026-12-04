package com.kwiyoon.nwebtoon.content;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.kwiyoon.nwebtoon.TestcontainersConfiguration;
import com.kwiyoon.nwebtoon.content.cache.ContentCacheWarmer;
import com.kwiyoon.nwebtoon.content.cache.EpisodeImagesCache;
import com.kwiyoon.nwebtoon.content.cache.WebtoonEpisodesCache;
import com.kwiyoon.nwebtoon.content.cache.WeekdayWebtoonsCache;
import com.kwiyoon.nwebtoon.support.MutableClock;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.LocalDateTime;
import java.util.concurrent.TimeUnit;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.GenericContainer;

/**
 * 공개 전 캐시 미리 채우기. 작품 102(화요일)에 공개 3분 전 회차(7201, 13화)와 공개 1시간 전 회차(7202, 14화)를 넣고, 미리 채우기가 앞의 것만 채우며
 * 공개 시각 전에는 응답에 나오지 않는지 본다.
 */
@Import({TestcontainersConfiguration.class, CacheWarmupTest.ClockConfig.class})
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = {"nwebtoon.cache.enabled=true", "nwebtoon.cache.warmup.lead=5m"})
class CacheWarmupTest {

  // 2027-03-02는 화요일
  static final LocalDateTime BASE = LocalDateTime.of(2027, 3, 2, 22, 56, 0);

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
  @Autowired MeterRegistry meterRegistry;
  @Autowired ContentCacheWarmer warmer;
  @Autowired WebtoonEpisodesCache webtoonEpisodesCache;
  @Autowired EpisodeImagesCache episodeImagesCache;
  @Autowired WeekdayWebtoonsCache weekdayWebtoonsCache;

  @BeforeEach
  void setUp() {
    flushRedis();
    clearLocalCaches();
    clock.setTo(BASE);
    insertEpisode(7201, 13, BASE.plusMinutes(3));
    insertEpisode(7202, 14, BASE.plusHours(1));
  }

  @AfterEach
  void tearDown() {
    jdbc.update("DELETE FROM episode_images WHERE episode_id IN (7201, 7202)");
    jdbc.update("DELETE FROM episodes WHERE id IN (7201, 7202)");
    clock.reset();
    flushRedis();
    clearLocalCaches();
  }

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

  private void insertEpisode(long id, int no, LocalDateTime openAt) {
    jdbc.update(
        "INSERT INTO episodes (id, webtoon_id, episode_no, title, thumbnail_url, thumbnail_width,"
            + " thumbnail_height, open_at, free_at, price, created_at, updated_at) VALUES (?, 102, ?, ?,"
            + " 'https://img/t.jpg', 1, 1, ?, ?, 0, NOW(), NOW())",
        id,
        no,
        no + "화",
        openAt,
        openAt);
    jdbc.update(
        "INSERT INTO episode_images (episode_id, seq, url, width, height) VALUES (?, 1, ?, 1, 1)",
        id,
        "https://img/" + no + "-a.jpg");
  }

  @Test
  @DisplayName("[#19-AC6] 공개 임박 회차의 요일 목록·작품 회차 목록·이미지 캐시를 미리 채우고, 먼 회차는 채우지 않는다")
  void warmsKeysOfEpisodeOpeningSoon() {
    assertThat(redis.hasKey("episode-images:7201")).isFalse();

    ContentCacheWarmer.Result result = warmer.warmUp();

    assertThat(result.episodes()).isEqualTo(1);
    assertThat(redis.hasKey("weekday-webtoons:TUE")).isTrue();
    assertThat(redis.hasKey("webtoon-episodes:102")).isTrue();
    assertThat(redis.hasKey("episode-images:7201")).isTrue();
    // 공개가 1시간 뒤인 회차는 아직 범위 밖이다
    assertThat(redis.hasKey("episode-images:7202")).isFalse();
  }

  @Test
  @DisplayName("[#19-AC6] 미리 채워도 공개 시각 전에는 응답에 나오지 않고, 시각이 지나면 나온다")
  void warmedEpisodeIsHiddenUntilOpen() throws Exception {
    warmer.warmUp();

    mvc.perform(get("/api/v1/webtoons/102/episodes/13").header("X-User-Id", 2001))
        .andExpect(status().isNotFound());
    mvc.perform(get("/api/v1/webtoons/102").param("order", "ASC").header("X-User-Id", 2001))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.episodes.items[*].episodeNo").value(not(hasItem(13))));

    clock.setTo(BASE.plusMinutes(3));
    mvc.perform(get("/api/v1/webtoons/102/episodes/13").header("X-User-Id", 2001))
        .andExpect(status().isOk());
  }

  @Test
  @DisplayName("[#19-AC6] 같은 키를 다시 채우려 해도 이미 있으면 그대로다 (두 번 돌려도 결과가 같다)")
  void warmUpIsIdempotent() {
    ContentCacheWarmer.Result first = warmer.warmUp();
    ContentCacheWarmer.Result second = warmer.warmUp();

    assertThat(second).isEqualTo(first);
    assertThat(redis.hasKey("episode-images:7201")).isTrue();
  }

  @Test
  @DisplayName("[#19-AC6] 20초 뒤 공개되는 회차는 키가 이미 있어도 다시 읽어, 세 키 모두 공개까지 남은 시간보다 오래 남는다")
  void imminentEpisodeKeysOutliveOpenTime() {
    insertEpisode(7203, 15, BASE.plusSeconds(20));
    try {
      warmer.warmUp();
      // 첫 채우기 뒤 만료가 임박한 상태로 만든다 (예전 키가 곧 사라지는 경우)
      for (String key :
          new String[] {"weekday-webtoons:TUE", "webtoon-episodes:102", "episode-images:7203"}) {
        redis.expire(key, 3, TimeUnit.SECONDS);
      }

      warmer.warmUp();

      long openInMillis = 20_000;
      for (String key :
          new String[] {"weekday-webtoons:TUE", "webtoon-episodes:102", "episode-images:7203"}) {
        Long ttl = redis.getExpire(key, TimeUnit.MILLISECONDS);
        assertThat(ttl).as(key).isNotNull().isGreaterThan(openInMillis);
        // 지터 상한 55초를 넘지 않는다
        assertThat(ttl).as(key).isLessThanOrEqualTo(55_000);
      }
    } finally {
      jdbc.update("DELETE FROM episode_images WHERE episode_id = 7203");
      jdbc.update("DELETE FROM episodes WHERE id = 7203");
    }
  }

  @Test
  @DisplayName("[#19-AC6] 3분 뒤 공개되는 회차는 이미 있는 키를 다시 읽지 않는다")
  void distantEpisodeKeyIsNotReloaded() {
    warmer.warmUp();
    redis.expire("episode-images:7201", 3, TimeUnit.SECONDS);
    // 앞단에 남은 값 때문에 건너뛴 것이 아니도록 앞단을 비운다
    clearLocalCaches();

    warmer.warmUp();

    assertThat(redis.getExpire("episode-images:7201", TimeUnit.MILLISECONDS))
        .isLessThanOrEqualTo(3_000);
  }

  @Test
  @DisplayName("[#19] 미리 채우기는 앞단 적중·미스 지표를 올리지 않는다")
  void warmUpDoesNotCountLocalGets() {
    double before = localGets();

    warmer.warmUp();

    assertThat(localGets()).isEqualTo(before);
  }

  private double localGets() {
    return meterRegistry.find("cache.gets").functionCounters().stream()
        .mapToDouble(c -> c.count())
        .sum();
  }
}
