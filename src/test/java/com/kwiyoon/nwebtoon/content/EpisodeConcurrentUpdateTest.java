package com.kwiyoon.nwebtoon.content;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.kwiyoon.nwebtoon.TestcontainersConfiguration;
import com.kwiyoon.nwebtoon.common.error.ApiException;
import com.kwiyoon.nwebtoon.content.dto.EpisodeUpdateRequest;
import com.kwiyoon.nwebtoon.content.dto.ImageRequest;
import com.kwiyoon.nwebtoon.content.service.EpisodeCommandService;
import java.time.Duration;
import java.util.List;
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
import org.springframework.http.HttpStatus;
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

  @Test
  @DisplayName("[#5-AC7·AC9] 이미지 교체 두 건이 겹쳐도 둘 다 성공하고 나중 교체가 남는다")
  void concurrentImageReplaces() throws Exception {
    List<Map<String, Object>> originalImages =
        jdbc.queryForList(
            "SELECT seq, url, width, height FROM episode_images WHERE episode_id = 1003");
    CountDownLatch firstHoldsLock = new CountDownLatch(1);
    ExecutorService pool = Executors.newFixedThreadPool(2);
    try {
      Future<?> first =
          pool.submit(() ->
              tx.executeWithoutResult(s -> {
                service.update(101L, 3, 9001L, images("a1", "a2"));
                firstHoldsLock.countDown();
                sleep(1500);
              }));
      firstHoldsLock.await(10, TimeUnit.SECONDS);
      Future<?> second =
          pool.submit(() -> service.update(101L, 3, 9001L, images("b1", "b2", "b3")));
      first.get(20, TimeUnit.SECONDS);
      second.get(20, TimeUnit.SECONDS);

      assertThat(
              jdbc.queryForList(
                  "SELECT url FROM episode_images WHERE episode_id = 1003 ORDER BY seq",
                  String.class))
          .containsExactly("b1", "b2", "b3");
    } finally {
      pool.shutdown();
      jdbc.update("DELETE FROM episode_images WHERE episode_id = 1003");
      for (Map<String, Object> row : originalImages) {
        jdbc.update(
            "INSERT INTO episode_images (episode_id, seq, url, width, height) VALUES (1003, ?, ?, ?, ?)",
            row.get("seq"),
            row.get("url"),
            row.get("width"),
            row.get("height"));
      }
    }
  }

  @Test
  @DisplayName("[#5-AC1] 작가가 회차를 잠그고 있어도 작가가 아닌 사람의 수정은 기다리지 않고 바로 403")
  void nonAuthorDoesNotWaitForLock() throws Exception {
    original = jdbc.queryForMap("SELECT title, thumbnail_url FROM episodes WHERE id = 1002");
    CountDownLatch authorHoldsLock = new CountDownLatch(1);
    ExecutorService pool = Executors.newFixedThreadPool(1);
    Future<?> author =
        pool.submit(() ->
            tx.executeWithoutResult(s -> {
              service.update(
                  101L, 2, 9001L, new EpisodeUpdateRequest("잠금 중", null, null, null, null, null));
              authorHoldsLock.countDown();
              sleep(3000);
            }));
    authorHoldsLock.await(10, TimeUnit.SECONDS);
    long start = System.nanoTime();
    assertThatThrownBy(() ->
            service.update(
                101L, 2, 9002L, new EpisodeUpdateRequest("남의 수정", null, null, null, null, null)))
        .isInstanceOf(ApiException.class)
        .extracting(e -> ((ApiException) e).status())
        .isEqualTo(HttpStatus.FORBIDDEN);
    assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(1));
    author.get(20, TimeUnit.SECONDS);
    pool.shutdown();
  }

  private static EpisodeUpdateRequest images(String... urls) {
    return new EpisodeUpdateRequest(
        null,
        null,
        java.util.Arrays.stream(urls).map(u -> new ImageRequest(u, 1, 1)).toList(),
        null,
        null,
        null);
  }

  private static void sleep(long millis) {
    try {
      Thread.sleep(millis);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }
}
