package com.kwiyoon.nwebtoon.content.repository;

import com.kwiyoon.nwebtoon.content.domain.Subscription;
import java.util.Collection;
import java.util.List;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface SubscriptionRepository extends JpaRepository<Subscription, Long> {

  long countByWebtoonId(Long webtoonId);

  boolean existsByUserIdAndWebtoonId(Long userId, Long webtoonId);

  /** 관심 취소. 조회 후 삭제가 아니라 DELETE 한 문장이라, 같은 독자의 동시 취소도 오류 없이 처리된다. 지웠으면 1, 이미 없었으면 0. */
  @Modifying
  @Query("delete from Subscription s where s.userId = :userId and s.webtoonId = :webtoonId")
  int deleteOne(Long userId, Long webtoonId);

  /**
   * 관심 등록. 이미 (독자, 작품) 줄이 있으면 넣지 않고 넘어간다 (MySQL INSERT IGNORE). 확인과 삽입을 DB가 한 문장으로 처리하므로 같은 독자의 동시
   * 등록도 오류 없이 한 줄만 남는다. 넣었으면 1, 이미 있었으면 0.
   */
  @Modifying
  @Query(
      value =
          "INSERT IGNORE INTO subscriptions (user_id, webtoon_id, created_at)"
              + " VALUES (:userId, :webtoonId, :now)",
      nativeQuery = true)
  int insertIgnore(Long userId, Long webtoonId, java.time.LocalDateTime now);

  /** 알림 대상: 공개 시각 이전에 등록한 독자. 독자 번호 순으로 afterUserId 다음부터 limit명. */
  @Query(
      "select s.userId from Subscription s where s.webtoonId = :webtoonId"
          + " and s.createdAt <= :openAt and s.userId > :afterUserId order by s.userId")
  List<Long> findSubscriberIds(
      Long webtoonId, java.time.LocalDateTime openAt, Long afterUserId, Pageable pageable);

  /** 작품별 관심 등록자 수. 관심작품이 없는 작품은 결과에 없다. */
  @Query(
      "select s.webtoonId as webtoonId, count(s) as subscriberCount from Subscription s"
          + " where s.webtoonId in :webtoonIds group by s.webtoonId")
  List<SubscriberCount> countByWebtoonIds(Collection<Long> webtoonIds);

  interface SubscriberCount {
    Long getWebtoonId();

    long getSubscriberCount();
  }
}
