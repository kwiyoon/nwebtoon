package com.kwiyoon.nwebtoon.content;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.kwiyoon.nwebtoon.TestcontainersConfiguration;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * 작품의 관심 등록자 수 칸. 동시 요청을 다루므로 테스트 트랜잭션으로 감싸지 않고, 작품 102(화요일)에 만든 관심 행·사용자를 끝에 지운 뒤 칸을 실제 행 수에 맞춘다.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class SubscriberCountTest {

  static final String URL = "/api/v1/webtoons/102/subscriptions";

  @Autowired MockMvc mvc;
  @Autowired JdbcTemplate jdbc;

  @AfterEach
  void tearDown() {
    jdbc.update("DELETE FROM subscriptions WHERE webtoon_id = 102");
    jdbc.update("DELETE FROM users WHERE id BETWEEN 3001 AND 3020");
    jdbc.update(
        "UPDATE webtoons SET subscriber_count ="
            + " (SELECT COUNT(*) FROM subscriptions WHERE webtoon_id = 102) WHERE id = 102");
  }

  private long column() {
    return jdbc.queryForObject("SELECT subscriber_count FROM webtoons WHERE id = 102", Long.class);
  }

  private long rows() {
    return jdbc.queryForObject(
        "SELECT COUNT(*) FROM subscriptions WHERE webtoon_id = 102", Long.class);
  }

  @Test
  @DisplayName("[#13-AC1] 모든 작품의 관심 등록자 수 칸은 실제 관심 행 수와 같다")
  void columnMatchesRows() {
    assertThat(
            jdbc.queryForObject(
                "SELECT COUNT(*) FROM webtoons w WHERE w.subscriber_count <>"
                    + " (SELECT COUNT(*) FROM subscriptions s WHERE s.webtoon_id = w.id)",
                Integer.class))
        .isZero();
  }

  @Test
  @DisplayName("[#13-AC2] 요일별 목록·작품 상세·관심 응답은 관심 행을 세지 않고 칸을 읽는다")
  void readsColumn() throws Exception {
    // 관심 행은 0개인데 칸만 777로 두면, 칸을 읽을 때만 777이 나온다
    jdbc.update("UPDATE webtoons SET subscriber_count = 777 WHERE id = 102");
    mvc.perform(get("/api/v1/webtoons?weekday=TUE").header("X-User-Id", 2001))
        .andExpect(jsonPath("$.items[?(@.webtoonId == 102)].subscriberCount").value(contains(777)));
    mvc.perform(get("/api/v1/webtoons/102").header("X-User-Id", 2001))
        .andExpect(jsonPath("$.webtoon.subscriberCount").value(777));
    mvc.perform(post(URL).header("X-User-Id", 2001))
        .andExpect(jsonPath("$.subscriberCount").value(778));
    mvc.perform(delete(URL).header("X-User-Id", 2001))
        .andExpect(jsonPath("$.subscriberCount").value(777));
  }

  @Test
  @DisplayName("[#13-AC3] 실제로 넣거나 지웠을 때만 ±1. 재등록·없는 관심 취소에는 그대로")
  void changesOnlyOnRealInsertOrDelete() throws Exception {
    long before = column();
    mvc.perform(delete(URL).header("X-User-Id", 2003)).andExpect(status().isOk());
    assertThat(column()).isEqualTo(before);

    mvc.perform(post(URL).header("X-User-Id", 2003)).andExpect(status().isOk());
    mvc.perform(post(URL).header("X-User-Id", 2003)).andExpect(status().isOk());
    assertThat(column()).isEqualTo(before + 1);

    mvc.perform(delete(URL).header("X-User-Id", 2003)).andExpect(status().isOk());
    mvc.perform(delete(URL).header("X-User-Id", 2003)).andExpect(status().isOk());
    assertThat(column()).isEqualTo(before).isEqualTo(rows());
  }

  @Test
  @DisplayName("[#13-AC3·AC4] 같은 독자의 연속 클릭이 동시에 와도 한 번만 오른다")
  void sameReaderConcurrentClicks() throws Exception {
    long before = column();
    runConcurrently(4, i -> post(URL).header("X-User-Id", 2004));
    assertThat(column()).isEqualTo(before + 1).isEqualTo(rows());
  }

  @Test
  @DisplayName("[#13-AC4] 서로 다른 독자 20명이 동시에 등록·취소해도 데드락 없이 정확한 수")
  void differentReadersConcurrent() throws Exception {
    for (int id = 3001; id <= 3020; id++) {
      jdbc.update(
          "INSERT INTO users (id, name, role, created_at) VALUES (?, '동시독자', 'READER', NOW())", id);
    }
    long before = column();

    runConcurrently(20, i -> post(URL).header("X-User-Id", 3001 + i));
    assertThat(column()).isEqualTo(before + 20).isEqualTo(rows());

    runConcurrently(20, i -> delete(URL).header("X-User-Id", 3001 + i));
    assertThat(column()).isEqualTo(before).isEqualTo(rows());
  }

  /** 요청 n개를 한꺼번에 보내고, 모두 200인지 확인한다 (데드락이면 500으로 실패한다). */
  private void runConcurrently(
      int n, java.util.function.IntFunction<MockHttpServletRequestBuilder> req) throws Exception {
    CountDownLatch start = new CountDownLatch(1);
    ExecutorService pool = Executors.newFixedThreadPool(n);
    List<Future<Integer>> results = new ArrayList<>();
    for (int i = 0; i < n; i++) {
      int idx = i;
      results.add(
          pool.submit(() -> {
            start.await();
            return mvc.perform(req.apply(idx)).andReturn().getResponse().getStatus();
          }));
    }
    start.countDown();
    for (var r : results) {
      assertThat(r.get(30, TimeUnit.SECONDS)).isEqualTo(200);
    }
    pool.shutdown();
  }
}
