package com.kwiyoon.nwebtoon.cookie.repository;

import com.kwiyoon.nwebtoon.cookie.domain.CookieHistory;
import com.kwiyoon.nwebtoon.cookie.domain.CookieHistoryType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface CookieHistoryRepository extends JpaRepository<CookieHistory, Long> {

  Optional<CookieHistory> findByUserIdAndIdempotencyKey(Long userId, String idempotencyKey);

  /** 이 회차를 살 때 남긴 사용 내역 (재구매 시 처음 응답을 그대로 돌려주는 데 쓴다). */
  Optional<CookieHistory> findFirstByUserIdAndEpisodeIdAndType(
      Long userId, Long episodeId, CookieHistoryType type);

  /** 내역: 최신순(번호 내림차순). cursor보다 작은 번호부터. */
  @Query(
      "select h from CookieHistory h where h.userId = :userId and h.id < :cursor order by h.id desc")
  List<CookieHistory> findPage(Long userId, Long cursor, Pageable pageable);
}
