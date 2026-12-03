package com.kwiyoon.nwebtoon.content;

import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.kwiyoon.nwebtoon.TestcontainersConfiguration;
import com.kwiyoon.nwebtoon.support.MutableClock;
import java.time.LocalDateTime;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

/**
 * 시각 경계 테스트. 시계를 고정해 공개 시각·무료 전환 시각·오늘 업데이트의 경계를 1초 단위로 확인한다.
 *
 * <p>6화: 공개 2027-01-04 23:00:00, 무료 전환 2027-01-11 23:00:00, 가격 2.
 */
@Import({TestcontainersConfiguration.class, WebtoonTimeBoundaryTest.FixedClockConfig.class})
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class WebtoonTimeBoundaryTest {

  private static final LocalDateTime OPEN = LocalDateTime.of(2027, 1, 4, 23, 0, 0);
  private static final LocalDateTime FREE = LocalDateTime.of(2027, 1, 11, 23, 0, 0);

  @TestConfiguration
  static class FixedClockConfig {
    @Bean
    @Primary
    MutableClock mutableClock() {
      return new MutableClock();
    }
  }

  @Autowired MockMvc mvc;
  @Autowired JdbcTemplate jdbc;
  @Autowired MutableClock clock;

  @BeforeEach
  void insertEpisode6() {
    jdbc.update(
        "INSERT INTO episodes (id, webtoon_id, episode_no, title, thumbnail_url, thumbnail_width,"
            + " thumbnail_height, open_at, free_at, price, created_at, updated_at)"
            + " VALUES (1006, 101, 6, '6화', 'u', 1, 1, ?, ?, 2, NOW(), NOW())",
        OPEN,
        FREE);
  }

  @AfterEach
  void resetClock() {
    clock.reset();
  }

  @Test
  @DisplayName("[#4-AC5] 공개 1초 전에는 목록·회차 보기 모두 없고, 공개 시각 정각부터 보인다")
  void openBoundary() throws Exception {
    clock.setTo(OPEN.minusSeconds(1));
    mvc.perform(get("/api/v1/webtoons/101").header("X-User-Id", 2001))
        .andExpect(jsonPath("$.episodes.items[*].episodeNo").value(not(hasItem(6))));
    mvc.perform(get("/api/v1/webtoons/101/episodes/6").header("X-User-Id", 2001))
        .andExpect(status().isNotFound());

    clock.setTo(OPEN);
    mvc.perform(get("/api/v1/webtoons/101").header("X-User-Id", 2001))
        .andExpect(jsonPath("$.episodes.items[0].episodeNo").value(6));
    mvc.perform(get("/api/v1/webtoons/101/episodes/6").header("X-User-Id", 2001))
        .andExpect(status().isForbidden());
  }

  @Test
  @DisplayName("[#4-AC13·AC17] 무료 전환 1초 전에는 PAID, 무료 전환 시각 정각부터 FREE")
  void freeBoundary() throws Exception {
    clock.setTo(FREE.minusSeconds(1));
    mvc.perform(get("/api/v1/webtoons/101").header("X-User-Id", 2002))
        .andExpect(jsonPath("$.episodes.items[0].access").value("PAID"));
    mvc.perform(get("/api/v1/webtoons/101/episodes/6").header("X-User-Id", 2002))
        .andExpect(status().isForbidden());

    clock.setTo(FREE);
    mvc.perform(get("/api/v1/webtoons/101").header("X-User-Id", 2002))
        .andExpect(jsonPath("$.episodes.items[0].access").value("FREE"));
    mvc.perform(get("/api/v1/webtoons/101/episodes/6").header("X-User-Id", 2002))
        .andExpect(status().isOk());
  }

  @Test
  @DisplayName("[#4-AC9] 요청 처리 중 시계를 다시 읽는 사이 자정이 지나도 오늘 업데이트 기준이 어긋나지 않는다")
  void updatedTodayAcrossMidnight() throws Exception {
    clock.tickThrough(
        LocalDateTime.of(2027, 1, 4, 23, 59, 59), LocalDateTime.of(2027, 1, 5, 0, 0, 0));
    mvc.perform(get("/api/v1/webtoons?weekday=MON").header("X-User-Id", 2001))
        .andExpect(jsonPath("$.items[0].updatedToday").value(true));
  }

  @Test
  @DisplayName("[#4-AC9] 오늘 업데이트: 공개 당일이면 true, 자정이 지나 다음 날이면 false")
  void updatedTodayBoundary() throws Exception {
    clock.setTo(OPEN);
    mvc.perform(get("/api/v1/webtoons?weekday=MON").header("X-User-Id", 2001))
        .andExpect(jsonPath("$.items[0].updatedToday").value(true));

    clock.setTo(LocalDateTime.of(2027, 1, 5, 0, 0, 0));
    mvc.perform(get("/api/v1/webtoons?weekday=MON").header("X-User-Id", 2001))
        .andExpect(jsonPath("$.items[0].updatedToday").value(false));
  }
}
