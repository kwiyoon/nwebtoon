package com.kwiyoon.nwebtoon.common.web;

import com.kwiyoon.nwebtoon.common.error.ApiException;

/** 목록 크기 규칙: 기본 20, 최대 50. 50을 넘으면 50으로 줄이고, 1보다 작으면 400. */
public final class PageSize {

  public static final int DEFAULT = 20;
  public static final int MAX = 50;

  private PageSize() {}

  public static int of(Long requested) {
    if (requested == null) {
      return DEFAULT;
    }
    if (requested < 1) {
      throw ApiException.badRequest("size는 1 이상이어야 합니다");
    }
    return (int) Math.min(requested, MAX);
  }
}
