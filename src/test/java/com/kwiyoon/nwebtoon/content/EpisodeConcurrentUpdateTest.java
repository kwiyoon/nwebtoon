package com.kwiyoon.nwebtoon.content;

import static org.assertj.core.api.Assertions.assertThat;

import com.kwiyoon.nwebtoon.TestcontainersConfiguration;
import com.kwiyoon.nwebtoon.content.dto.EpisodeUpdateRequest;
import com.kwiyoon.nwebtoon.content.dto.ImageRequest;
import com.kwiyoon.nwebtoon.content.service.EpisodeCommandService;
import java.util.Map;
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
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.support.TransactionTemplate;

/** 같은 회차를 두 요청이 동시에 수정해도 앞선 변경이 덮어써지지 않는다. 실제로 트랜잭션 두 개를 겹쳐 실행한다. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@ActiveProfiles("test")
class EpisodeConcurrentUpdateTest {

  @Autowired EpisodeCommandService service;
  @Autowired TransactionTemplate tx;
  @Autowired JdbcTemplate jdbc;

  private Map<String, Object> original;

  @AfterEach
  void restore() {
    if (original != null) {
      jdbc.update(
          "UPDATE episodes SET title = ?, thumbnail_url = ? WHERE id = 1002",
          original.get("title"),
          original.get("thumbnail_url"));
    }
  }

  @Test
  @DisplayName("[#5-AC7] 제목 수정과 썸네일 수정이 겹쳐도 둘 다 남는다 (쓰기 잠금)")
  void concurrentPatchesKeepBothChanges() throws Exception {
    original = jdbc.queryForMap("SELECT title, thumbnail_url FROM episodes WHERE id = 1002");
    CountDownLatch firstHoldsLock = new CountDownLatch(1);
    ExecutorService pool = Executors.newFixedThreadPool(2);

    // 첫 요청: 제목을 바꾸고, 잠금을 쥔 채 잠시 커밋을 미룬다
    Future<?> first =
        pool.submit(() ->
            tx.executeWithoutResult(s -> {
              service.update(
                  101L, 2, 9001L, new EpisodeUpdateRequest("동시 제목", null, null, null, null, null));
              firstHoldsLock.countDown();
              sleep(1500);
            }));
    firstHoldsLock.await(10, TimeUnit.SECONDS);
    // 둘째 요청: 썸네일만 바꾼다. 첫 요청이 커밋할 때까지 기다린 뒤 최신 상태 위에서 바꿔야 한다
    Future<?> second =
        pool.submit(() ->
            service.update(
                101L,
                2,
                9001L,
                new EpisodeUpdateRequest(
                    null,
                    new ImageRequest("https://img/new-thumb.jpg", 1, 1),
                    null,
                    null,
                    null,
                    null)));
    first.get(20, TimeUnit.SECONDS);
    second.get(20, TimeUnit.SECONDS);
    pool.shutdown();

    Map<String, Object> row =
        jdbc.queryForMap("SELECT title, thumbnail_url FROM episodes WHERE id = 1002");
    assertThat(row.get("title")).isEqualTo("동시 제목");
    assertThat(row.get("thumbnail_url")).isEqualTo("https://img/new-thumb.jpg");
  }

  private static void sleep(long millis) {
    try {
      Thread.sleep(millis);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }
}
