package com.kwiyoon.nwebtoon.content;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.kwiyoon.nwebtoon.TestcontainersConfiguration;
import io.lettuce.core.ClientOptions;
import io.lettuce.core.cluster.ClusterClientOptions;
import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.connection.lettuce.LettuceClientConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.GenericContainer;

/**
 * Redis 연결이 끊긴 동안(멈춘 게 아니라 아예 내려간 상태)에도 조회 API가 DB로 답하고, Redis 명령이 대기열에 쌓이지 않고 바로 실패하는지 확인한다. 이
 * 클래스만의 Redis를 띄워 내리므로 다른 캐시 테스트에 영향을 주지 않는다.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "nwebtoon.cache.enabled=true")
class ReadCacheRedisDownTest {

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
  @Autowired StringRedisTemplate redis;
  @Autowired LettuceConnectionFactory connectionFactory;

  @Test
  @DisplayName("[#19-AC7] Redis 연결이 끊겨도 조회 API는 DB로 답하고, Redis 명령은 쌓이지 않고 바로 실패한다")
  void failsFastAndAnswersFromDbWhileRedisIsDisconnected() throws Exception {
    // 끊긴 동안 명령을 거절하고 대기열 크기를 제한하는 설정이 적용돼 있다
    LettuceClientConfiguration clientConfig = connectionFactory.getClientConfiguration();
    ClientOptions options = clientConfig.getClientOptions().orElseThrow();
    assertThat(options.getDisconnectedBehavior())
        .isEqualTo(ClientOptions.DisconnectedBehavior.REJECT_COMMANDS);
    assertThat(options.getRequestQueueSize()).isEqualTo(1_000);
    assertThat(options.isAutoReconnect()).isTrue();
    assertThat(options).isNotInstanceOf(ClusterClientOptions.class);

    // 연결을 한 번 맺어 둔 뒤 Redis를 내린다
    redis.opsForValue().set("ac7:probe", "x");
    REDIS.getDockerClient().stopContainerCmd(REDIS.getContainerId()).exec();
    awaitDisconnected();

    // 요청을 많이 보내도 모두 DB로 답한다
    for (int i = 0; i < 100; i++) {
      mvc.perform(
              get("/api/v1/webtoons")
                  .param("weekday", "TUE")
                  .param("sort", "POPULAR")
                  .header("X-User-Id", 2001))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.items[?(@.webtoonId==102)].title").exists());
    }

    // 끊긴 동안 Redis 명령은 시간 제한(100ms)을 기다리지 않고 바로 실패한다
    long start = System.nanoTime();
    for (int i = 0; i < 200; i++) {
      assertThatThrownBy(() -> redis.opsForValue().set("ac7:k", "v".repeat(10_000)))
          .isInstanceOf(RuntimeException.class);
    }
    assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(1));
  }

  // 끊김이 감지돼 명령이 바로 거절될 때까지 기다린다
  private void awaitDisconnected() throws InterruptedException {
    long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
    while (System.nanoTime() < deadline) {
      try {
        redis.opsForValue().get("ac7:probe");
      } catch (RuntimeException e) {
        return;
      }
      Thread.sleep(50);
    }
    throw new AssertionError("Redis 연결이 끊긴 것으로 감지되지 않았다");
  }
}
