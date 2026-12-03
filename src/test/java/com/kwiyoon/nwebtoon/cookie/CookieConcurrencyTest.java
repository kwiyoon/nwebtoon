package com.kwiyoon.nwebtoon.cookie;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.kwiyoon.nwebtoon.TestcontainersConfiguration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.RequestBuilder;

/** 같은 독자의 요청이 동시에 오는 상황. 요청마다 커밋되므로 테스트 트랜잭션으로 감싸지 않고 끝에 되돌린다. 독자 2002를 쓴다. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class CookieConcurrencyTest {

  @Autowired MockMvc mvc;
  @Autowired JdbcTemplate jdbc;

  @BeforeEach
  void setUp() {
    jdbc.update("UPDATE cookie_wallets SET balance = 10 WHERE user_id = 2002");
    jdbc.update(
        "INSERT INTO cookie_histories (user_id, type, amount, idempotency_key, created_at)"
            + " VALUES (2002, 'CHARGE', 10, ?, NOW())",
        UUID.randomUUID().toString());
  }

  @AfterEach
  void tearDown() {
    jdbc.update("DELETE FROM episode_passes WHERE user_id = 2002");
    jdbc.update("DELETE FROM cookie_histories WHERE user_id = 2002");
    jdbc.update("UPDATE cookie_wallets SET balance = 0 WHERE user_id = 2002");
  }

  private List<Integer> runConcurrently(int times, RequestBuilder request) throws Exception {
    CountDownLatch start = new CountDownLatch(1);
    ExecutorService pool = Executors.newFixedThreadPool(times);
    List<Future<Integer>> futures = new ArrayList<>();
    for (int i = 0; i < times; i++) {
      futures.add(
          pool.submit(() -> {
            start.await();
            return mvc.perform(request).andReturn().getResponse().getStatus();
          }));
    }
    start.countDown();
    List<Integer> statuses = new ArrayList<>();
    for (Future<Integer> f : futures) {
      statuses.add(f.get(30, TimeUnit.SECONDS));
    }
    pool.shutdown();
    return statuses;
  }

  private int balance() {
    return jdbc.queryForObject(
        "SELECT balance FROM cookie_wallets WHERE user_id = 2002", Integer.class);
  }

  private int historySum() {
    return jdbc.queryForObject(
        "SELECT SUM(amount) FROM cookie_histories WHERE user_id = 2002", Integer.class);
  }

  @Test
  @DisplayName("[#7-AC8·AC6] 같은 회차 구매가 동시에 5번 와도 모두 200이고 1회만 차감, 열람권 1개")
  void concurrentPurchaseDeductsOnce() throws Exception {
    List<Integer> statuses =
        runConcurrently(
            5, post("/api/v1/webtoons/101/episodes/4/purchases").header("X-User-Id", 2002));

    assertThat(statuses).containsOnly(200);
    assertThat(balance()).isEqualTo(8);
    assertThat(balance()).isEqualTo(historySum());
    assertThat(
            jdbc.queryForObject(
                "SELECT COUNT(*) FROM episode_passes WHERE user_id = 2002", Integer.class))
        .isOne();
  }

  @Test
  @DisplayName("[#7-AC2] 같은 키 충전이 동시에 5번 와도 모두 200이고 한 번만 충전된다")
  void concurrentChargeSameKey() throws Exception {
    String key = UUID.randomUUID().toString();
    List<Integer> statuses =
        runConcurrently(
            5,
            post("/api/v1/users/me/cookies/charges")
                .header("X-User-Id", 2002)
                .header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"amount\":7}"));

    assertThat(statuses).containsOnly(200);
    assertThat(balance()).isEqualTo(17);
    assertThat(balance()).isEqualTo(historySum());
  }
}
