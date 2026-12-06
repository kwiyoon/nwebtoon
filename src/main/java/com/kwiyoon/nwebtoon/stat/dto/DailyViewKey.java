package com.kwiyoon.nwebtoon.stat.dto;

import java.time.LocalDate;
import java.util.Comparator;

/** 조회수 한 행의 자리: (날짜, 작품). 여러 행을 한 트랜잭션에서 고칠 때 이 순서로 써서 서로 엇갈려 막히지 않게 한다. */
public record DailyViewKey(LocalDate date, long webtoonId) implements Comparable<DailyViewKey> {

  private static final Comparator<DailyViewKey> ORDER =
      Comparator.comparing(DailyViewKey::date).thenComparingLong(DailyViewKey::webtoonId);

  @Override
  public int compareTo(DailyViewKey other) {
    return ORDER.compare(this, other);
  }
}
