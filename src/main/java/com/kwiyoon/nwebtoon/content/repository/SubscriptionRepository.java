package com.kwiyoon.nwebtoon.content.repository;

import com.kwiyoon.nwebtoon.content.domain.Subscription;
import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface SubscriptionRepository extends JpaRepository<Subscription, Long> {

  long countByWebtoonId(Long webtoonId);

  boolean existsByUserIdAndWebtoonId(Long userId, Long webtoonId);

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
