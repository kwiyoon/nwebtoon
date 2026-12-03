package com.kwiyoon.nwebtoon.common.time;

import java.time.Clock;
import java.time.ZoneId;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 현재 시각을 한곳에서 제공한다. 테스트에서 시각을 고정할 수 있게 Clock을 빈으로 둔다. */
@Configuration
public class TimeConfig {

  public static final ZoneId ZONE = ZoneId.of("Asia/Seoul");

  @Bean
  public Clock clock() {
    return Clock.system(ZONE);
  }
}
