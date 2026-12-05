package com.kwiyoon.nwebtoon.content.repository;

import com.kwiyoon.nwebtoon.content.domain.Episode;
import com.kwiyoon.nwebtoon.content.domain.Weekday;
import jakarta.persistence.LockModeType;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface EpisodeRepository extends JpaRepository<Episode, Long> {

  /** 작품별 가장 최근에 공개된 회차의 공개 시각. 공개 전 회차는 제외. */
  @Query(
      "select e.webtoon.id as webtoonId, max(e.openAt) as lastOpenAt from Episode e"
          + " where e.webtoon.id in :webtoonIds and e.openAt <= :now group by e.webtoon.id")
  List<LastOpen> findLastOpenAt(Collection<Long> webtoonIds, LocalDateTime now);

  /**
   * 발송 시각만 기록한다 (아직 비어 있을 때만). 회차 전체를 다시 저장하지 않으므로, 그 사이 작가가 고친 제목·썸네일을 옛 값으로 덮어쓰지 않는다. 기록했으면 1, 이미
   * 기록돼 있었으면 0.
   */
  @Modifying
  @Query("update Episode e set e.notifiedAt = :now where e.id = :id and e.notifiedAt is null")
  int markNotified(Long id, LocalDateTime now);

  /** 공개됐지만 아직 알림을 보내지 않은 회차. */
  @Query(
      "select e from Episode e join fetch e.webtoon where e.openAt <= :now and e.notifiedAt is null")
  List<Episode> findOpenedUnnotified(LocalDateTime now);

  @Query("select e from Episode e join fetch e.webtoon where e.id in :ids")
  List<Episode> findAllWithWebtoon(Collection<Long> ids);

  /** 공개된 회차만 페이지로 조회. 정렬은 Pageable로 받는다. */
  Page<Episode> findByWebtoon_IdAndOpenAtLessThanEqual(
      Long webtoonId, LocalDateTime now, Pageable pageable);

  /** 공개 여부와 상관없이 찾는다 (작가의 등록·수정용). */
  Optional<Episode> findByWebtoon_IdAndEpisodeNo(Long webtoonId, int episodeNo);

  boolean existsByWebtoon_IdAndEpisodeNo(Long webtoonId, int episodeNo);

  /** 수정용. 회차 행에 쓰기 잠금을 걸어 같은 회차 수정을 차례로 처리한다. */
  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("select e from Episode e where e.webtoon.id = :webtoonId and e.episodeNo = :episodeNo")
  Optional<Episode> findForUpdate(Long webtoonId, int episodeNo);

  Optional<Episode> findByWebtoon_IdAndEpisodeNoAndOpenAtLessThanEqual(
      Long webtoonId, int episodeNo, LocalDateTime now);

  /** 공개된 회차 중 바로 앞 회차 번호. 없으면 null. */
  @Query(
      "select max(e.episodeNo) from Episode e where e.webtoon.id = :webtoonId"
          + " and e.episodeNo < :episodeNo and e.openAt <= :now")
  Integer findPrevEpisodeNo(Long webtoonId, int episodeNo, LocalDateTime now);

  /** 공개된 회차 중 바로 다음 회차 번호. 없으면 null. */
  @Query(
      "select min(e.episodeNo) from Episode e where e.webtoon.id = :webtoonId"
          + " and e.episodeNo > :episodeNo and e.openAt <= :now")
  Integer findNextEpisodeNo(Long webtoonId, int episodeNo, LocalDateTime now);

  /** 작품별로 아직 공개되지 않은 회차의 공개 시각. 캐시에 담아 두고 응답할 때 지났는지 본다. */
  @Query(
      "select e.webtoon.id as webtoonId, e.openAt as openAt from Episode e"
          + " where e.webtoon.id in :webtoonIds and e.openAt > :now")
  List<UpcomingOpen> findUpcomingOpenAt(Collection<Long> webtoonIds, LocalDateTime now);

  /** 공개 여부와 상관없이 작품의 모든 회차를 회차 번호 순으로 (캐시를 채울 때). */
  List<Episode> findByWebtoon_IdOrderByEpisodeNoAsc(Long webtoonId);

  /**
   * 공개 시각이 (from, to] 안인 회차의 번호·작품 번호·요일·구독자 수·공개 시각 (캐시 미리 채우기용). 공개 시각 인덱스로 좁힌 뒤 작품 요일만 읽는다. 작품은
   * 기본 키로 한 번씩만 붙는다.
   */
  @Query(
      "select e.id as episodeId, e.webtoon.id as webtoonId, e.webtoon.weekday as weekday,"
          + " e.webtoon.subscriberCount as subscriberCount, e.openAt as openAt"
          // 아직 공개 전인 회차는 알림을 보낸 적이 없으므로 notifiedAt is null 조건은 결과를 바꾸지 않는다.
          // (notified_at, open_at) 인덱스를 타게 하려는 조건이다. 빼면 모든 작품의 회차 인덱스를 훑는다
          + " from Episode e where e.notifiedAt is null and e.openAt > :from and e.openAt <= :to")
  List<OpeningSoon> findOpeningBetween(LocalDateTime from, LocalDateTime to);

  interface OpeningSoon {
    Long getEpisodeId();

    Long getWebtoonId();

    Weekday getWeekday();

    long getSubscriberCount();

    LocalDateTime getOpenAt();
  }

  interface UpcomingOpen {
    Long getWebtoonId();

    LocalDateTime getOpenAt();
  }

  interface LastOpen {
    Long getWebtoonId();

    LocalDateTime getLastOpenAt();
  }
}
