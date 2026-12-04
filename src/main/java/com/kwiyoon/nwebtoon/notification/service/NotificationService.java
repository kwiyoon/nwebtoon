package com.kwiyoon.nwebtoon.notification.service;

import com.kwiyoon.nwebtoon.common.time.KstTime;
import com.kwiyoon.nwebtoon.content.dto.EpisodeSummary;
import com.kwiyoon.nwebtoon.content.service.NewEpisodeService;
import com.kwiyoon.nwebtoon.notification.domain.Notification;
import com.kwiyoon.nwebtoon.notification.dto.NotificationItem;
import com.kwiyoon.nwebtoon.notification.dto.NotificationPageResponse;
import com.kwiyoon.nwebtoon.notification.repository.NotificationRepository;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 알림함 조회. */
@Service
@RequiredArgsConstructor
public class NotificationService {

  private final NotificationRepository notificationRepository;
  private final NewEpisodeService newEpisodeService;

  @Transactional(readOnly = true)
  public NotificationPageResponse inbox(Long userId, Long cursor, int size) {
    // 한 건 더 읽어 다음 페이지가 있는지 판단한다
    List<Notification> rows =
        notificationRepository.findInbox(
            userId, cursor == null ? Long.MAX_VALUE : cursor, PageRequest.of(0, size + 1));
    boolean hasNext = rows.size() > size;
    List<Notification> page = hasNext ? rows.subList(0, size) : rows;

    Map<Long, EpisodeSummary> summaries =
        newEpisodeService.findSummaries(page.stream().map(Notification::getEpisodeId).toList());
    List<NotificationItem> items =
        page.stream()
            .filter(n -> summaries.containsKey(n.getEpisodeId()))
            .map(n -> {
              EpisodeSummary e = summaries.get(n.getEpisodeId());
              return new NotificationItem(
                  n.getId(),
                  n.getType(),
                  e.webtoonId(),
                  e.webtoonTitle(),
                  e.episodeNo(),
                  e.thumbnailUrl(),
                  KstTime.toOffset(n.getCreatedAt()));
            })
            .toList();
    Long nextCursor = hasNext ? page.getLast().getId() : null;
    return new NotificationPageResponse(items, nextCursor, hasNext);
  }
}
