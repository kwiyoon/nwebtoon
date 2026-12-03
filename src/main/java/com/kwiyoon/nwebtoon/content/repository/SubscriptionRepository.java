package com.kwiyoon.nwebtoon.content.repository;

import com.kwiyoon.nwebtoon.content.domain.Subscription;
import java.util.Collection;
import java.util.List;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface SubscriptionRepository extends JpaRepository<Subscription, Long> {

  long countByWebtoonId(Long webtoonId);

  boolean existsByUserIdAndWebtoonId(Long userId, Long webtoonId);

  long deleteByUserIdAndWebtoonId(Long userId, Long webtoonId);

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
