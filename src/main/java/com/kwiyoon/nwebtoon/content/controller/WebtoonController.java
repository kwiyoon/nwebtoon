package com.kwiyoon.nwebtoon.content.controller;

import com.kwiyoon.nwebtoon.common.web.CurrentUserId;
import com.kwiyoon.nwebtoon.common.web.PageSize;
import com.kwiyoon.nwebtoon.content.domain.Weekday;
import com.kwiyoon.nwebtoon.content.dto.EpisodeViewResponse;
import com.kwiyoon.nwebtoon.content.dto.WebtoonDetailResponse;
import com.kwiyoon.nwebtoon.content.dto.WebtoonListResponse;
import com.kwiyoon.nwebtoon.content.dto.WebtoonRankingResponse;
import com.kwiyoon.nwebtoon.content.event.EpisodeViewed;
import com.kwiyoon.nwebtoon.content.event.EpisodeViewedPublisher;
import com.kwiyoon.nwebtoon.content.service.EpisodeOrder;
import com.kwiyoon.nwebtoon.content.service.EpisodeQueryService;
import com.kwiyoon.nwebtoon.content.service.WebtoonQueryService;
import com.kwiyoon.nwebtoon.content.service.WebtoonSort;
import java.time.Clock;
import java.time.LocalDate;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/webtoons")
public class WebtoonController {

  private final WebtoonQueryService webtoonQueryService;
  private final EpisodeQueryService episodeQueryService;
  private final EpisodeViewedPublisher episodeViewedPublisher;
  private final Clock clock;

  @GetMapping
  public WebtoonListResponse list(
      @RequestParam Weekday weekday, @RequestParam(defaultValue = "POPULAR") WebtoonSort sort) {
    return webtoonQueryService.listByWeekday(weekday, sort);
  }

  @GetMapping("/{webtoonId}")
  public WebtoonDetailResponse detail(
      @CurrentUserId Long userId,
      @PathVariable Long webtoonId,
      @RequestParam(defaultValue = "1") int page,
      @RequestParam(required = false) Long size,
      @RequestParam(defaultValue = "DESC") EpisodeOrder order) {
    return webtoonQueryService.detail(webtoonId, userId, page, PageSize.of(size), order);
  }

  @GetMapping("/{webtoonId}/episodes/{episodeNo}")
  public EpisodeViewResponse view(
      @CurrentUserId Long userId, @PathVariable Long webtoonId, @PathVariable int episodeNo) {
    EpisodeViewResponse response = episodeQueryService.view(webtoonId, episodeNo, userId);
    // 회차 보기가 성공(200)했을 때만 센다. 403·404는 위에서 예외로 끝나 여기까지 오지 않는다.
    // 조회수는 DB에 바로 쓰지 않고 사건만 내보낸다. 보내기를 기다리지 않고, 보내지 못해도 회차 보기는 성공한다
    episodeViewedPublisher.publish(EpisodeViewed.of(webtoonId, clock));
    return response;
  }

  /** 날짜별 조회수 상위 작품. date 생략 시 오늘, limit 기본 20·최대 100. */
  @GetMapping("/rankings")
  public WebtoonRankingResponse rankings(
      @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
      @RequestParam(required = false) Long limit) {
    return webtoonQueryService.rankings(date, limit);
  }
}
