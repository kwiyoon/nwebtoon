package com.kwiyoon.nwebtoon.content.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.kwiyoon.nwebtoon.common.error.ApiException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class RankingLimitTest {

  @Test
  @DisplayName("[#14-AC6] limit 생략은 20, 100을 넘으면 100으로 줄이고, 1 미만은 400")
  void limitRule() {
    assertThat(WebtoonQueryService.rankingLimit(null)).isEqualTo(20);
    assertThat(WebtoonQueryService.rankingLimit(1L)).isEqualTo(1);
    assertThat(WebtoonQueryService.rankingLimit(100L)).isEqualTo(100);
    assertThat(WebtoonQueryService.rankingLimit(1_000L)).isEqualTo(100);
    assertThatThrownBy(() -> WebtoonQueryService.rankingLimit(0L)).isInstanceOf(ApiException.class);
  }
}
