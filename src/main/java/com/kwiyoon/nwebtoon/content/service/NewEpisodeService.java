package com.kwiyoon.nwebtoon.content.service;

import com.kwiyoon.nwebtoon.content.domain.Episode;
import com.kwiyoon.nwebtoon.content.dto.EpisodeSummary;
import com.kwiyoon.nwebtoon.content.dto.OpenedEpisode;
import com.kwiyoon.nwebtoon.content.repository.EpisodeRepository;
import com.kwiyoon.nwebtoon.content.repository.SubscriptionRepository;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 새 회차 알림에 필요한 content 정보를 다른 패키지(notification)에 내주는 창구. */
@Service
@RequiredArgsConstructor
public class NewEpisodeService {

  private final EpisodeRepository episodeRepository;
  private final SubscriptionRepository subscriptionRepository;

  /** 공개 시각이 지났고 아직 알림을 보내지 않은 회차. 공개 전 회차는 들어오지 않는다. */
  @Transactional(readOnly = true)
  public List<OpenedEpisode> findOpenedUnnotified(LocalDateTime now) {
    return episodeRepository.findOpenedUnnotified(now).stream()
        .map(e ->
            new OpenedEpisode(e.getId(), e.getWebtoon().getId(), e.getEpisodeNo(), e.getOpenAt()))
        .toList();
  }

  /** 공개 시각 이전에 관심 등록한 독자를 독자 번호 순으로 limit명씩. */
  @Transactional(readOnly = true)
  public List<Long> findSubscriberIds(
      Long webtoonId, LocalDateTime openAt, Long afterUserId, int limit) {
    return subscriptionRepository.findSubscriberIds(
        webtoonId, openAt, afterUserId, PageRequest.of(0, limit));
  }

  @Transactional
  public void markNotified(Long episodeId, LocalDateTime now) {
    episodeRepository.markNotified(episodeId, now);
  }

  /** 회차 번호(ID)들의 요약을 한 번에. */
  @Transactional(readOnly = true)
  public Map<Long, EpisodeSummary> findSummaries(Collection<Long> episodeIds) {
    if (episodeIds.isEmpty()) {
      return Map.of();
    }
    return episodeRepository.findAllWithWebtoon(episodeIds).stream()
        .collect(Collectors.toMap(Episode::getId, NewEpisodeService::toSummary));
  }

  private static EpisodeSummary toSummary(Episode e) {
    return new EpisodeSummary(
        e.getId(),
        e.getWebtoon().getId(),
        e.getWebtoon().getTitle(),
        e.getEpisodeNo(),
        e.getThumbnail().getUrl());
  }
}
