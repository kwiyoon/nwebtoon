package com.kwiyoon.nwebtoon.cookie;

import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.kwiyoon.nwebtoon.TestcontainersConfiguration;
import java.util.UUID;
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
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

/** 쿠키 충전·잔액·구매 API. 샘플: 독자 2001 잔액 10, 2002 잔액 0. 작품 101의 4화는 유료 구간(가격 2), 1화는 무료, 5화는 공개 전. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class CookieApiTest {

  @Autowired MockMvc mvc;
  @Autowired JdbcTemplate jdbc;

  private ResultActions charge(long userId, String key, String body) throws Exception {
    var req =
        post("/api/v1/users/me/cookies/charges")
            .header("X-User-Id", userId)
            .contentType(MediaType.APPLICATION_JSON)
            .content(body);
    if (key != null) {
      req = req.header("Idempotency-Key", key);
    }
    return mvc.perform(req);
  }

  private ResultActions purchase(long userId, int episodeNo) throws Exception {
    return mvc.perform(
        post("/api/v1/webtoons/101/episodes/" + episodeNo + "/purchases")
            .header("X-User-Id", userId));
  }

  private int balance(long userId) {
    return jdbc.queryForObject(
        "SELECT balance FROM cookie_wallets WHERE user_id = ?", Integer.class, userId);
  }

  private int historySum(long userId) {
    return jdbc.queryForObject(
        "SELECT COALESCE(SUM(amount), 0) FROM cookie_histories WHERE user_id = ?",
        Integer.class,
        userId);
  }

  @Test
  @DisplayName("[#7-AC1] 멱등 키가 없거나 UUID가 아니거나 수량이 1 미만이면 400")
  void chargeValidation() throws Exception {
    charge(2002, null, "{\"amount\":5}")
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REQUIRED"));
    charge(2002, "not-a-uuid", "{\"amount\":5}").andExpect(status().isBadRequest());
    charge(2002, UUID.randomUUID().toString(), "{\"amount\":0}").andExpect(status().isBadRequest());
  }

  @Test
  @DisplayName("[#7-AC2·AC13] 같은 키로 다시 충전하면 한 번만 충전되고 같은 응답, 잔액은 응답에 없다")
  void chargeIdempotent() throws Exception {
    String key = UUID.randomUUID().toString();
    String first =
        charge(2002, key, "{\"amount\":5}")
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.amount").value(5))
            .andExpect(jsonPath("$.balance").doesNotExist())
            .andReturn()
            .getResponse()
            .getContentAsString();
    charge(2002, key.toUpperCase(), "{\"amount\":5}")
        .andExpect(status().isOk())
        .andExpect(
            org.springframework.test.web.servlet.result.MockMvcResultMatchers.content()
                .json(first));
    org.assertj.core.api.Assertions.assertThat(balance(2002)).isEqualTo(5);
  }

  @Test
  @DisplayName("[#7-AC2] 같은 키에 다른 수량이면 409")
  void sameKeyDifferentAmount() throws Exception {
    String key = UUID.randomUUID().toString();
    charge(2002, key, "{\"amount\":5}").andExpect(status().isOk());
    charge(2002, key, "{\"amount\":100}")
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));
    org.assertj.core.api.Assertions.assertThat(balance(2002)).isEqualTo(5);
  }

  @Test
  @DisplayName("[#7-AC1·AC4] 충전 1회 100만 초과는 400, 잔액 저장 범위를 넘는 충전은 409이고 잔액·내역 모두 그대로")
  void chargeLimits() throws Exception {
    charge(2002, UUID.randomUUID().toString(), "{\"amount\":1000001}")
        .andExpect(status().isBadRequest());
    jdbc.update("UPDATE cookie_wallets SET balance = 2147483000 WHERE user_id = 2002");
    charge(2002, UUID.randomUUID().toString(), "{\"amount\":1000}")
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("COOKIE_BALANCE_LIMIT_EXCEEDED"));
    org.assertj.core.api.Assertions.assertThat(balance(2002)).isEqualTo(2147483000);
    org.assertj.core.api.Assertions.assertThat(
            jdbc.queryForObject(
                "SELECT COUNT(*) FROM cookie_histories WHERE user_id = 2002", Integer.class))
        .isZero();
  }

  @Test
  @DisplayName("[#7-AC4·AC5] 잔액은 즉시 반영되고 내역 합계와 같다. 내역은 최신순 커서, 사용 내역에 작품·회차 번호")
  void balanceAndHistory() throws Exception {
    charge(2001, UUID.randomUUID().toString(), "{\"amount\":3}").andExpect(status().isOk());
    purchase(2001, 4).andExpect(status().isOk());
    mvc.perform(get("/api/v1/users/me/cookies?size=2").header("X-User-Id", 2001))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.balance").value(11))
        .andExpect(jsonPath("$.history", hasSize(2)))
        .andExpect(jsonPath("$.history[0].type").value("USE"))
        .andExpect(jsonPath("$.history[0].amount").value(-2))
        .andExpect(jsonPath("$.history[0].webtoonId").value(101))
        .andExpect(jsonPath("$.history[0].episodeNo").value(4))
        .andExpect(jsonPath("$.history[1].type").value("CHARGE"))
        .andExpect(jsonPath("$.history[1].episodeNo").value(nullValue()))
        .andExpect(jsonPath("$.hasNext").value(true));
    org.assertj.core.api.Assertions.assertThat(balance(2001)).isEqualTo(historySum(2001));
  }

  @Test
  @DisplayName("[#7-AC6·AC7·AC12·AC13] 구매하면 차감·열람권이 함께 생기고, 재구매는 다시 차감하지 않고 같은 응답, 회차 보기에 즉시 반영")
  void purchaseAndRepurchase() throws Exception {
    mvc.perform(get("/api/v1/webtoons/101/episodes/4").header("X-User-Id", 2001))
        .andExpect(status().isForbidden());
    String first =
        purchase(2001, 4)
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.webtoonId").value(101))
            .andExpect(jsonPath("$.episodeNo").value(4))
            .andExpect(jsonPath("$.cookieUsed").value(2))
            .andExpect(jsonPath("$.purchasedAt").isNotEmpty())
            .andExpect(jsonPath("$.balance").doesNotExist())
            .andReturn()
            .getResponse()
            .getContentAsString();
    purchase(2001, 4)
        .andExpect(status().isOk())
        .andExpect(
            org.springframework.test.web.servlet.result.MockMvcResultMatchers.content()
                .json(first));
    org.assertj.core.api.Assertions.assertThat(balance(2001)).isEqualTo(8);
    mvc.perform(get("/api/v1/webtoons/101/episodes/4").header("X-User-Id", 2001))
        .andExpect(status().isOk());
    mvc.perform(get("/api/v1/webtoons/101?order=DESC").header("X-User-Id", 2001))
        .andExpect(jsonPath("$.episodes.items[0].episodeNo").value(4))
        .andExpect(jsonPath("$.episodes.items[0].purchasedByMe").value(true));
  }

  @Test
  @DisplayName("[#7-AC9] 잔액이 가격보다 적으면 409 INSUFFICIENT_COOKIE_BALANCE, 아무것도 바뀌지 않는다")
  void insufficientBalance() throws Exception {
    purchase(2002, 4)
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("INSUFFICIENT_COOKIE_BALANCE"));
    org.assertj.core.api.Assertions.assertThat(
            jdbc.queryForObject(
                "SELECT COUNT(*) FROM episode_passes WHERE user_id = 2002", Integer.class))
        .isZero();
  }

  @Test
  @DisplayName("[#7-AC10] 무료 회차 구매는 차감 없이 성공하고 열람권을 만들지 않는다")
  void freeEpisode() throws Exception {
    purchase(2002, 1).andExpect(status().isOk()).andExpect(jsonPath("$.cookieUsed").value(0));
    org.assertj.core.api.Assertions.assertThat(
            jdbc.queryForObject(
                "SELECT COUNT(*) FROM episode_passes WHERE user_id = 2002", Integer.class))
        .isZero();
  }

  @Test
  @DisplayName("[#7-AC11] 공개 전 회차 구매는 404")
  void unopenedEpisode() throws Exception {
    purchase(2001, 5).andExpect(status().isNotFound());
    org.assertj.core.api.Assertions.assertThat(balance(2001)).isEqualTo(10);
  }
}
