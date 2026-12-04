package com.kwiyoon.nwebtoon.notification.repository;

import com.kwiyoon.nwebtoon.notification.domain.Notification;
import java.util.Collection;
import java.util.List;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface NotificationRepository extends JpaRepository<Notification, Long> {

  /** 이 회차 알림을 이미 받은 독자. 재시도할 때 건너뛰는 데 쓴다. */
  @Query(
      "select n.userId from Notification n where n.episodeId = :episodeId and n.userId in :userIds")
  List<Long> findNotifiedUserIds(Long episodeId, Collection<Long> userIds);

  /** 알림함: 최신순(번호 내림차순). cursor보다 작은 번호부터. */
  @Query(
      "select n from Notification n where n.userId = :userId and n.id < :cursor order by n.id desc")
  List<Notification> findInbox(Long userId, Long cursor, Pageable pageable);
}
