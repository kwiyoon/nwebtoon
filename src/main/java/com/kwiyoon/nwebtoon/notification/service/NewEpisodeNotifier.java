package com.kwiyoon.nwebtoon.notification.service;

import com.kwiyoon.nwebtoon.content.dto.OpenedEpisode;
import com.kwiyoon.nwebtoon.content.service.NewEpisodeService;
import com.kwiyoon.nwebtoon.notification.domain.Notification;
import com.kwiyoon.nwebtoon.notification.domain.NotificationType;
import com.kwiyoon.nwebtoon.notification.repository.NotificationRepository;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 공개된 미발송 회차의 새 회차 알림을 만든다. 대상자를 묶음 단위로 끊어 묶음마다 트랜잭션 하나로 저장하고, 전원 처리 뒤에 회차에 발송 시각을 기록한다. 중간에 실패해 다시
 * 돌면 이미 받은 독자는 건너뛰므로 중복되지 않는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class NewEpisodeNotifier {

  // 한 트랜잭션에 저장하는 독자 수. 실패 시 다시 할 양과 트랜잭션이 DB를 잡는 시간을 작게 두면서,
  // 30만 명도 300번이면 끝나는 크기. 측정 전 값이라 기준선 측정 후 조정한다
  static final int BATCH_SIZE = 1_000;

  private final NewEpisodeService newEpisodeService;
  private final NotificationRepository notificationRepository;
  private final TransactionTemplate tx;
  private final Clock clock;
  private final MeterRegistry meterRegistry;

  /** 지금 시각 기준으로 한 번 처리한다. 발송 시각까지 기록한 회차 수를 돌려준다. */
  public int notifyOpenedEpisodes() {
    List<OpenedEpisode> episodes = newEpisodeService.findOpenedUnnotified(LocalDateTime.now(clock));
    int done = 0;
    for (OpenedEpisode episode : episodes) {
      // 회차마다 실패를 따로 잡아, 한 회차의 실패가 다른 회차 알림을 막지 않게 한다.
      // 실패한 회차는 발송 시각이 비어 있으므로 다음 주기에 다시 처리된다 (이미 받은 독자는 건너뜀)
      try {
        notifySubscribers(episode);
        LocalDateTime notifiedAt = LocalDateTime.now(clock);
        newEpisodeService.markNotified(episode.episodeId(), notifiedAt);
        recordDelay(episode, notifiedAt);
        done++;
      } catch (RuntimeException e) {
        log.error(
            "새 회차 알림 실패, 다음 주기에 재시도: episodeId={} webtoonId={} episodeNo={}",
            episode.episodeId(),
            episode.webtoonId(),
            episode.episodeNo(),
            e);
      }
    }
    return done;
  }

  /** 공개 시각부터 대상자 전원의 알림 생성이 끝날 때까지 걸린 시간. 요구사항은 공개 후 5분 이내 전원 발송. */
  private void recordDelay(OpenedEpisode episode, LocalDateTime notifiedAt) {
    Timer.builder("notification.delivery.delay")
        .description("회차 공개 시각부터 알림 생성 완료까지")
        .publishPercentileHistogram()
        .register(meterRegistry)
        .record(Duration.between(episode.openAt(), notifiedAt));
  }

  private void notifySubscribers(OpenedEpisode episode) {
    long afterUserId = 0;
    while (true) {
      List<Long> userIds =
          newEpisodeService.findSubscriberIds(
              episode.webtoonId(), episode.openAt(), afterUserId, BATCH_SIZE);
      if (userIds.isEmpty()) {
        return;
      }
      tx.executeWithoutResult(s -> saveBatch(episode, userIds));
      afterUserId = userIds.getLast();
    }
  }

  private void saveBatch(OpenedEpisode episode, List<Long> userIds) {
    Set<Long> already =
        new HashSet<>(notificationRepository.findNotifiedUserIds(episode.episodeId(), userIds));
    List<Notification> fresh =
        userIds.stream()
            .filter(id -> !already.contains(id))
            .map(id -> new Notification(id, episode.episodeId(), NotificationType.NEW_EPISODE))
            .toList();
    notificationRepository.saveAll(fresh);
    // 실제 푸시 발송 대신 로그
    log.info(
        "새 회차 알림: webtoonId={} episodeNo={} 대상 {}명 (건너뜀 {}명)",
        episode.webtoonId(),
        episode.episodeNo(),
        fresh.size(),
        already.size());
  }
}
