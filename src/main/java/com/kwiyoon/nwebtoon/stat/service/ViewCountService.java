package com.kwiyoon.nwebtoon.stat.service;

import com.kwiyoon.nwebtoon.stat.dto.WebtoonViewCount;
import com.kwiyoon.nwebtoon.stat.repository.DailyWebtoonViewRepository;
import java.time.LocalDate;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 작품의 날짜별 조회수. 작품 정보는 모르고 작품 번호만 다룬다. */
@Service
@RequiredArgsConstructor
public class ViewCountService {

  private final DailyWebtoonViewRepository dailyWebtoonViewRepository;

  /** 그날 그 작품의 조회수에 n을 더한다. 행이 없으면 만든다. */
  @Transactional
  public void add(LocalDate date, long webtoonId, long n) {
    dailyWebtoonViewRepository.upsertViews(date, webtoonId, n);
  }

  /** 그날 조회수 상위 limit개. */
  @Transactional(readOnly = true)
  public List<WebtoonViewCount> top(LocalDate date, int limit) {
    return dailyWebtoonViewRepository.findTop(date, limit).stream()
        .map(v -> new WebtoonViewCount(v.getWebtoonId(), v.getViewCount()))
        .toList();
  }
}
