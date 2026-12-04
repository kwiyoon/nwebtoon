package com.kwiyoon.nwebtoon.content.service;

import com.kwiyoon.nwebtoon.common.error.ApiException;
import com.kwiyoon.nwebtoon.common.time.KstTime;
import com.kwiyoon.nwebtoon.content.cache.CachedWebtoonEpisodes;
import com.kwiyoon.nwebtoon.content.cache.CachedWeekdayWebtoons;
import com.kwiyoon.nwebtoon.content.cache.WebtoonEpisodesCache;
import com.kwiyoon.nwebtoon.content.cache.WeekdayWebtoonsCache;
import com.kwiyoon.nwebtoon.content.domain.Webtoon;
import com.kwiyoon.nwebtoon.content.domain.Weekday;
import com.kwiyoon.nwebtoon.content.dto.ImageResponse;
import com.kwiyoon.nwebtoon.content.dto.WebtoonDetailResponse;
import com.kwiyoon.nwebtoon.content.dto.WebtoonListResponse;
import com.kwiyoon.nwebtoon.content.dto.WebtoonRankingResponse;
import com.kwiyoon.nwebtoon.content.repository.WebtoonRepository;
import com.kwiyoon.nwebtoon.content.service.WebtoonUserStateReader.UserState;
import com.kwiyoon.nwebtoon.stat.dto.WebtoonViewCount;
import com.kwiyoon.nwebtoon.stat.service.ViewCountService;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class WebtoonQueryService {

  private final WebtoonRepository webtoonRepository;
  private final ViewCountService viewCountService;
  private final WeekdayWebtoonsCache weekdayWebtoonsCache;
  private final WebtoonEpisodesCache webtoonEpisodesCache;
  private final ContentCacheLoader cacheLoader;
  private final WebtoonUserStateReader userStateReader;
  private final Clock clock;

  /**
   * 요일별 작품 목록. 캐시(미스면 DB)에서 작품들을 받아, 오늘 업데이트 여부와 정렬은 응답할 때 계산한다. 캐시 조회는 트랜잭션 밖에서 하고, 미스일 때만 불러오기
   * 함수가 읽기 트랜잭션을 연다.
   */
  public WebtoonListResponse listByWeekday(Weekday weekday, WebtoonSort sort) {
    LocalDateTime now = LocalDateTime.now(clock);
    // 같은 "지금"에서 오늘 시작을 계산해, 두 번 읽는 사이 자정이 지나도 기준이 어긋나지 않게 한다
    LocalDateTime todayStart = now.toLocalDate().atStartOfDay();

    CachedWeekdayWebtoons cached =
        weekdayWebtoonsCache.get(weekday, () -> cacheLoader.loadWeekdayWebtoons(weekday));

    // 공개 시각이 지난 회차까지 반영한 최근 공개 시각을 작품마다 한 번만 계산한다
    Map<Long, LocalDateTime> lastOpenAt = new HashMap<>();
    for (CachedWeekdayWebtoons.Item item : cached.items()) {
      lastOpenAt.put(item.id(), item.lastOpenAtOf(now));
    }
    Comparator<CachedWeekdayWebtoons.Item> order =
        switch (sort) {
          case POPULAR ->
              Comparator.comparingLong(CachedWeekdayWebtoons.Item::subscriberCount).reversed();
          case UPDATE ->
              Comparator.comparing(
                  (CachedWeekdayWebtoons.Item i) -> lastOpenAt.get(i.id()),
                  Comparator.nullsLast(Comparator.reverseOrder()));
        };

    List<WebtoonListResponse.Item> items =
        cached.items().stream()
            .sorted(order.thenComparing(CachedWeekdayWebtoons.Item::id))
            .map(w -> {
              LocalDateTime last = lastOpenAt.get(w.id());
              return new WebtoonListResponse.Item(
                  w.id(),
                  w.title(),
                  w.author(),
                  w.thumbnail(),
                  w.subscriberCount(),
                  last != null && !last.isBefore(todayStart));
            })
            .toList();
    return new WebtoonListResponse(weekday, items);
  }

  /**
   * 작품 상세 + 공개된 회차 목록. 페이지는 1부터. 작품·회차는 캐시에서 받아 공개 여부 거르기·정렬·페이지 나누기를 앱에서 하고, 관심 등록자 수·내 관심·내 열람권은
   * 한 번의 읽기 트랜잭션으로 읽는다.
   */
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
    CachedWebtoonEpisodes cached =
        webtoonEpisodesCache.get(webtoonId, () -> cacheLoader.loadWebtoonEpisodes(webtoonId));
    if (cached == null) {
      throw ApiException.notFound("WEBTOON_NOT_FOUND", "작품을 찾을 수 없습니다");
    }

    List<CachedWebtoonEpisodes.Row> opened = new ArrayList<>(cached.openedAt(now));
    if (order == EpisodeOrder.DESC) {
      Collections.reverse(opened);
    }
    int total = opened.size();
    int from = (int) Math.min((long) (page - 1) * size, total);
    int to = (int) Math.min((long) from + size, total);
    List<CachedWebtoonEpisodes.Row> pageRows = opened.subList(from, to);

    UserState state =
        userStateReader.read(
            webtoonId, userId, pageRows.stream().map(CachedWebtoonEpisodes.Row::id).toList());

    List<WebtoonDetailResponse.Episode> items =
        pageRows.stream()
            .map(e ->
                new WebtoonDetailResponse.Episode(
                    e.episodeNo(),
                    e.title(),
                    e.thumbnail(),
                    KstTime.toOffset(e.openAt()),
                    e.accessAt(now),
                    e.price(),
                    KstTime.toOffset(e.freeAt()),
                    state.ownedEpisodeIds().contains(e.id())))
            .toList();

    CachedWebtoonEpisodes.Info webtoon = cached.webtoon();
    WebtoonDetailResponse.Webtoon info =
        new WebtoonDetailResponse.Webtoon(
            webtoon.id(),
            webtoon.title(),
            webtoon.author(),
            webtoon.weekday(),
            webtoon.description(),
            state.subscriberCount(),
            state.subscribedByMe());

    return new WebtoonDetailResponse(
        info,
        new WebtoonDetailResponse.EpisodePage(
            items, page, size, total, (int) Math.ceil((double) total / size)));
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
    List<WebtoonRankingResponse.Item> items = new ArrayList<>();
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
}
