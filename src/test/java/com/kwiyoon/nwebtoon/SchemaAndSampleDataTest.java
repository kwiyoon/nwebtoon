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
  @DisplayName("[#9-AC1·AC2] 스키마는 Flyway가 만들고, 영역 간 참조에 외래 키가 걸려 있다")
  void crossAreaForeignKeysExist() {
    assertThat(
            jdbc.queryForObject(
                "SELECT COUNT(*) FROM flyway_schema_history WHERE version = '2' AND success = 1",
                Integer.class))
        .isOne();
    assertThat(
            jdbc.queryForList(
                "SELECT constraint_name FROM information_schema.referential_constraints"
                    + " WHERE constraint_schema = DATABASE() AND constraint_name LIKE 'fk\\_%'",
                String.class))
        .containsExactlyInAnyOrder(
            "fk_webtoons_author",
            "fk_subscriptions_user",
            "fk_subscriptions_webtoon",
            "fk_episode_passes_user",
            "fk_episode_passes_episode",
            "fk_notifications_user",
            "fk_notifications_episode",
            "fk_cookie_wallets_user",
            "fk_cookie_histories_user",
            "fk_cookie_histories_episode");
  }

  @Test
  @DisplayName("[#12-AC1] 조회 성능용 인덱스가 마이그레이션으로 추가되고, 중복된 FK 단독 인덱스는 없다")
  void queryIndexesExist() {
    assertThat(
            jdbc.queryForList(
                "SELECT CONCAT(table_name, '.', index_name, '(',"
                    + " GROUP_CONCAT(column_name ORDER BY seq_in_index), ')')"
                    + " FROM information_schema.statistics WHERE table_schema = DATABASE()"
                    + " AND index_name LIKE 'idx\\_%' GROUP BY table_name, index_name",
                String.class))
        .containsExactlyInAnyOrder(
            "episodes.idx_episodes_webtoon_open_at(webtoon_id,open_at)",
            "episodes.idx_episodes_notified_open_at(notified_at,open_at)",
            "subscriptions.idx_subscriptions_webtoon_user_created(webtoon_id,user_id,created_at)");
    assertThat(
            jdbc.queryForObject(
                "SELECT COUNT(*) FROM information_schema.statistics WHERE table_schema = DATABASE()"
                    + " AND index_name = 'fk_subscriptions_webtoon'",
                Integer.class))
        .isZero();
  }

  @Test
  @DisplayName("[#9-AC3] 없는 사용자를 가리키는 열람권은 DB가 거부한다")
  void unknownUserIsRejectedByDb() {
    assertThatThrownBy(() ->
            jdbc.update(
                "INSERT INTO episode_passes (user_id, episode_id, purchased_at)"
                    + " VALUES (999999, 1001, NOW())"))
        .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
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
    assertThat(count("users")).isEqualTo(7);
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
