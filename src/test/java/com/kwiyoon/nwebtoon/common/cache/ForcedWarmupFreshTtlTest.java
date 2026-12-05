package com.kwiyoon.nwebtoon.common.cache;

import static org.assertj.core.api.Assertions.assertThat;

import com.github.benmanes.caffeine.cache.Ticker;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.testcontainers.containers.GenericContainer;
import tools.jackson.databind.json.JsonMapper;

/**
 * 공개 임박 키를 강제로 미리 채울 때, 같은 키를 이미 불러오는 독자 요청(Redis 적중일 수 있다)에 붙지 않고 직접 DB에서 읽어 Redis 만료 시간을 새로 잡는지
 * 본다. 실제 Redis에 이어 붙이고, 독자의 불러오기는 래치로 붙잡아 둔다.
 */
class ForcedWarmupFreshTtlTest {

  private static final String CACHE = "test-cache";

  private static GenericContainer<?> redisContainer;
  private static LettuceConnectionFactory connectionFactory;
  private static StringRedisTemplate redis;

  @BeforeAll
  static void startRedis() {
    redisContainer = new GenericContainer<>("redis:7.4").withExposedPorts(6379);
    redisContainer.start();
    connectionFactory =
        new LettuceConnectionFactory(
            new RedisStandaloneConfiguration(
                redisContainer.getHost(), redisContainer.getMappedPort(6379)));
    connectionFactory.afterPropertiesSet();
    redis = new StringRedisTemplate(connectionFactory);
    redis.afterPropertiesSet();
  }

  @AfterAll
  static void stopRedis() {
    connectionFactory.destroy();
    redisContainer.stop();
  }

  @Test
  @DisplayName("[#19-AC6] 강제 미리 채우기는 진행 중인 독자 불러오기에 붙지 않고 Redis 만료 시간을 새로 잡는다")
  void forcedWarmupDoesNotJoinInFlightReaderLoad() throws Exception {
    // 곧 사라질 값이 이미 Redis에 있다 (독자가 읽으면 적중이라 만료 시간이 그대로다)
    redis.opsForValue().set(CACHE + ":1", "\"old\"", Duration.ofSeconds(5));

    RedisCacheClient client =
        new RedisCacheClient(
            redis, JsonMapper.builder().build(), new SimpleMeterRegistry(), true, true);
    CountDownLatch readerEntered = new CountDownLatch(1);
    CountDownLatch releaseReader = new CountDownLatch(1);
    AtomicInteger dbLoads = new AtomicInteger();

    TwoLevelCache<Long, String> cache =
        new TwoLevelCache<>(
            true,
            (key, path) -> {
              if (path == LoadPath.REQUEST) {
                // 독자의 불러오기를 붙잡아 둔다
                readerEntered.countDown();
                try {
                  releaseReader.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                  Thread.currentThread().interrupt();
                }
              }
              return client.get(
                  CACHE,
                  String.valueOf(key),
                  String.class,
                  Duration.ofSeconds(50),
                  path,
                  () -> {
                    dbLoads.incrementAndGet();
                    return "db-" + key;
                  });
            },
            100,
            Duration.ofSeconds(30),
            Duration.ofSeconds(60),
            Runnable::run,
            Ticker.systemTicker());

    ExecutorService pool = Executors.newFixedThreadPool(2);
    try {
      Future<String> reader = pool.submit(() -> cache.get(1L));
      assertThat(readerEntered.await(5, TimeUnit.SECONDS)).isTrue();

      // 독자의 불러오기가 붙잡혀 있는 동안에도 강제 미리 채우기가 Redis 만료 시간을 새로 잡아야 한다.
      // 지터가 45~55초라 읽는 사이 흐른 시간을 감안해 44초 이상이면 새로 잡힌 것으로 본다. (앞단에 넣는 마지막 단계는 같은 키의 독자 불러오기가 끝나야
      // 진행되므로 여기서는 Redis만 본다)
      Future<?> warmup = pool.submit(() -> cache.warm(1L, true));
      long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
      Long ttl = redis.getExpire(CACHE + ":1", TimeUnit.SECONDS);
      while (ttl != null && ttl < 44 && System.nanoTime() < deadline) {
        Thread.sleep(20);
        ttl = redis.getExpire(CACHE + ":1", TimeUnit.SECONDS);
      }
      assertThat(ttl).isGreaterThanOrEqualTo(44);

      releaseReader.countDown();
      warmup.get(5, TimeUnit.SECONDS);
      reader.get(5, TimeUnit.SECONDS);
      assertThat(dbLoads.get()).isEqualTo(1);
    } finally {
      releaseReader.countDown();
      pool.shutdownNow();
    }
  }

  @Test
  @DisplayName("[#19-AC6] 강제 미리 채우기는 한 키의 불러오기가 붙잡혀 있어도 뒤 키의 Redis 만료 시간을 새로 잡는다")
  void forcedWarmupDoesNotDelayLaterKeys() throws Exception {
    redis.opsForValue().set(CACHE + ":11", "\"old\"", Duration.ofSeconds(5));
    redis.opsForValue().set(CACHE + ":12", "\"old\"", Duration.ofSeconds(5));

    RedisCacheClient client =
        new RedisCacheClient(
            redis, JsonMapper.builder().build(), new SimpleMeterRegistry(), true, true);
    CountDownLatch readerEntered = new CountDownLatch(1);
    CountDownLatch releaseReader = new CountDownLatch(1);

    TwoLevelCache<Long, String> cache =
        new TwoLevelCache<>(
            true,
            (key, path) -> {
              if (path == LoadPath.REQUEST && key == 11L) {
                // 키 A의 독자 불러오기만 붙잡아 둔다
                readerEntered.countDown();
                try {
                  releaseReader.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                  Thread.currentThread().interrupt();
                }
              }
              return client.get(
                  CACHE,
                  String.valueOf(key),
                  String.class,
                  Duration.ofSeconds(50),
                  path,
                  () -> "db-" + key);
            },
            100,
            Duration.ofSeconds(30),
            Duration.ofSeconds(60),
            Runnable::run,
            Ticker.systemTicker());

    ExecutorService pool = Executors.newFixedThreadPool(2);
    try {
      Future<String> reader = pool.submit(() -> cache.get(11L));
      assertThat(readerEntered.await(5, TimeUnit.SECONDS)).isTrue();

      // 한 스레드가 A, B 순서로 강제 미리 채운다. A의 앞단 갱신에서 기다리면 B가 늦어진다
      Future<?> warmup =
          pool.submit(() -> {
            cache.warm(11L, true);
            cache.warm(12L, true);
          });
      long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
      Long ttl = redis.getExpire(CACHE + ":12", TimeUnit.SECONDS);
      while (ttl != null && ttl < 44 && System.nanoTime() < deadline) {
        Thread.sleep(20);
        ttl = redis.getExpire(CACHE + ":12", TimeUnit.SECONDS);
      }
      // A의 불러오기가 아직 붙잡혀 있는데 B의 만료 시간은 이미 새로 잡혔다
      assertThat(readerEntered.getCount()).isZero();
      assertThat(reader.isDone()).isFalse();
      assertThat(ttl).isGreaterThanOrEqualTo(44);

      releaseReader.countDown();
      warmup.get(5, TimeUnit.SECONDS);
      reader.get(5, TimeUnit.SECONDS);
    } finally {
      releaseReader.countDown();
      pool.shutdownNow();
    }
  }
}
