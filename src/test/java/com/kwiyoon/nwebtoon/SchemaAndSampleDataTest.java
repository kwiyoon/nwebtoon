package com.kwiyoon.nwebtoon;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
@ActiveProfiles("test")
class SchemaAndSampleDataTest {

  @Autowired JdbcTemplate jdbc;

  @Test
  @DisplayName("[#3-AC1] 기동 시 9개 테이블이 만들어진다")
  void allTablesAreCreated() {
    Integer tables =
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE()"
                + " AND table_name IN ('users', 'webtoons', 'episodes', 'episode_images',"
                + " 'subscriptions', 'episode_passes', 'cookie_wallets', 'cookie_histories',"
                + " 'notifications')",
            Integer.class);
    assertThat(tables).isEqualTo(9);
  }

  @Test
  @DisplayName("[#3-AC2] 같은 작품에 같은 회차 번호는 저장할 수 없다")
  void duplicateEpisodeNoIsRejected() {
    assertThatThrownBy(() ->
            jdbc.update(
                "INSERT INTO episodes (webtoon_id, episode_no, title, thumbnail_url,"
                    + " thumbnail_width, thumbnail_height, open_at, free_at, price,"
                    + " created_at, updated_at)"
                    + " VALUES (101, 1, 'dup', 'u', 1, 1, NOW(), NOW(), 0, NOW(), NOW())"))
        .isInstanceOf(DuplicateKeyException.class);
  }

  @Test
  @DisplayName("[#3-AC3] 같은 독자의 같은 작품 관심작품은 하나만 저장된다")
  void duplicateSubscriptionIsRejected() {
    assertThatThrownBy(() ->
            jdbc.update(
                "INSERT INTO subscriptions (user_id, webtoon_id, created_at)"
                    + " VALUES (2001, 101, NOW())"))
        .isInstanceOf(DuplicateKeyException.class);
  }

  @Test
  @DisplayName("[#3-AC3] 같은 독자의 같은 회차 열람권은 하나만 저장된다")
  void duplicateEpisodePassIsRejected() {
    jdbc.update(
        "INSERT INTO episode_passes (user_id, episode_id, purchased_at) VALUES (2002, 1004, NOW())");
    try {
      assertThatThrownBy(() ->
              jdbc.update(
                  "INSERT INTO episode_passes (user_id, episode_id, purchased_at)"
                      + " VALUES (2002, 1004, NOW())"))
          .isInstanceOf(DuplicateKeyException.class);
    } finally {
      jdbc.update("DELETE FROM episode_passes WHERE user_id = 2002 AND episode_id = 1004");
    }
  }

  @Test
  @DisplayName("[#3-AC3] 같은 독자의 같은 회차 알림은 하나만 저장된다")
  void duplicateNotificationIsRejected() {
    jdbc.update(
        "INSERT INTO notifications (user_id, episode_id, type, created_at)"
            + " VALUES (2002, 1004, 'NEW_EPISODE', NOW())");
    try {
      assertThatThrownBy(() ->
              jdbc.update(
                  "INSERT INTO notifications (user_id, episode_id, type, created_at)"
                      + " VALUES (2002, 1004, 'NEW_EPISODE', NOW())"))
          .isInstanceOf(DuplicateKeyException.class);
    } finally {
      jdbc.update("DELETE FROM notifications WHERE user_id = 2002 AND episode_id = 1004");
    }
  }

  @Test
  @DisplayName("[#3-AC4] 같은 독자가 같은 중복 방지 키로 충전 내역을 두 번 저장할 수 없다")
  void duplicateChargeKeyIsRejected() {
    assertThatThrownBy(() ->
            jdbc.update(
                "INSERT INTO cookie_histories (user_id, type, amount, idempotency_key,"
                    + " created_at) VALUES (2001, 'CHARGE', 10, '00000000-0000-0000-0000-000000000001', NOW())"))
        .isInstanceOf(DuplicateKeyException.class);
  }

  @Test
  @DisplayName("[#3-AC8] test 프로필에서는 샘플 데이터가 적재된다")
  void sampleDataIsLoaded() {
    assertThat(count("users")).isEqualTo(4);
    assertThat(count("webtoons")).isEqualTo(2);
    assertThat(count("episodes")).isEqualTo(6);
    assertThat(count("episode_images")).isEqualTo(10);
    assertThat(count("subscriptions")).isEqualTo(1);
    // 지갑은 사용자마다 하나씩
    assertThat(count("cookie_wallets")).isEqualTo(count("users"));
    assertThat(count("cookie_histories")).isEqualTo(1);
  }

  @Test
  @DisplayName("[#3-AC9] 샘플 독자의 지갑 잔액은 쿠키 내역 합계와 같다")
  void walletBalanceEqualsHistorySum() {
    Integer balance =
        jdbc.queryForObject(
            "SELECT balance FROM cookie_wallets WHERE user_id = 2001", Integer.class);
    Integer sum =
        jdbc.queryForObject(
            "SELECT SUM(amount) FROM cookie_histories WHERE user_id = 2001", Integer.class);
    assertThat(balance).isEqualTo(10);
    assertThat(sum).isEqualTo(balance);
  }

  private int count(String table) {
    return jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class);
  }
}
