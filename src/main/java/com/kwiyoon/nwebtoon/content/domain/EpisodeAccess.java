package com.kwiyoon.nwebtoon.content.domain;

/** 요청 시각 기준 회차 열람 상태. */
public enum EpisodeAccess {
  // 누구나 볼 수 있다 (가격 0, 또는 무료 전환 시각 이후)
  FREE,
  // 구매한 독자만 볼 수 있다 (공개 후 무료 전환 전)
  PAID
}
