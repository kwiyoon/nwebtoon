package com.kwiyoon.nwebtoon.common.time;

import java.time.Clock;
import java.time.ZoneId;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 현재 시각을 한곳에서 제공한다. 테스트에서 시각을 고정할 수 있게 Clock을 빈으로 둔다.
 *
 * <p>밀리초 단위로만 움직인다. DB는 마이크로초까지 저장하는데 나노초 시각을 넘기면 드라이버가 반올림해, 공개 시각보다 아주 조금 이른 요청이 "정각"으로 올라가 공개 전
 * 회차가 보일 수 있기 때문이다.
 */
@Configuration
public class TimeConfig {

  public static final ZoneId ZONE = ZoneId.of("Asia/Seoul");

  @Bean
  public Clock clock() {
    return Clock.tickMillis(ZONE);
  }
}
