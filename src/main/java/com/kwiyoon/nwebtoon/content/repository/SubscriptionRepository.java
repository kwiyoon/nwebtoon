package com.kwiyoon.nwebtoon.content.repository;

import com.kwiyoon.nwebtoon.content.domain.Subscription;
import java.util.List;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface SubscriptionRepository extends JpaRepository<Subscription, Long> {

  boolean existsByUserIdAndWebtoonId(Long userId, Long webtoonId);

  /** 관심 취소. 조회 후 삭제가 아니라 DELETE 한 문장이라, 같은 독자의 동시 취소도 오류 없이 처리된다. 지웠으면 1, 이미 없었으면 0. */
  @Modifying
  @Query("delete from Subscription s where s.userId = :userId and s.webtoonId = :webtoonId")
  int deleteOne(Long userId, Long webtoonId);

  /**
   * 관심 등록. (독자, 작품) 줄이 없을 때만 넣는다 (조건부 삽입). 넣었으면 1, 이미 있었으면 0이라 관심 등록자 수를 실제로 넣은 경우에만 올릴 수 있다. 같은
   * 작품의 등록은 작품 행 락으로 차례로 처리되므로 확인과 삽입 사이에 끼어들 요청이 없다. 락이 없더라도 유니크 제약이 두 줄을 막는다. 외래 키 위반(없는 사용자)은
   * 오류로 올라온다.
   */
  @Modifying
  @Query(
      value =
          "INSERT INTO subscriptions (user_id, webtoon_id, created_at)"
              + " SELECT :userId, :webtoonId, :now FROM DUAL"
              + " WHERE NOT EXISTS (SELECT 1 FROM subscriptions s"
              + " WHERE s.user_id = :userId AND s.webtoon_id = :webtoonId)",
      nativeQuery = true)
  int insertIfAbsent(Long userId, Long webtoonId, java.time.LocalDateTime now);

  /** 알림 대상: 공개 시각 이전에 등록한 독자. 독자 번호 순으로 afterUserId 다음부터 limit명. */
  @Query(
      "select s.userId from Subscription s where s.webtoonId = :webtoonId"
          + " and s.createdAt <= :openAt and s.userId > :afterUserId order by s.userId")
  List<Long> findSubscriberIds(
      Long webtoonId, java.time.LocalDateTime openAt, Long afterUserId, Pageable pageable);
}
