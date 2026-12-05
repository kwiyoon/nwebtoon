package com.kwiyoon.nwebtoon.common.cache;

import io.lettuce.core.ClientOptions;
import org.springframework.boot.data.redis.autoconfigure.LettuceClientOptionsBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Redis가 끊긴 동안 명령이 메모리에 쌓이지 않게 Lettuce 설정을 조인다.
 *
 * <p>기본값은 끊긴 동안에도 명령을 받아 크기 제한 없는 대기열에 쌓아 두었다가 다시 붙으면 한꺼번에 보낸다. 부하 테스트에서 Redis를 2분 멈췄다 살리자 수십 KB짜리
 * 캐시 값 저장 명령이 대기열에 쌓여 힙(256MB)이 차 OutOfMemoryError가 났다. 끊긴 동안에는 명령을 바로 거절해 DB로 대신 답하게 하고, 대기열 크기도
 * 제한한다. 자동 재연결은 그대로 둔다.
 */
@Configuration(proxyBeanMethods = false)
public class RedisClientOptionsConfig {

  /** 연결마다 대기열에 둘 수 있는 명령 수의 상한 */
  static final int REQUEST_QUEUE_SIZE = 1_000;

  @Bean
  LettuceClientOptionsBuilderCustomizer redisClientOptionsCustomizer() {
    return (ClientOptions.Builder builder) ->
        builder
            .autoReconnect(true)
            .disconnectedBehavior(ClientOptions.DisconnectedBehavior.REJECT_COMMANDS)
            .requestQueueSize(REQUEST_QUEUE_SIZE);
  }
}
