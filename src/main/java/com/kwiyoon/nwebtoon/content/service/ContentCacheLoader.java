package com.kwiyoon.nwebtoon.content.service;

import com.kwiyoon.nwebtoon.common.service.UserQueryService;
import com.kwiyoon.nwebtoon.content.cache.CachedEpisodeImages;
import com.kwiyoon.nwebtoon.content.cache.CachedWebtoonEpisodes;
import com.kwiyoon.nwebtoon.content.cache.CachedWeekdayWebtoons;
import com.kwiyoon.nwebtoon.content.domain.Episode;
import com.kwiyoon.nwebtoon.content.domain.Webtoon;
import com.kwiyoon.nwebtoon.content.domain.Weekday;
import com.kwiyoon.nwebtoon.content.dto.EpisodeViewResponse;
import com.kwiyoon.nwebtoon.content.dto.ImageResponse;
import com.kwiyoon.nwebtoon.content.repository.EpisodeRepository;
import com.kwiyoon.nwebtoon.content.repository.EpisodeRepository.LastOpen;
import com.kwiyoon.nwebtoon.content.repository.EpisodeRepository.UpcomingOpen;
import com.kwiyoon.nwebtoon.content.repository.WebtoonRepository;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 캐시가 비어 있을 때 DB에서 값을 채우는 불러오기 함수들. 캐시 조회는 트랜잭션 밖에서 하고, 미스일 때만 여기서 읽기 트랜잭션을 연다. 공개 시각으로 거르지 않고 원본을
 * 그대로 담는다.
 */
@Service
@RequiredArgsConstructor
public class ContentCacheLoader {

  private final WebtoonRepository webtoonRepository;
  private final EpisodeRepository episodeRepository;
  private final UserQueryService userQueryService;
  private final Clock clock;

  /** 작품 정보와 모든 회차(공개 전 포함). 작품이 없으면 null. */
  @Transactional(readOnly = true)
  public CachedWebtoonEpisodes loadWebtoonEpisodes(Long webtoonId) {
    Webtoon webtoon = webtoonRepository.findById(webtoonId).orElse(null);
    if (webtoon == null) {
      return null;
    }
    String author =
        userQueryService.findNames(List.of(webtoon.getAuthorId())).get(webtoon.getAuthorId());
    List<CachedWebtoonEpisodes.Row> rows =
        episodeRepository.findByWebtoon_IdOrderByEpisodeNoAsc(webtoonId).stream()
            .map(e ->
                new CachedWebtoonEpisodes.Row(
                    e.getId(),
                    e.getEpisodeNo(),
                    e.getTitle(),
                    ImageResponse.from(e.getThumbnail()),
                    e.getOpenAt(),
                    e.getFreeAt(),
                    e.getPrice()))
            .toList();
    return new CachedWebtoonEpisodes(
        new CachedWebtoonEpisodes.Info(
            webtoon.getId(),
            webtoon.getTitle(),
            author,
            webtoon.getWeekday(),
            webtoon.getDescription(),
            ImageResponse.from(webtoon.getThumbnail())),
        rows);
  }

  /** 회차의 이미지 목록. 회차가 없으면 null. */
  @Transactional(readOnly = true)
  public CachedEpisodeImages loadEpisodeImages(Long episodeId) {
    Episode episode = episodeRepository.findById(episodeId).orElse(null);
    if (episode == null) {
      return null;
    }
    return new CachedEpisodeImages(
        episode.getImages().stream()
            .map(i ->
                new EpisodeViewResponse.Image(
                    i.getSeq(),
                    i.getImage().getUrl(),
                    i.getImage().getWidth(),
                    i.getImage().getHeight()))
            .toList());
  }

  /** 한 요일의 작품들. 최근 공개 시각은 지금 기준, 앞으로 공개될 시각은 따로 담는다. */
  @Transactional(readOnly = true)
  public CachedWeekdayWebtoons loadWeekdayWebtoons(Weekday weekday) {
    LocalDateTime now = LocalDateTime.now(clock);
    List<Webtoon> webtoons = webtoonRepository.findByWeekday(weekday);
    List<Long> ids = webtoons.stream().map(Webtoon::getId).toList();
    if (ids.isEmpty()) {
      return new CachedWeekdayWebtoons(List.of());
    }
    Map<Long, LocalDateTime> lastOpenAt =
        episodeRepository.findLastOpenAt(ids, now).stream()
            .collect(Collectors.toMap(LastOpen::getWebtoonId, LastOpen::getLastOpenAt));
    Map<Long, List<LocalDateTime>> upcoming =
        episodeRepository.findUpcomingOpenAt(ids, now).stream()
            .collect(
                Collectors.groupingBy(
                    UpcomingOpen::getWebtoonId,
                    Collectors.mapping(UpcomingOpen::getOpenAt, Collectors.toList())));
    Map<Long, String> authorNames =
        userQueryService.findNames(webtoons.stream().map(Webtoon::getAuthorId).distinct().toList());

    return new CachedWeekdayWebtoons(
        webtoons.stream()
            .map(w ->
                new CachedWeekdayWebtoons.Item(
                    w.getId(),
                    w.getTitle(),
                    authorNames.get(w.getAuthorId()),
                    ImageResponse.from(w.getThumbnail()),
                    w.getSubscriberCount(),
                    lastOpenAt.get(w.getId()),
                    upcoming.getOrDefault(w.getId(), List.of())))
            .toList());
  }
}
