package com.kwiyoon.nwebtoon.cookie.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class CookieHistoryTest {

  private static final UUID KEY = UUID.fromString("5b8e2c0a-1f6d-4a77-9e1d-2c4b7f0a9d31");

  @Test
  @DisplayName("[#3-AC5] 충전은 중복 방지 키가 반드시 있어야 한다")
  void chargeRequiresIdempotencyKey() {
    assertThatThrownBy(() -> CookieHistory.charge(1L, 10, null))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  @DisplayName("[#3-AC5] 중복 방지 키는 UUID 표준 표기(소문자)로 저장된다")
  void idempotencyKeyIsStoredInCanonicalForm() {
    UUID upper = UUID.fromString("5B8E2C0A-1F6D-4A77-9E1D-2C4B7F0A9D31");

    assertThat(CookieHistory.charge(1L, 10, upper).getIdempotencyKey())
        .isEqualTo("5b8e2c0a-1f6d-4a77-9e1d-2c4b7f0a9d31");
  }

  @ParameterizedTest
  @ValueSource(ints = {0, -1})
  @DisplayName("[#3-AC5] 충전·사용 수량은 1 이상이어야 한다")
  void amountMustBePositive(int amount) {
    assertThatThrownBy(() -> CookieHistory.charge(1L, amount, KEY))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> CookieHistory.use(1L, amount, 10L))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  @DisplayName("[#3-AC5] 충전은 +, 사용은 −로 저장된다")
  void signFollowsType() {
    assertThat(CookieHistory.charge(1L, 10, KEY).getAmount()).isEqualTo(10);
    assertThat(CookieHistory.use(1L, 2, 10L).getAmount()).isEqualTo(-2);
  }
}
