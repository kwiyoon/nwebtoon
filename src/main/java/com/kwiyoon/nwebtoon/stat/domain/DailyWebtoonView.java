package com.kwiyoon.nwebtoon.stat.domain;

import jakarta.persistence.Column;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 작품의 날짜별 조회수. 쓰기는 저장소의 한 문장 +1로만 한다. */
@Entity
@Table(name = "daily_webtoon_views")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class DailyWebtoonView {

  @EmbeddedId private DailyWebtoonViewId id;

  @Column(nullable = false)
  private long viewCount;
}
