package com.kwiyoon.nwebtoon.content.service;

import com.kwiyoon.nwebtoon.common.error.ApiException;
import com.kwiyoon.nwebtoon.common.service.UserQueryService;
import com.kwiyoon.nwebtoon.common.time.KstTime;
import com.kwiyoon.nwebtoon.content.domain.Episode;
import com.kwiyoon.nwebtoon.content.domain.Webtoon;
import com.kwiyoon.nwebtoon.content.domain.Weekday;
import com.kwiyoon.nwebtoon.content.dto.ImageResponse;
import com.kwiyoon.nwebtoon.content.dto.WebtoonDetailResponse;
import com.kwiyoon.nwebtoon.content.dto.WebtoonListResponse;
import com.kwiyoon.nwebtoon.content.dto.WebtoonRankingResponse;
import com.kwiyoon.nwebtoon.content.repository.EpisodePassRepository;
import com.kwiyoon.nwebtoon.content.repository.EpisodeRepository;
import com.kwiyoon.nwebtoon.content.repository.EpisodeRepository.LastOpen;
import com.kwiyoon.nwebtoon.content.repository.SubscriptionRepository;
import com.kwiyoon.nwebtoon.content.repository.WebtoonRepository;
import com.kwiyoon.nwebtoon.stat.dto.WebtoonViewCount;
import com.kwiyoon.nwebtoon.stat.service.ViewCountService;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class WebtoonQueryService {

  private final WebtoonRepository webtoonRepository;
  private final EpisodeRepository episodeRepository;
  private final SubscriptionRepository subscriptionRepository;
  private final ViewCountService viewCountService;
  private final EpisodePassRepository episodePassRepository;
  private final UserQueryService userQueryService;
  private final Clock clock;

  /** 요일별 작품 목록. 관심 등록자 수는 작품의 칸을 읽고, 최근 공개 시각·작가 이름은 작품 수와 무관하게 한 번씩 모아서 조회한다. */
  @Transactional(readOnly = true)
  public WebtoonListResponse listByWeekday(Weekday weekday, WebtoonSort sort) {
    LocalDateTime now = LocalDateTime.now(clock);
    // 같은 "지금"에서 오늘 시작을 계산해, 두 번 읽는 사이 자정이 지나도 기준이 어긋나지 않게 한다
    LocalDateTime todayStart = now.toLocalDate().atStartOfDay();

    List<Webtoon> webtoons = webtoonRepository.findByWeekday(weekday);
    List<Long> ids = webtoons.stream().map(Webtoon::getId).toList();
    if (ids.isEmpty()) {
      return new WebtoonListResponse(weekday, List.of());
    }

    Map<Long, LocalDateTime> lastOpenAt =
        episodeRepository.findLastOpenAt(ids, now).stream()
            .collect(Collectors.toMap(LastOpen::getWebtoonId, LastOpen::getLastOpenAt));
    Map<Long, String> authorNames =
        userQueryService.findNames(webtoons.stream().map(Webtoon::getAuthorId).distinct().toList());

    Comparator<Webtoon> order =
        switch (sort) {
          case POPULAR -> Comparator.comparingLong(Webtoon::getSubscriberCount).reversed();
          case UPDATE ->
              Comparator.comparing(
                  (Webtoon w) -> lastOpenAt.get(w.getId()),
                  Comparator.nullsLast(Comparator.reverseOrder()));
        };

    List<WebtoonListResponse.Item> items =
        webtoons.stream()
            .sorted(order.thenComparing(Webtoon::getId))
            .map(w -> {
              LocalDateTime last = lastOpenAt.get(w.getId());
              return new WebtoonListResponse.Item(
                  w.getId(),
                  w.getTitle(),
                  authorNames.get(w.getAuthorId()),
                  ImageResponse.from(w.getThumbnail()),
                  w.getSubscriberCount(),
                  last != null && !last.isBefore(todayStart));
            })
            .toList();
    return new WebtoonListResponse(weekday, items);
  }

  /** 작품 상세 + 공개된 회차 목록. 페이지는 1부터. */
  @Transactional(readOnly = true)
  public WebtoonDetailResponse detail(
      Long webtoonId, Long userId, int page, int size, EpisodeOrder order) {
    if (page < 1) {
      throw ApiException.badRequest("page는 1 이상이어야 합니다");
    }
    // 건너뛸 개수가 정수 범위를 넘으면 조회가 실패하므로 미리 막는다
    if ((long) (page - 1) * size > Integer.MAX_VALUE) {
      throw ApiException.badRequest("page가 너무 큽니다");
    }
    LocalDateTime now = LocalDateTime.now(clock);
    Webtoon webtoon = findWebtoon(webtoonId);

    Sort sort =
        order == EpisodeOrder.ASC
            ? Sort.by("episodeNo").ascending()
            : Sort.by("episodeNo").descending();
    Page<Episode> episodes =
        episodeRepository.findByWebtoon_IdAndOpenAtLessThanEqual(
            webtoonId, now, PageRequest.of(page - 1, size, sort));

    List<Long> episodeIds = episodes.getContent().stream().map(Episode::getId).toList();
    Set<Long> owned =
        episodeIds.isEmpty()
            ? Set.of()
            : episodePassRepository.findOwnedEpisodeIds(userId, episodeIds);

    List<WebtoonDetailResponse.Episode> items =
        episodes.getContent().stream()
            .map(e ->
                new WebtoonDetailResponse.Episode(
                    e.getEpisodeNo(),
                    e.getTitle(),
                    ImageResponse.from(e.getThumbnail()),
                    KstTime.toOffset(e.getOpenAt()),
                    e.accessAt(now),
                    e.getPrice(),
                    KstTime.toOffset(e.getFreeAt()),
                    owned.contains(e.getId())))
            .toList();

    String author =
        userQueryService.findNames(List.of(webtoon.getAuthorId())).get(webtoon.getAuthorId());
    WebtoonDetailResponse.Webtoon info =
        new WebtoonDetailResponse.Webtoon(
            webtoon.getId(),
            webtoon.getTitle(),
            author,
            webtoon.getWeekday(),
            webtoon.getDescription(),
            webtoon.getSubscriberCount(),
            subscriptionRepository.existsByUserIdAndWebtoonId(userId, webtoonId));

    return new WebtoonDetailResponse(
        info,
        new WebtoonDetailResponse.EpisodePage(
            items, page, size, episodes.getTotalElements(), episodes.getTotalPages()));
  }

  static final int RANKING_DEFAULT = 20;
  static final int RANKING_MAX = 100;

  /** 날짜별 조회수 상위 작품. 순위·조회수는 stat에서, 제목·썸네일은 작품에서 붙인다. */
  @Transactional(readOnly = true)
  public WebtoonRankingResponse rankings(LocalDate date, Long limit) {
    LocalDate day = date != null ? date : LocalDate.now(clock);
    int size = rankingLimit(limit);
    List<WebtoonViewCount> top = viewCountService.top(day, size);
    Map<Long, Webtoon> webtoons =
        webtoonRepository
            .findAllById(top.stream().map(WebtoonViewCount::webtoonId).toList())
            .stream()
            .collect(Collectors.toMap(Webtoon::getId, Function.identity()));
    List<WebtoonRankingResponse.Item> items = new java.util.ArrayList<>();
    for (WebtoonViewCount v : top) {
      Webtoon w = webtoons.get(v.webtoonId());
      items.add(
          new WebtoonRankingResponse.Item(
              items.size() + 1,
              w.getId(),
              w.getTitle(),
              ImageResponse.from(w.getThumbnail()),
              v.viewCount()));
    }
    return new WebtoonRankingResponse(day, items);
  }

  static int rankingLimit(Long requested) {
    if (requested == null) {
      return RANKING_DEFAULT;
    }
    if (requested < 1) {
      throw ApiException.badRequest("limit는 1 이상이어야 합니다");
    }
    return (int) Math.min(requested, RANKING_MAX);
  }

  private Webtoon findWebtoon(Long webtoonId) {
    return webtoonRepository
        .findById(webtoonId)
        .orElseThrow(() -> ApiException.notFound("WEBTOON_NOT_FOUND", "작품을 찾을 수 없습니다"));
  }
}
