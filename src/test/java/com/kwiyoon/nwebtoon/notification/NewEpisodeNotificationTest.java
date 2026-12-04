package com.kwiyoon.nwebtoon.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.kwiyoon.nwebtoon.TestcontainersConfiguration;
import com.kwiyoon.nwebtoon.notification.service.NewEpisodeNotifier;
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

/**
 * 관심작품과 새 회차 알림. 발송은 묶음마다 커밋하므로 테스트 트랜잭션으로 감싸지 않고, 만든 줄을 끝에 지운다. 작품 102(작가 9002)에 회차 7001을
 * 2027-01-05 23:00 공개로 넣고 고정 시계로 경계를 확인한다.
 */
@Import({TestcontainersConfiguration.class, NewEpisodeNotificationTest.ClockConfig.class})
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class NewEpisodeNotificationTest {

  static final LocalDateTime OPEN = LocalDateTime.of(2027, 1, 5, 23, 0);

  @TestConfiguration
  static class ClockConfig {
    @Bean
    @Primary
    MutableClock mutableClock() {
      return new MutableClock();
    }
  }

  @Autowired MockMvc mvc;
  @Autowired JdbcTemplate jdbc;
  @Autowired NewEpisodeNotifier notifier;
  @Autowired io.micrometer.core.instrument.MeterRegistry meterRegistry;
  @Autowired com.kwiyoon.nwebtoon.content.service.NewEpisodeService newEpisodeService;
  @Autowired MutableClock clock;

  @BeforeEach
  void setUp() {
    clock.setTo(OPEN.minusDays(1));
    // 2001: 공개 전 등록, 2002: 공개 후 등록 (대상 아님)
    jdbc.update(
        "INSERT INTO episodes (id, webtoon_id, episode_no, title, thumbnail_url, thumbnail_width,"
            + " thumbnail_height, open_at, free_at, price, created_at, updated_at) VALUES (7001, 102, 9, '9화',"
            + " 'https://img/n9.jpg', 1, 1, ?, ?, 0, NOW(), NOW())",
        OPEN,
        OPEN);
    jdbc.update(
        "INSERT INTO episode_images (episode_id, seq, url, width, height) VALUES (7001, 1, 'u', 1, 1)");
    jdbc.update(
        "INSERT INTO subscriptions (user_id, webtoon_id, created_at) VALUES (2001, 102, ?), (2002, 102, ?)",
        OPEN.minusDays(2),
        OPEN.plusSeconds(1));
    syncSubscriberCount();
  }

  @AfterEach
  void tearDown() {
    jdbc.update("DELETE FROM notifications WHERE episode_id = 7001");
    jdbc.update("DELETE FROM subscriptions WHERE webtoon_id = 102");
    jdbc.update("DELETE FROM episode_images WHERE episode_id = 7001");
    jdbc.update("DELETE FROM episodes WHERE id = 7001");
    syncSubscriberCount();
    clock.reset();
  }

  /** 관심 행을 직접 넣고 지운 뒤 작품의 관심 등록자 수 칸을 실제 행 수에 맞춘다. */
  private void syncSubscriberCount() {
    jdbc.update(
        "UPDATE webtoons SET subscriber_count ="
            + " (SELECT COUNT(*) FROM subscriptions WHERE webtoon_id = 102) WHERE id = 102");
  }

  private int count(String sql, Object... args) {
    return jdbc.queryForObject(sql, Integer.class, args);
  }

  @Test
  @DisplayName("[#10-AC8] 발송을 마치면 공개 시각부터 걸린 시간을 알림 발송 지연 지표로 남긴다")
  void deliveryDelayIsRecorded() {
    clock.setTo(OPEN.plusSeconds(30));
    notifier.notifyOpenedEpisodes();
    io.micrometer.core.instrument.Timer timer =
        meterRegistry.find("notification.delivery.delay").timer();
    assertThat(timer).isNotNull();
    assertThat(timer.max(java.util.concurrent.TimeUnit.SECONDS)).isGreaterThanOrEqualTo(30);
  }

  @Test
  @DisplayName("[#6-AC6] 공개 1초 전에는 알림을 만들지 않는다")
  void notBeforeOpen() {
    clock.setTo(OPEN.minusSeconds(1));
    notifier.notifyOpenedEpisodes();
    assertThat(count("SELECT COUNT(*) FROM notifications WHERE episode_id = 7001")).isZero();
    assertThat(count("SELECT COUNT(*) FROM episodes WHERE id = 7001 AND notified_at IS NULL"))
        .isOne();
  }

  @Test
  @DisplayName("[#6-AC5·AC8] 공개되면 공개 전 등록한 독자에게만 알림을 만들고 발송 시각을 기록한다")
  void notifiesSubscribersBeforeOpen() {
    clock.setTo(OPEN);
    notifier.notifyOpenedEpisodes();
    assertThat(
            jdbc.queryForList(
                "SELECT user_id FROM notifications WHERE episode_id = 7001", Long.class))
        .containsExactly(2001L);
    assertThat(count("SELECT COUNT(*) FROM episodes WHERE id = 7001 AND notified_at IS NOT NULL"))
        .isOne();
  }

  @Test
  @DisplayName("[#6-AC7] 중간에 실패해 다시 돌아도 같은 독자에게 같은 회차 알림은 하나")
  void retryDoesNotDuplicate() {
    clock.setTo(OPEN);
    // 앞 실행이 알림 저장 후 발송 시각 기록 전에 멈춘 상황
    jdbc.update(
        "INSERT INTO notifications (user_id, episode_id, type, created_at) VALUES (2001, 7001, 'NEW_EPISODE', ?)",
        OPEN);
    notifier.notifyOpenedEpisodes();
    assertThat(count("SELECT COUNT(*) FROM notifications WHERE episode_id = 7001")).isOne();
  }

  @Test
  @DisplayName("[#6-AC8] 발송 시각이 기록된 회차는 다시 처리하지 않는다")
  void notifiedEpisodeIsSkipped() {
    clock.setTo(OPEN);
    assertThat(notifier.notifyOpenedEpisodes()).isGreaterThanOrEqualTo(1);
    jdbc.update("DELETE FROM notifications WHERE episode_id = 7001");
    notifier.notifyOpenedEpisodes();
    assertThat(count("SELECT COUNT(*) FROM notifications WHERE episode_id = 7001")).isZero();
  }

  @Test
  @DisplayName("[#6-AC7·AC8] 처리가 실패하면 예외로 멈추지 않고 발송 시각을 비워 두며, 다음 주기에 다시 처리된다")
  void oneEpisodeFailureDoesNotBlockOthers() {
    clock.setTo(OPEN);
    // 알림 저장 단계에서 실패하도록 notifications 테이블 이름을 잠시 바꾼다
    jdbc.execute("RENAME TABLE notifications TO notifications_off");
    try {
      assertThat(notifier.notifyOpenedEpisodes()).isZero();
    } finally {
      jdbc.execute("RENAME TABLE notifications_off TO notifications");
    }
    assertThat(count("SELECT COUNT(*) FROM episodes WHERE id = 7001 AND notified_at IS NULL"))
        .isOne();
    assertThat(notifier.notifyOpenedEpisodes()).isGreaterThanOrEqualTo(1);
    assertThat(count("SELECT COUNT(*) FROM notifications WHERE episode_id = 7001")).isOne();
  }

  @Test
  @DisplayName("[#6-AC8] 발송 시각 기록은 그 칸만 바꾸고, 작가가 그사이 고친 제목을 덮어쓰지 않는다")
  void markNotifiedKeepsAuthorEdits() {
    clock.setTo(OPEN);
    // 알림 작업이 회차를 읽은 뒤 작가가 제목을 고친 상황
    jdbc.update("UPDATE episodes SET title = '9화 (수정)' WHERE id = 7001");
    newEpisodeService.markNotified(7001L, OPEN);
    newEpisodeService.markNotified(7001L, OPEN.plusMinutes(1));
    assertThat(jdbc.queryForObject("SELECT title FROM episodes WHERE id = 7001", String.class))
        .isEqualTo("9화 (수정)");
    // 이미 기록된 발송 시각은 다시 바뀌지 않는다
    assertThat(
            jdbc.queryForObject(
                "SELECT notified_at FROM episodes WHERE id = 7001", LocalDateTime.class))
        .isEqualTo(OPEN);
  }

  @Test
  @DisplayName("[#6-AC11·AC12·AC13] 알림함은 내 알림만 최신순 커서로, 작품 제목·회차 번호·썸네일과 함께")
  void inbox() throws Exception {
    clock.setTo(OPEN);
    notifier.notifyOpenedEpisodes();
    mvc.perform(get("/api/v1/users/me/notifications?size=1").header("X-User-Id", 2001))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items", hasSize(1)))
        .andExpect(jsonPath("$.items[0].type").value("NEW_EPISODE"))
        .andExpect(jsonPath("$.items[0].webtoonId").value(102))
        .andExpect(jsonPath("$.items[0].episodeNo").value(9))
        .andExpect(jsonPath("$.items[0].thumbnailUrl").value("https://img/n9.jpg"))
        .andExpect(jsonPath("$.items[0].webtoonTitle").isNotEmpty())
        .andExpect(jsonPath("$.items[0].createdAt").isNotEmpty());
    mvc.perform(get("/api/v1/users/me/notifications").header("X-User-Id", 2002))
        .andExpect(jsonPath("$.items", hasSize(0)))
        .andExpect(jsonPath("$.hasNext").value(false));
  }

  @Test
  @DisplayName("[#6-AC1·AC2·AC3] 관심 등록·취소는 멱등이고 응답과 작품 상세에 즉시 반영된다")
  void subscribeIdempotent() throws Exception {
    String url = "/api/v1/webtoons/102/subscriptions";
    mvc.perform(post(url).header("X-User-Id", 2003))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.webtoonId").value(102))
        .andExpect(jsonPath("$.subscribed").value(true))
        .andExpect(jsonPath("$.subscriberCount").value(3));
    mvc.perform(post(url).header("X-User-Id", 2003))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.subscriberCount").value(3));
    mvc.perform(get("/api/v1/webtoons/102").header("X-User-Id", 2003))
        .andExpect(jsonPath("$.webtoon.subscribedByMe").value(true));
    mvc.perform(delete(url).header("X-User-Id", 2003))
        .andExpect(jsonPath("$.subscribed").value(false))
        .andExpect(jsonPath("$.subscriberCount").value(2));
    mvc.perform(delete(url).header("X-User-Id", 2003))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.subscriberCount").value(2));
    mvc.perform(get("/api/v1/webtoons/102").header("X-User-Id", 2003))
        .andExpect(jsonPath("$.webtoon.subscribedByMe").value(false));
  }

  @Test
  @DisplayName("[#6-AC1] 같은 독자의 관심 등록이 동시에 와도 둘 다 200이고 한 줄만 남는다")
  void concurrentSubscribe() throws Exception {
    java.util.concurrent.CountDownLatch start = new java.util.concurrent.CountDownLatch(1);
    java.util.concurrent.ExecutorService pool =
        java.util.concurrent.Executors.newFixedThreadPool(4);
    java.util.List<java.util.concurrent.Future<Integer>> results = new java.util.ArrayList<>();
    for (int i = 0; i < 4; i++) {
      results.add(
          pool.submit(() -> {
            start.await();
            return mvc.perform(post("/api/v1/webtoons/102/subscriptions").header("X-User-Id", 2004))
                .andReturn()
                .getResponse()
                .getStatus();
          }));
    }
    start.countDown();
    for (var r : results) {
      assertThat(r.get(20, java.util.concurrent.TimeUnit.SECONDS)).isEqualTo(200);
    }
    pool.shutdown();
    assertThat(
            count("SELECT COUNT(*) FROM subscriptions WHERE user_id = 2004 AND webtoon_id = 102"))
        .isOne();
  }

  @Test
  @DisplayName("[#6-AC1] 같은 독자의 관심 취소가 동시에 와도 모두 200이고 줄이 지워진다")
  void concurrentUnsubscribe() throws Exception {
    jdbc.update(
        "INSERT INTO subscriptions (user_id, webtoon_id, created_at) VALUES (2005, 102, ?)", OPEN);
    syncSubscriberCount();
    java.util.concurrent.CountDownLatch start = new java.util.concurrent.CountDownLatch(1);
    java.util.concurrent.ExecutorService pool =
        java.util.concurrent.Executors.newFixedThreadPool(4);
    java.util.List<java.util.concurrent.Future<Integer>> results = new java.util.ArrayList<>();
    for (int i = 0; i < 4; i++) {
      results.add(
          pool.submit(() -> {
            start.await();
            return mvc.perform(
                    delete("/api/v1/webtoons/102/subscriptions").header("X-User-Id", 2005))
                .andReturn()
                .getResponse()
                .getStatus();
          }));
    }
    start.countDown();
    for (var r : results) {
      assertThat(r.get(20, java.util.concurrent.TimeUnit.SECONDS)).isEqualTo(200);
    }
    pool.shutdown();
    assertThat(
            count("SELECT COUNT(*) FROM subscriptions WHERE user_id = 2005 AND webtoon_id = 102"))
        .isZero();
  }

  @Test
  @DisplayName("[#9-AC4] 없는 사용자의 관심 등록은 조용히 무시되지 않고 404")
  void unknownUserSubscribe() throws Exception {
    mvc.perform(post("/api/v1/webtoons/102/subscriptions").header("X-User-Id", 999999))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("USER_NOT_FOUND"));
    assertThat(count("SELECT COUNT(*) FROM subscriptions WHERE user_id = 999999")).isZero();
  }

  @Test
  @DisplayName("[#6-AC4] 없는 작품에 관심 등록하면 404")
  void unknownWebtoon() throws Exception {
    mvc.perform(post("/api/v1/webtoons/999999/subscriptions").header("X-User-Id", 2001))
        .andExpect(status().isNotFound());
  }
}
