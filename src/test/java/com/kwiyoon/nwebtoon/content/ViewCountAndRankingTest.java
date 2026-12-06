package com.kwiyoon.nwebtoon.content;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.kwiyoon.nwebtoon.TestcontainersConfiguration;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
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

/**
 * 조회수와 작품 랭킹. 샘플 데이터의 작품 101: 1~3화 무료, 4화 유료(독자 2002는 열람권 없음), 5화 미공개. 동시 요청을 다루므로 테스트 트랜잭션으로 감싸지
 * 않고 만든 조회수 행을 끝에 지운다.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ViewCountAndRankingTest {

  static final LocalDate PAST = LocalDate.of(2027, 2, 1);

  @Autowired MockMvc mvc;
  @Autowired JdbcTemplate jdbc;
  @Autowired Clock clock;
  @Autowired com.kwiyoon.nwebtoon.stat.service.DailyViewRowPreparer preparer;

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
  @DisplayName("[#14-AC1·AC2] 회차 보기가 200일 때만 오늘 조회수 +1, 403·404는 그대로. 응답 형식은 그대로")
  void countsOnlySuccessfulViews() throws Exception {
    mvc.perform(get("/api/v1/webtoons/101/episodes/1").header("X-User-Id", 2002))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.webtoonId").value(101))
        .andExpect(jsonPath("$.episodeNo").value(1))
        .andExpect(jsonPath("$.images").isArray());
    assertThat(todayViews(101)).isEqualTo(1);

    mvc.perform(get("/api/v1/webtoons/101/episodes/4").header("X-User-Id", 2002))
        .andExpect(status().isForbidden());
    mvc.perform(get("/api/v1/webtoons/101/episodes/5").header("X-User-Id", 2002))
        .andExpect(status().isNotFound());
    mvc.perform(get("/api/v1/webtoons/101/episodes/999").header("X-User-Id", 2002))
        .andExpect(status().isNotFound());
    assertThat(todayViews(101)).isEqualTo(1);
  }

  @Test
  @DisplayName("[#14-AC3] 같은 작품에 회차 보기 100건이 동시에 와도 조회수가 정확히 +100")
  void concurrentViews() throws Exception {
    CountDownLatch start = new CountDownLatch(1);
    ExecutorService pool = Executors.newFixedThreadPool(20);
    List<Future<Integer>> results = new ArrayList<>();
    for (int i = 0; i < 100; i++) {
      results.add(
          pool.submit(() -> {
            start.await();
            return mvc.perform(get("/api/v1/webtoons/101/episodes/2").header("X-User-Id", 2002))
                .andReturn()
                .getResponse()
                .getStatus();
          }));
    }
    start.countDown();
    for (var r : results) {
      assertThat(r.get(60, TimeUnit.SECONDS)).isEqualTo(200);
    }
    pool.shutdown();
    assertThat(todayViews(101)).isEqualTo(100);
  }

  @Test
  @DisplayName("[#14-AC4] 조회수는 (날짜, 작품)마다 한 행")
  void oneRowPerDateAndWebtoon() {
    assertThat(
            jdbc.queryForList(
                "SELECT column_name FROM information_schema.key_column_usage"
                    + " WHERE table_schema = DATABASE() AND table_name = 'daily_webtoon_views'"
                    + " AND constraint_name = 'PRIMARY' ORDER BY ordinal_position",
                String.class))
        .containsExactly("view_date", "webtoon_id");
  }

  @Test
  @DisplayName("[#14-AC5] 그날 조회수 내림차순으로 순위·작품 번호·제목·썸네일·조회수")
  void rankingOrder() throws Exception {
    jdbc.update(
        "INSERT INTO daily_webtoon_views (view_date, webtoon_id, view_count) VALUES (?, 101, 5), (?, 102, 9)",
        PAST,
        PAST);
    mvc.perform(get("/api/v1/webtoons/rankings?date=2027-02-01").header("X-User-Id", 2001))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.date").value("2027-02-01"))
        .andExpect(jsonPath("$.items[*].webtoonId").value(contains(102, 101)))
        .andExpect(jsonPath("$.items[*].rank").value(contains(1, 2)))
        .andExpect(jsonPath("$.items[*].viewCount").value(contains(9, 5)))
        .andExpect(jsonPath("$.items[0].title").value("푸른 정원"))
        .andExpect(jsonPath("$.items[0].thumbnail.url").exists());
    mvc.perform(get("/api/v1/webtoons/rankings?date=2027-02-01&limit=1").header("X-User-Id", 2001))
        .andExpect(jsonPath("$.items", hasSize(1)))
        .andExpect(jsonPath("$.items[0].webtoonId").value(102));
  }

  @Test
  @DisplayName("[#14-AC6] date 생략은 오늘, limit 0은 400")
  void defaults() throws Exception {
    mvc.perform(get("/api/v1/webtoons/101/episodes/1").header("X-User-Id", 2002));
    mvc.perform(get("/api/v1/webtoons/rankings").header("X-User-Id", 2001))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.date").value(LocalDate.now(clock).toString()))
        .andExpect(jsonPath("$.items[0].webtoonId").value(101))
        .andExpect(jsonPath("$.items[0].viewCount").value(1));
    mvc.perform(get("/api/v1/webtoons/rankings?limit=0").header("X-User-Id", 2001))
        .andExpect(status().isBadRequest());
  }

  @Test
  @DisplayName("[#14-AC7] 조회수가 없는 날짜는 빈 목록")
  void emptyDate() throws Exception {
    mvc.perform(get("/api/v1/webtoons/rankings?date=2027-03-01").header("X-User-Id", 2001))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items", hasSize(0)));
  }

  @Test
  @DisplayName("[#21-AC5] 그날 모든 작품의 행을 0으로 미리 만들고, 여러 번 만들어도 중복되지 않는다")
  void prepareRowsIsIdempotent() {
    preparer.prepare(PAST);
    preparer.prepare(PAST);

    Long webtoons = jdbc.queryForObject("SELECT COUNT(*) FROM webtoons", Long.class);
    assertThat(
            jdbc.queryForObject(
                "SELECT COUNT(*) FROM daily_webtoon_views WHERE view_date = ? AND view_count = 0",
                Long.class,
                PAST))
        .isEqualTo(webtoons);
  }

  @Test
  @DisplayName("[#21-AC6] 미리 만든 0 행은 랭킹에 나오지 않는다")
  void rankingSkipsZeroRows() throws Exception {
    preparer.prepare(PAST);
    jdbc.update(
        "UPDATE daily_webtoon_views SET view_count = 5 WHERE view_date = ? AND webtoon_id = 101",
        PAST);
    mvc.perform(get("/api/v1/webtoons/rankings?date=2027-02-01").header("X-User-Id", 2001))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items", hasSize(1)))
        .andExpect(jsonPath("$.items[0].webtoonId").value(101));
  }
}
