package com.kwiyoon.nwebtoon.stat.repository;

import java.time.LocalDate;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** 그날 조회수 행을 0으로 한꺼번에 만든다. 이미 있는 행은 그대로 둔다 (여러 번, 여러 서버에서 돌아도 안전). */
@Repository
@RequiredArgsConstructor
public class DailyWebtoonViewRowWriter {

  private static final String SQL =
      "INSERT INTO daily_webtoon_views (view_date, webtoon_id, view_count) VALUES (?, ?, 0)"
          + " ON DUPLICATE KEY UPDATE view_count = view_count";

  private final JdbcTemplate jdbc;

  public void createZeroRows(LocalDate date, List<Long> webtoonIds) {
    jdbc.batchUpdate(
        SQL,
        webtoonIds,
        500,
        (ps, id) -> {
          ps.setObject(1, date);
          ps.setLong(2, id);
        });
  }
}
