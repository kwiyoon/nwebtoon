package com.kwiyoon.nwebtoon.stat.service;

import com.kwiyoon.nwebtoon.stat.dto.DailyViewKey;
import com.kwiyoon.nwebtoon.stat.dto.WebtoonViewCount;
import com.kwiyoon.nwebtoon.stat.repository.DailyWebtoonViewRepository;
import com.kwiyoon.nwebtoon.stat.repository.DailyWebtoonViewRowWriter;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 작품의 날짜별 조회수. 작품 정보는 모르고 작품 번호만 다룬다. */
@Service
@RequiredArgsConstructor
public class ViewCountService {

  private final DailyWebtoonViewRepository dailyWebtoonViewRepository;
  private final DailyWebtoonViewRowWriter rowWriter;

  /** 그날 그 작품의 조회수에 n을 더한다. 행이 없으면 만든다. */
  @Transactional
  public void add(LocalDate date, long webtoonId, long n) {
    dailyWebtoonViewRepository.upsertViews(date, webtoonId, n);
  }

  /**
   * 모아 둔 조회수를 한 트랜잭션에서 더한다. (날짜, 작품) 순으로 써서 여러 서버의 소비자가 같은 행들을 엇갈린 순서로 잠가 서로 기다리는 일을 막는다. 미리 만들어 둔
   * 행은 수정만 하고, 행이 없을 때(그날 등록된 작품 등)만 넣는다.
   *
   * <p>있는지는 잠금 없이 먼저 읽는다. 없는 행을 바로 고치려 하면 빈 구간에 잠금(갭 락)이 걸려, 같은 행을 넣으려는 다른 트랜잭션과 데드락이 난다.
   */
  @Transactional
  public void addAll(Map<DailyViewKey, Long> counts) {
    Map<LocalDate, Set<Long>> existing = new HashMap<>();
    counts.keySet().stream()
        .collect(Collectors.groupingBy(DailyViewKey::date))
        .forEach((date, keys) ->
            existing.put(
                date,
                new HashSet<>(
                    dailyWebtoonViewRepository.findExistingWebtoonIds(
                        date, keys.stream().map(DailyViewKey::webtoonId).toList()))));
    new TreeMap<>(counts)
        .forEach((key, n) -> {
          if (existing.get(key.date()).contains(key.webtoonId())) {
            dailyWebtoonViewRepository.addViews(key.date(), key.webtoonId(), n);
          } else {
            dailyWebtoonViewRepository.upsertViews(key.date(), key.webtoonId(), n);
          }
        });
  }

  /** 그날 모든 작품의 조회수 행을 0으로 미리 만든다. 이미 있으면 그대로 둔다. */
  @Transactional
  public void prepareRows(LocalDate date, List<Long> webtoonIds) {
    rowWriter.createZeroRows(date, webtoonIds);
  }

  /** 그날 조회수 상위 limit개. */
  @Transactional(readOnly = true)
  public List<WebtoonViewCount> top(LocalDate date, int limit) {
    return dailyWebtoonViewRepository.findTop(date, limit).stream()
        .map(v -> new WebtoonViewCount(v.getWebtoonId(), v.getViewCount()))
        .toList();
  }
}
