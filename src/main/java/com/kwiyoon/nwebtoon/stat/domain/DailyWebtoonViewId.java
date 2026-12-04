package com.kwiyoon.nwebtoon.stat.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import java.io.Serializable;
import java.time.LocalDate;
import lombok.AccessLevel;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 날짜별 조회수의 키: (날짜, 작품). */
@Embeddable
@Getter
@EqualsAndHashCode
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class DailyWebtoonViewId implements Serializable {

  @Column(name = "view_date", nullable = false)
  private LocalDate viewDate;

  // content의 작품은 번호로만 참조
  @Column(name = "webtoon_id", nullable = false)
  private Long webtoonId;
}
