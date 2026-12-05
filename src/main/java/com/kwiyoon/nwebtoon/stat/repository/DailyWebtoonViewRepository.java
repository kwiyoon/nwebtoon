package com.kwiyoon.nwebtoon.stat.repository;

import com.kwiyoon.nwebtoon.stat.domain.DailyWebtoonView;
import com.kwiyoon.nwebtoon.stat.domain.DailyWebtoonViewId;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface DailyWebtoonViewRepository
    extends JpaRepository<DailyWebtoonView, DailyWebtoonViewId> {

  /** 그날 행이 이미 있는 작품 번호. 잠금 없는 읽기라 다른 쓰기를 막지 않는다. */
  @Query(
      value =
          "SELECT webtoon_id FROM daily_webtoon_views"
              + " WHERE view_date = :viewDate AND webtoon_id IN (:webtoonIds)",
      nativeQuery = true)
  List<Long> findExistingWebtoonIds(LocalDate viewDate, Collection<Long> webtoonIds);

  /**
   * 이미 있는 행에 n을 더한다. 행이 있을 때만 쓴다: 있는 행은 기본 키로 그 행만 잠그지만, 없는 행을 고치려 하면 빈 구간에 잠금(갭 락)이 걸려 동시에 넣으려는
   * 트랜잭션끼리 데드락이 난다.
   */
  @Modifying
  @Query(
      value =
          "UPDATE daily_webtoon_views SET view_count = view_count + :n"
              + " WHERE view_date = :viewDate AND webtoon_id = :webtoonId",
      nativeQuery = true)
  int addViews(LocalDate viewDate, long webtoonId, long n);

  /** 행이 없으면 n으로 만들고, 있으면 DB가 그 자리에서 n을 더한다 (읽고 더해 쓰지 않으므로 동시에 몰려도 빠지는 수가 없다). */
  @Modifying
  @Query(
      value =
          "INSERT INTO daily_webtoon_views (view_date, webtoon_id, view_count)"
              + " VALUES (:viewDate, :webtoonId, :n)"
              + " ON DUPLICATE KEY UPDATE view_count = view_count + :n",
      nativeQuery = true)
  int upsertViews(LocalDate viewDate, long webtoonId, long n);

  /** 그날 조회수 상위 작품. 조회수가 같으면 작품 번호 순. 미리 0으로 만들어 둔 행은 빼고 본다. */
  @Query(
      value =
          "SELECT webtoon_id AS webtoonId, view_count AS viewCount FROM daily_webtoon_views"
              + " WHERE view_date = :viewDate AND view_count > 0 ORDER BY view_count DESC, webtoon_id LIMIT :limit",
      nativeQuery = true)
  List<TopView> findTop(LocalDate viewDate, int limit);

  interface TopView {
    Long getWebtoonId();

    long getViewCount();
  }
}
