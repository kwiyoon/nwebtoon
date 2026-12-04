package com.kwiyoon.nwebtoon.stat.repository;

import com.kwiyoon.nwebtoon.stat.domain.DailyWebtoonView;
import com.kwiyoon.nwebtoon.stat.domain.DailyWebtoonViewId;
import java.time.LocalDate;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface DailyWebtoonViewRepository
    extends JpaRepository<DailyWebtoonView, DailyWebtoonViewId> {

  /** 그날 그 작품의 조회수 +1. 행이 없으면 1로 만들고, 있으면 DB가 그 자리에서 1을 더한다 (읽고 더해 쓰지 않으므로 동시에 몰려도 빠지는 수가 없다). */
  @Modifying
  @Query(
      value =
          "INSERT INTO daily_webtoon_views (view_date, webtoon_id, view_count)"
              + " VALUES (:viewDate, :webtoonId, 1)"
              + " ON DUPLICATE KEY UPDATE view_count = view_count + 1",
      nativeQuery = true)
  int increase(LocalDate viewDate, Long webtoonId);

  /** 그날 조회수 상위 작품. 조회수가 같으면 작품 번호 순. */
  @Query(
      value =
          "SELECT webtoon_id AS webtoonId, view_count AS viewCount FROM daily_webtoon_views"
              + " WHERE view_date = :viewDate ORDER BY view_count DESC, webtoon_id LIMIT :limit",
      nativeQuery = true)
  List<TopView> findTop(LocalDate viewDate, int limit);

  interface TopView {
    Long getWebtoonId();

    long getViewCount();
  }
}
