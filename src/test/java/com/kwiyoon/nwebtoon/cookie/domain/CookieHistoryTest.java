package com.kwiyoon.nwebtoon.cookie.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class CookieHistoryTest {

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(strings = {" "})
  @DisplayName("[#3-AC5] 충전은 중복 방지 키가 반드시 있어야 한다")
  void chargeRequiresIdempotencyKey(String key) {
    assertThatThrownBy(() -> CookieHistory.charge(1L, 10, key))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @ParameterizedTest
  @ValueSource(ints = {0, -1})
  @DisplayName("[#3-AC5] 충전·사용 수량은 1 이상이어야 한다")
  void amountMustBePositive(int amount) {
    assertThatThrownBy(() -> CookieHistory.charge(1L, amount, "key"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> CookieHistory.use(1L, amount, 10L))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  @DisplayName("[#3-AC5] 충전은 +, 사용은 −로 저장된다")
  void signFollowsType() {
    assertThat(CookieHistory.charge(1L, 10, "key").getAmount()).isEqualTo(10);
    assertThat(CookieHistory.use(1L, 2, 10L).getAmount()).isEqualTo(-2);
  }
}
