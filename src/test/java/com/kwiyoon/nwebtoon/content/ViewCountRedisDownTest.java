package com.kwiyoon.nwebtoon.content;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.kwiyoon.nwebtoon.TestcontainersConfiguration;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/** Redis가 없는 상태에서 스트림을 켠 경우. 아무도 듣지 않는 포트로 연결해 Redis 장애를 흉내 낸다. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest(
    properties = {
      "nwebtoon.view-count.stream.enabled=true",
      "nwebtoon.view-count.fallback.flush-interval=300ms",
      "spring.data.redis.host=127.0.0.1",
      "spring.data.redis.port=1"
    })
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ViewCountRedisDownTest {

  @Autowired MockMvc mvc;
  @Autowired JdbcTemplate jdbc;
  @Autowired Clock clock;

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

  @Test
  @DisplayName("[#21-AC1·AC2] Redis에 보내지 못해도 회차 보기는 성공하고, 앱 메모리에 모은 조회수가 5초 안에 DB에 반영된다")
  void redisDownStillCounts() throws Exception {
    for (int i = 0; i < 5; i++) {
      mvc.perform(get("/api/v1/webtoons/101/episodes/1").header("X-User-Id", 2002))
          .andExpect(status().isOk());
    }
    long end = System.nanoTime() + 5_000_000_000L;
    while (todayViews(101) < 5 && System.nanoTime() < end) {
      Thread.sleep(100);
    }
    assertThat(todayViews(101)).isEqualTo(5);
  }
}
